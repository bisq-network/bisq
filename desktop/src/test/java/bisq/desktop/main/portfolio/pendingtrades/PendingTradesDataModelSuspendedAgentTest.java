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

package bisq.desktop.main.portfolio.pendingtrades;

import bisq.desktop.Navigation;
import bisq.desktop.main.overlays.notifications.NotificationCenter;
import bisq.desktop.main.overlays.popups.Popup;
import bisq.desktop.main.overlays.windows.WalletPasswordWindow;

import bisq.core.account.witness.AccountAgeWitnessService;
import bisq.core.btc.setup.WalletsSetup;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.dao.DaoFacade;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferDirection;
import bisq.core.offer.OfferUtil;
import bisq.core.support.SupportType;
import bisq.core.support.dispute.Dispute;
import bisq.core.support.dispute.DisputeManager;
import bisq.core.support.dispute.mediation.MediationManager;
import bisq.core.support.dispute.refund.RefundManager;
import bisq.core.support.traderchat.TraderChatManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.bisq_v1.Contract;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.DisputeProtocol;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.validation.DelayedPayoutTxValidation;
import bisq.core.user.Preferences;
import bisq.core.util.coin.CoinFormatter;

import bisq.network.p2p.P2PService;

import bisq.common.crypto.Encryption;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.Sig;

import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionConfidence;

import javafx.beans.property.SimpleIntegerProperty;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Which dispute the user can open while a dispute agent of the trade is banned, see
 * docs/specifications/dispute/suspended-dispute-agents.md.
 */
class PendingTradesDataModelSuspendedAgentTest {
    private static final int LOCK_TIME = 1_000;

    private final TradeManager tradeManager = mock(TradeManager.class);
    private final BtcWalletService btcWalletService = mock(BtcWalletService.class);
    private final MediationManager mediationManager = mock(MediationManager.class);
    private final RefundManager refundManager = mock(RefundManager.class);
    private final P2PService p2PService = mock(P2PService.class);
    private final DisputeProtocol protocol = mock(DisputeProtocol.class);
    private final Trade trade = mock(Trade.class);
    private final List<String> popupTexts = new ArrayList<>();
    private MockedConstruction<Popup> popups;
    private MockedStatic<DelayedPayoutTxValidation> validation;
    private PendingTradesDataModel dataModel;

    @BeforeEach
    void setUp() {
        Res.setup();
        popups = mockConstruction(Popup.class, (popup, context) ->
                when(popup.information(anyString())).thenAnswer(invocation -> {
                    popupTexts.add(invocation.getArgument(0));
                    return popup;
                }));
        validation = mockStatic(DelayedPayoutTxValidation.class);
        when(p2PService.isBootstrapped()).thenReturn(true);
        when(p2PService.getNumConnectedPeers()).thenReturn(new SimpleIntegerProperty(4));

        Transaction depositTx = mock(Transaction.class);
        when(depositTx.getTxId()).thenReturn(Sha256Hash.ZERO_HASH);
        when(depositTx.bitcoinSerialize()).thenReturn(new byte[]{1});
        Transaction delayedPayoutTx = mock(Transaction.class);
        when(delayedPayoutTx.getTxId()).thenReturn(Sha256Hash.ZERO_HASH);
        when(delayedPayoutTx.getLockTime()).thenReturn((long) LOCK_TIME);
        TransactionConfidence confidence = mock(TransactionConfidence.class);
        when(confidence.getConfidenceType()).thenReturn(TransactionConfidence.ConfidenceType.BUILDING);
        when(btcWalletService.getConfidenceForTxId(anyString())).thenReturn(confidence);

        Offer offer = mock(Offer.class);
        when(offer.getDirection()).thenReturn(OfferDirection.BUY);
        PubKeyRing mediator = pubKeyRing();
        PubKeyRing refundAgent = pubKeyRing();
        when(trade.getId()).thenReturn("trade-id");
        when(trade.getOffer()).thenReturn(offer);
        when(trade.getDate()).thenReturn(new Date());
        when(trade.getMaxTradePeriodDate()).thenReturn(new Date());
        when(trade.getContract()).thenReturn(mock(Contract.class));
        when(trade.getProcessModel()).thenReturn(mock(ProcessModel.class));
        when(trade.getMediatorPubKeyRing()).thenReturn(mediator);
        when(trade.getRefundAgentPubKeyRing()).thenReturn(refundAgent);
        when(trade.getDepositTx()).thenReturn(depositTx);
        when(trade.getDelayedPayoutTx()).thenReturn(delayedPayoutTx);
        when(tradeManager.getTradeProtocol(trade)).thenReturn(protocol);

        dataModel = new PendingTradesDataModel(tradeManager,
                btcWalletService,
                pubKeyRing(),
                mediationManager,
                refundManager,
                mock(TraderChatManager.class),
                mock(Preferences.class),
                mock(FilterPolicyService.class),
                p2PService,
                mock(WalletsSetup.class),
                mock(AccountAgeWitnessService.class),
                mock(DaoFacade.class),
                mock(Navigation.class),
                mock(WalletPasswordWindow.class),
                mock(NotificationCenter.class),
                mock(OfferUtil.class),
                mock(CoinFormatter.class));
        PendingTradesListItem item = mock(PendingTradesListItem.class);
        when(item.getTrade()).thenReturn(trade);
        dataModel.selectedItemProperty.set(item);
    }

    @AfterEach
    void tearDown() {
        popups.close();
        validation.close();
    }

    @Test
    void aTradeWithoutBannedAgentsStartsWithTheMediation() {
        setState(Trade.DisputeState.NO_DISPUTE, LOCK_TIME);

        dataModel.onOpenDispute();

        verifyOpened(mediationManager, SupportType.MEDIATION);
        assertEquals(List.of(), popupTexts);
    }

    @ParameterizedTest
    @EnumSource(value = Trade.DisputeState.class,
            names = {"NO_DISPUTE", "MEDIATION_REQUESTED", "MEDIATION_STARTED_BY_PEER"})
    void theArbitrationReplacesTheMediationWithABannedMediatorAfterTheLockTime(Trade.DisputeState state) {
        when(mediationManager.isAgentSuspended(trade)).thenReturn(true);

        setState(state, LOCK_TIME - 1);
        dataModel.onOpenDispute();

        verifyNothingOpened();
        assertEquals(1, popupTexts.size());
        assertTrue(popupTexts.get(0).startsWith(Res.get("trade.suspendedAgent.mediator")));
        assertTrue(popupTexts.get(0).contains("1 more blocks"), popupTexts.get(0));

        setState(state, LOCK_TIME);
        dataModel.onOpenDispute();

        verifyOpened(refundManager, SupportType.REFUND);
        verify(trade).setDisputeState(Trade.DisputeState.REFUND_REQUESTED);
        verify(protocol).onPublishDelayedPayoutTx(any(), any());
        verify(mediationManager, never()).sendOpenNewDisputeMessage(any(), anyBoolean(), any(), any());
    }

    @Test
    void noArbitrationStartsWithABannedRefundAgent() {
        when(refundManager.isAgentSuspended(trade)).thenReturn(true);
        setState(Trade.DisputeState.MEDIATION_CLOSED, LOCK_TIME);

        dataModel.onOpenDispute();

        verifyNothingOpened();
        assertEquals(List.of(Res.get("trade.suspendedAgent.refundAgent")), popupTexts);
    }

    @Test
    void aBannedRefundAgentDoesNotStopTheMediation() {
        when(refundManager.isAgentSuspended(trade)).thenReturn(true);
        setState(Trade.DisputeState.NO_DISPUTE, LOCK_TIME - 1);

        dataModel.onOpenDispute();

        verifyOpened(mediationManager, SupportType.MEDIATION);
    }

    // The end of the lock time would not help
    @ParameterizedTest
    @EnumSource(value = Trade.DisputeState.class, names = {"NO_DISPUTE", "MEDIATION_REQUESTED"})
    void noDisputeStartsWhenBothAgentsAreBanned(Trade.DisputeState state) {
        when(mediationManager.isAgentSuspended(trade)).thenReturn(true);
        when(refundManager.isAgentSuspended(trade)).thenReturn(true);

        setState(state, LOCK_TIME - 1);
        dataModel.onOpenDispute();
        setState(state, LOCK_TIME);
        dataModel.onOpenDispute();

        verifyNothingOpened();
        String text = Res.get("trade.suspendedAgent.both");
        assertEquals(List.of(text, text), popupTexts);
    }

    @Test
    void aCompletedTradeDoesNotNameItsBannedAgents() {
        when(mediationManager.isAgentSuspended(trade)).thenReturn(true);
        assertTrue(dataModel.findSuspendedAgentInfo(trade).isPresent());

        when(trade.isPayoutPublished()).thenReturn(true);

        assertTrue(dataModel.findSuspendedAgentInfo(trade).isEmpty());

        // The shortcut for a support ticket works at any step
        setState(Trade.DisputeState.NO_DISPUTE, LOCK_TIME - 1);
        dataModel.onOpenSupportTicket();
        verifyNothingOpened();
        assertEquals(1, popupTexts.size());
    }

    private void setState(Trade.DisputeState state, int height) {
        when(trade.getDisputeState()).thenReturn(state);
        when(btcWalletService.getBestChainHeight()).thenReturn(height);
    }

    private void verifyOpened(DisputeManager<?> manager, SupportType supportType) {
        ArgumentCaptor<Dispute> dispute = ArgumentCaptor.forClass(Dispute.class);
        verify(manager).sendOpenNewDisputeMessage(dispute.capture(), anyBoolean(), any(), any());
        assertEquals(supportType, dispute.getValue().getSupportType());
    }

    private void verifyNothingOpened() {
        verify(mediationManager, never()).sendOpenNewDisputeMessage(any(), anyBoolean(), any(), any());
        verify(refundManager, never()).sendOpenNewDisputeMessage(any(), anyBoolean(), any(), any());
        verify(refundManager, never()).signRefundClaim(any());
        verify(protocol, never()).onPublishDelayedPayoutTx(any(), any());
        verify(trade, never()).setDisputeState(any());
    }

    private static PubKeyRing pubKeyRing() {
        return new PubKeyRing(Sig.generateKeyPair().getPublic(), Encryption.generateKeyPair().getPublic());
    }
}
