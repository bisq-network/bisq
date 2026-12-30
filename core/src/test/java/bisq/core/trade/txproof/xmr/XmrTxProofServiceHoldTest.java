/*
 * This file is part of Bisq.
 *
 * Bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * Bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.core.trade.txproof.xmr;

import bisq.core.btc.setup.WalletsSetup;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.offer.Offer;
import bisq.core.support.dispute.mediation.MediationManager;
import bisq.core.support.dispute.refund.RefundManager;
import bisq.core.trade.ClosedTradableManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.FailedTradesManager;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.bisq_v1.SellerAsMakerTrade;
import bisq.core.trade.model.bisq_v1.SellerTrade;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.SellerProtocol;
import bisq.core.trade.txproof.AssetTxProofResult;
import bisq.core.user.AutoConfirmSettings;
import bisq.core.user.Preferences;

import bisq.network.Socks5ProxyProvider;
import bisq.network.p2p.P2PService;

import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The auto-confirmation of a trade whose proof succeeds during a hold: it waits, and it starts again with all checks.
 */
class XmrTxProofServiceHoldTest {
    private final FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
    private final SellerTrade trade = mock(SellerAsMakerTrade.class);
    private final SellerProtocol sellerProtocol = mock(SellerProtocol.class);
    private final List<Consumer<AssetTxProofResult>> resultHandlers = new ArrayList<>();
    private final ObservableList<Trade> openTrades = FXCollections.observableArrayList();
    private MockedConstruction<XmrTxProofRequestsPerTrade> requests;
    private Runnable policyListener;

    @BeforeEach
    void setUp() {
        Res.setup();
        requests = mockConstruction(XmrTxProofRequestsPerTrade.class, (request, context) -> {
            when(request.getTrade()).thenReturn(trade);
            doAnswer(invocation -> resultHandlers.add(invocation.getArgument(0)))
                    .when(request).requestFromAllServices(any(), any());
        });

        Offer offer = mock(Offer.class);
        when(offer.getCurrencyCode()).thenReturn("XMR");
        when(trade.getOffer()).thenReturn(offer);
        when(trade.getId()).thenReturn("trade-id");
        when(trade.getTradeState()).thenReturn(Trade.State.SELLER_RECEIVED_FIAT_PAYMENT_INITIATED_MSG);
        when(trade.getCounterCurrencyTxId()).thenReturn("a".repeat(64));
        when(trade.getCounterCurrencyExtraData()).thenReturn("0".repeat(64));
        when(trade.getHold()).thenReturn(Optional.empty());

        TradeManager tradeManager = mock(TradeManager.class);
        openTrades.setAll(trade);
        when(tradeManager.getObservableList()).thenReturn(openTrades);
        when(tradeManager.getTradeProtocol(trade)).thenReturn(sellerProtocol);
        FailedTradesManager failedTradesManager = mock(FailedTradesManager.class);
        when(failedTradesManager.getObservableList()).thenReturn(FXCollections.observableArrayList());
        ClosedTradableManager closedTradableManager = mock(ClosedTradableManager.class);
        when(closedTradableManager.getObservableList()).thenReturn(FXCollections.observableArrayList());
        Preferences preferences = mock(Preferences.class);
        when(preferences.findAutoConfirmSettings("XMR"))
                .thenReturn(Optional.of(new AutoConfirmSettings(true, 5, 1, List.of(), "XMR")));
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.isBootstrapped()).thenReturn(true);
        WalletsSetup walletsSetup = mock(WalletsSetup.class);
        when(walletsSetup.isDownloadComplete()).thenReturn(true);
        when(walletsSetup.hasSufficientPeersForBroadcast()).thenReturn(true);

        new XmrTxProofService(filterPolicyService, preferences, tradeManager, closedTradableManager,
                failedTradesManager, mock(MediationManager.class), mock(RefundManager.class), p2PService, walletsSetup,
                mock(Socks5ProxyProvider.class), false, false).onAllServicesInitialized();
        ArgumentCaptor<Runnable> listener = ArgumentCaptor.forClass(Runnable.class);
        verify(filterPolicyService).addListener(listener.capture());
        policyListener = listener.getValue();
    }

    @AfterEach
    void tearDown() {
        requests.close();
    }

    @Test
    void aProofConfirmsTheTradeWithoutAHold() {
        resultHandlers.get(0).accept(AssetTxProofResult.COMPLETED);

        verify(sellerProtocol).onPaymentReceived(any(), any());
    }

    @Test
    void aProofDuringAHoldConfirmsTheTradeAfterTheHold() {
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));
        resultHandlers.get(0).accept(AssetTxProofResult.COMPLETED);
        policyListener.run();

        verify(sellerProtocol, never()).onPaymentReceived(any(), any());
        verify(trade, never()).setAssetTxProofResult(AssetTxProofResult.COMPLETED);
        assertEquals(1, resultHandlers.size());

        when(trade.getHold()).thenReturn(Optional.empty());
        policyListener.run();
        assertEquals(2, resultHandlers.size());
        resultHandlers.get(1).accept(AssetTxProofResult.COMPLETED);
        verify(sellerProtocol).onPaymentReceived(any(), any());

        policyListener.run();
        assertEquals(2, resultHandlers.size());
    }

    // The user has accepted the stop of the auto-confirmation, which ends the pause
    @Test
    void aProofDuringAHoldDoesNotConfirmTheTradeIfTheAutoConfirmationWasStopped() {
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));
        resultHandlers.get(0).accept(AssetTxProofResult.COMPLETED);

        when(trade.getHold()).thenReturn(Optional.empty());
        when(filterPolicyService.isAutoConfDisabled()).thenReturn(true);
        policyListener.run();

        assertEquals(1, resultHandlers.size());
        verify(sellerProtocol, never()).onPaymentReceived(any(), any());
        verify(trade).setAssetTxProofResult(AssetTxProofResult.FEATURE_DISABLED);
    }

    @Test
    void aParkedTradeReportsFeatureDisabledImmediatelyWhileAnotherHoldRemains() {
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.BANNED));
        resultHandlers.get(0).accept(AssetTxProofResult.COMPLETED);

        when(filterPolicyService.isAutoConfDisabled()).thenReturn(true);
        policyListener.run();

        assertEquals(1, resultHandlers.size());
        verify(sellerProtocol, never()).onPaymentReceived(any(), any());
        verify(trade).setAssetTxProofResult(AssetTxProofResult.FEATURE_DISABLED);
    }

    // The seller has confirmed the payment, or a dispute has changed the state
    @Test
    void aTradeWhichHasMovedOnIsNotConfirmedAfterAHold() {
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));
        resultHandlers.get(0).accept(AssetTxProofResult.COMPLETED);

        when(trade.getHold()).thenReturn(Optional.empty());
        when(trade.getTradeState()).thenReturn(Trade.State.SELLER_CONFIRMED_IN_UI_FIAT_PAYMENT_RECEIPT);
        policyListener.run();

        assertEquals(1, resultHandlers.size());
    }

    // Moving the trade to failed or closed trades removes it from pending trades without changing its state
    @Test
    void aTradeRemovedFromOpenTradesDuringAHoldIsNotConfirmedAfterTheHold() {
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));
        resultHandlers.get(0).accept(AssetTxProofResult.COMPLETED);

        openTrades.remove(trade);
        when(trade.getHold()).thenReturn(Optional.empty());
        policyListener.run();

        assertEquals(1, resultHandlers.size());
        verify(sellerProtocol, never()).onPaymentReceived(any(), any());
    }

    @Test
    void aTradeRemovedFromOpenTradesWhileProofIsRunningIsTerminatedAndNotConfirmed() {
        openTrades.remove(trade);

        verify(requests.constructed().get(0)).terminate();

        resultHandlers.get(0).accept(AssetTxProofResult.COMPLETED);
        verify(sellerProtocol, never()).onPaymentReceived(any(), any());
        verify(trade, never()).setAssetTxProofResult(AssetTxProofResult.COMPLETED);
    }

    @Test
    void aTradeRestoredToOpenTradesAfterTheHoldStartsProofAgain() {
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));
        resultHandlers.get(0).accept(AssetTxProofResult.COMPLETED);

        openTrades.remove(trade);
        when(trade.getHold()).thenReturn(Optional.empty());
        policyListener.run();
        assertEquals(1, resultHandlers.size());

        openTrades.add(trade);
        assertEquals(2, resultHandlers.size());
        resultHandlers.get(1).accept(AssetTxProofResult.COMPLETED);
        verify(sellerProtocol).onPaymentReceived(any(), any());
    }
}
