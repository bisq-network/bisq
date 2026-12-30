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

package bisq.core.notifications.alerts;

import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.notifications.MobileNotificationService;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.bisq_v1.Contract;
import bisq.core.trade.model.bisq_v1.Trade;

import bisq.common.crypto.Encryption;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.Sig;

import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TradeEventsHoldTest {
    private PubKeyRing buyerPubKeyRing;
    private KeyRing keyRing;
    private MobileNotificationService mobileNotificationService;
    private Trade trade;
    private SimpleObjectProperty<Trade.Phase> phaseProperty;
    private SimpleBooleanProperty sellerAccountScreened;
    private ObservableList<Trade> openTrades;
    private final List<Runnable> policyListeners = new ArrayList<>();

    @BeforeEach
    void setUp() {
        Res.setup();
        buyerPubKeyRing = new PubKeyRing(Sig.generateKeyPair().getPublic(), Encryption.generateKeyPair().getPublic());
        keyRing = mock(KeyRing.class);
        when(keyRing.getPubKeyRing()).thenReturn(buyerPubKeyRing);
        mobileNotificationService = mock(MobileNotificationService.class);
        trade = mock(Trade.class);
        phaseProperty = new SimpleObjectProperty<>(Trade.Phase.DEPOSIT_PUBLISHED);
        sellerAccountScreened = new SimpleBooleanProperty(false);
        Contract contract = mock(Contract.class);
        when(contract.getBuyerPubKeyRing()).thenReturn(buyerPubKeyRing);
        when(trade.getContract()).thenReturn(contract);
        when(trade.getShortId()).thenReturn("12345678");
        when(trade.statePhaseProperty()).thenReturn(phaseProperty);
        when(trade.getTradePhase()).thenAnswer(invocation -> phaseProperty.get());
        when(trade.sellerPaymentAccountScreenedProperty()).thenReturn(sellerAccountScreened);
        when(trade.isSellerPaymentAccountScreened()).thenAnswer(invocation -> sellerAccountScreened.get());
        when(trade.isPaymentDue()).thenCallRealMethod();
        when(trade.isDepositConfirmed()).thenCallRealMethod();
        when(trade.isFiatSent()).thenCallRealMethod();
        when(trade.getDisputeState()).thenReturn(Trade.DisputeState.NO_DISPUTE);
        startApplication();
    }

    private void startApplication() {
        policyListeners.clear();
        TradeManager tradeManager = mock(TradeManager.class);
        openTrades = FXCollections.observableArrayList(trade);
        when(tradeManager.getObservableList()).thenReturn(openTrades);
        FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
        doAnswer(invocation -> policyListeners.add(invocation.getArgument(0)))
                .when(filterPolicyService).addListener(any());
        new TradeEvents(tradeManager, keyRing, mobileNotificationService, filterPolicyService)
                .onAllServicesInitialized();
    }

    @Test
    void suppressesBuyerDepositConfirmedAlertWhileTradeIsOnHold() throws Exception {
        sellerAccountScreened.set(true);
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));

        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);

        verify(mobileNotificationService, never()).sendMessage(any());
    }

    @Test
    void sendsTheAlertOnceAfterTheHoldInWhichTheDepositConfirmed() throws Exception {
        sellerAccountScreened.set(true);
        setHold(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));
        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);

        // Another reason holds the trade now
        setHold(Optional.of(TradeHold.UPDATE_REQUIRED));
        verify(mobileNotificationService, never()).sendMessage(any());

        setHold(Optional.empty());
        verify(mobileNotificationService, times(1)).sendMessage(any());

        setHold(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));
        setHold(Optional.empty());
        verify(mobileNotificationService, times(1)).sendMessage(any());
    }

    @Test
    void sendsTheAlertAfterAHoldAlsoIfTheDepositConfirmedBeforeARestart() throws Exception {
        sellerAccountScreened.set(true);
        setHold(Optional.of(TradeHold.BANNED));
        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);

        startApplication();
        verify(mobileNotificationService, never()).sendMessage(any());

        setHold(Optional.empty());
        verify(mobileNotificationService, times(1)).sendMessage(any());
    }

    // The mediator or arbitrator decides then how the trade goes on
    @ParameterizedTest
    @EnumSource(value = Trade.DisputeState.class, names = {"MEDIATION_REQUESTED", "MEDIATION_CLOSED", "REFUND_REQUESTED"})
    void sendsNoAlertAfterTheHoldIfADisputeWasOpened(Trade.DisputeState disputeState) throws Exception {
        sellerAccountScreened.set(true);
        setHold(Optional.of(TradeHold.BANNED));
        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);
        when(trade.getDisputeState()).thenReturn(disputeState);

        setHold(Optional.empty());

        verify(mobileNotificationService, never()).sendMessage(any());
    }

    // It has the same ID
    @Test
    void theRemovalOfAnEarlierAttemptToTakeTheOfferKeepsTheAlert() throws Exception {
        Trade earlierAttempt = mock(Trade.class);
        when(earlierAttempt.getId()).thenReturn("offer-id");
        when(earlierAttempt.getHold()).thenReturn(Optional.empty());
        when(earlierAttempt.statePhaseProperty()).thenReturn(new SimpleObjectProperty<>(Trade.Phase.INIT));
        when(trade.getId()).thenReturn("offer-id");
        openTrades.add(earlierAttempt);
        sellerAccountScreened.set(true);
        setHold(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));
        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);

        openTrades.remove(earlierAttempt);
        setHold(Optional.empty());

        verify(mobileNotificationService, times(1)).sendMessage(any());
    }

    @Test
    void sendsNoAlertAfterTheHoldIfNoPaymentIsDue() throws Exception {
        sellerAccountScreened.set(true);
        setHold(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));
        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);

        // The user has moved the trade to the failed trades
        openTrades.remove(trade);
        setHold(Optional.empty());

        verify(mobileNotificationService, never()).sendMessage(any());
    }

    @Test
    void aDepositConfirmedAfterRemovalDoesNotQueueAnAlert() throws Exception {
        sellerAccountScreened.set(true);
        setHold(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));
        openTrades.remove(trade);

        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);
        setHold(Optional.empty());

        verify(mobileNotificationService, never()).sendMessage(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aRestoredTradeSendsOnlyOneAlert(boolean screenedFirst) throws Exception {
        openTrades.remove(trade);
        openTrades.add(trade);

        if (screenedFirst) {
            sellerAccountScreened.set(true);
            phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);
        } else {
            phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);
            sellerAccountScreened.set(true);
        }

        verify(mobileNotificationService, times(1)).sendMessage(any());
    }

    @Test
    void sendsNoAlertForAFailedTradeAndNoneToTheSeller() throws Exception {
        when(trade.getHold()).thenReturn(Optional.empty());
        sellerAccountScreened.set(true);
        when(trade.hasFailed()).thenReturn(true);
        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);
        verify(mobileNotificationService, never()).sendMessage(any());

        when(trade.hasFailed()).thenReturn(false);
        when(trade.getContract().getBuyerPubKeyRing()).thenReturn(mock(PubKeyRing.class));
        phaseProperty.set(Trade.Phase.DEPOSIT_PUBLISHED);
        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);
        verify(mobileNotificationService, never()).sendMessage(any());
    }

    private void setHold(Optional<TradeHold> hold) {
        when(trade.getHold()).thenReturn(hold);
        policyListeners.forEach(Runnable::run);
    }

    @Test
    void sendsBuyerDepositConfirmedAlertWhenSellerAccountScreenedBeforeDepositConfirms() throws Exception {
        when(trade.getHold()).thenReturn(Optional.empty());

        sellerAccountScreened.set(true);
        verify(mobileNotificationService, never()).sendMessage(any());

        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);

        verify(mobileNotificationService, times(1)).sendMessage(any());
    }

    @Test
    void suppressesBuyerAlertWhenDepositConfirmsBeforeBannedSellerAccountArrives() throws Exception {
        when(trade.getHold()).thenReturn(Optional.empty());

        // Deposit confirms before DepositTxAndDelayedPayoutTxMessage arrives and runs ApplyFilter
        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);
        verify(mobileNotificationService, never()).sendMessage(any());

        // ApplyFilter rejects the banned seller account: trade fails and screening never completes
        when(trade.hasFailed()).thenReturn(true);
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.BANNED));
        verify(mobileNotificationService, never()).sendMessage(any());
    }

    @Test
    void sendsOneBuyerAlertWhenDepositConfirmsBeforeAllowedSellerAccountCompletesScreening() throws Exception {
        when(trade.getHold()).thenReturn(Optional.empty());

        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);
        verify(mobileNotificationService, never()).sendMessage(any());

        sellerAccountScreened.set(true);

        verify(mobileNotificationService, times(1)).sendMessage(any());
    }
}
