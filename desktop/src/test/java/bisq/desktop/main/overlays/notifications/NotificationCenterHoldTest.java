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

package bisq.desktop.main.overlays.notifications;

import bisq.desktop.Navigation;
import bisq.desktop.common.view.ViewPath;
import bisq.desktop.main.portfolio.pendingtrades.PendingTradesView;

import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.support.dispute.mediation.MediationManager;
import bisq.core.support.dispute.refund.RefundManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.bisq_v1.BuyerAsTakerTrade;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.user.DontShowAgainLookup;
import bisq.core.user.Preferences;

import bisq.common.app.DevEnv;

import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class NotificationCenterHoldTest {
    private NotificationCenter center;
    private ViewPath currentPath;

    @BeforeAll
    static void setUpResources() {
        Res.setup();
    }

    @Test
    void suppressesBuyerDepositConfirmedMessageWhileTradeIsOnHold() {
        Trade trade = buyerTrade(true, false, Optional.of(TradeHold.BANNED));

        assertNull(NotificationCenter.getTradePhaseMessage(trade, Trade.Phase.DEPOSIT_CONFIRMED));
    }

    @Test
    void suppressesBuyerDepositConfirmedMessageBeforeSellerAccountScreeningOrWhenFailed() {
        Trade unscreened = buyerTrade(false, false, Optional.empty());
        assertNull(NotificationCenter.getTradePhaseMessage(unscreened, Trade.Phase.DEPOSIT_CONFIRMED));

        Trade failed = buyerTrade(true, true, Optional.empty());
        assertNull(NotificationCenter.getTradePhaseMessage(failed, Trade.Phase.DEPOSIT_CONFIRMED));
    }

    @Test
    void returnsBuyerDepositConfirmedMessageWhenScreenedNotFailedAndNotOnHold() {
        Trade trade = buyerTrade(true, false, Optional.empty());

        assertEquals(Res.get("notification.trade.confirmed"),
                NotificationCenter.getTradePhaseMessage(trade, Trade.Phase.DEPOSIT_CONFIRMED));
    }

    // The mediator or arbitrator decides then how the trade goes on
    @ParameterizedTest
    @EnumSource(value = Trade.DisputeState.class, mode = EnumSource.Mode.EXCLUDE, names = "NO_DISPUTE")
    void theBuyerIsNotAskedToPayInADispute(Trade.DisputeState disputeState) {
        Trade trade = buyerTrade(true, false, Optional.empty());
        when(trade.getDisputeState()).thenReturn(disputeState);

        assertNull(NotificationCenter.getTradePhaseMessage(trade, Trade.Phase.DEPOSIT_CONFIRMED));
    }

    @Test
    void notificationCenterWaitsForSellerAccountScreeningInBothOrdersAndSkipsBannedTrades() throws Exception {
        Preferences preferences = mock(Preferences.class);
        when(preferences.getUseAnimationsProperty()).thenReturn(new SimpleBooleanProperty(false));
        when(preferences.showAgain(org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
        DontShowAgainLookup.setPreferences(preferences);
        try (MockedStatic<DevEnv> devEnv = mockStatic(DevEnv.class)) {
            devEnv.when(DevEnv::isIgnorePopupsInDevMode).thenReturn(true);

            // Case 1: Deposit confirms first, then allowed seller account finishes screening
            Trade confirmFirst = mock(BuyerAsTakerTrade.class);
            useRealPaymentRule(confirmFirst);
            SimpleObjectProperty<Trade.Phase> phase1 = new SimpleObjectProperty<>(Trade.Phase.DEPOSIT_PUBLISHED);
            SimpleObjectProperty<Trade.DisputeState> dispute1 = new SimpleObjectProperty<>(Trade.DisputeState.NO_DISPUTE);
            SimpleBooleanProperty screened1 = new SimpleBooleanProperty(false);
            when(confirmFirst.getId()).thenReturn("buyer-confirm-first");
            when(confirmFirst.getShortId()).thenReturn("buyer-co");
            when(confirmFirst.statePhaseProperty()).thenReturn(phase1);
            when(confirmFirst.getTradePhase()).thenAnswer(invocation -> phase1.get());
            when(confirmFirst.disputeStateProperty()).thenReturn(dispute1);
            when(confirmFirst.getHold()).thenReturn(Optional.empty());
            when(confirmFirst.sellerPaymentAccountScreenedProperty()).thenReturn(screened1);
            when(confirmFirst.isSellerPaymentAccountScreened()).thenAnswer(invocation -> screened1.get());

            // Case 2: Deposit confirms first, then banned seller account fails ApplyFilter
            Trade bannedAfterConfirm = mock(BuyerAsTakerTrade.class);
            useRealPaymentRule(bannedAfterConfirm);
            SimpleObjectProperty<Trade.Phase> phase2 = new SimpleObjectProperty<>(Trade.Phase.DEPOSIT_PUBLISHED);
            SimpleObjectProperty<Trade.DisputeState> dispute2 = new SimpleObjectProperty<>(Trade.DisputeState.NO_DISPUTE);
            SimpleBooleanProperty screened2 = new SimpleBooleanProperty(false);
            when(bannedAfterConfirm.getId()).thenReturn("buyer-banned-after-confirm");
            when(bannedAfterConfirm.getShortId()).thenReturn("buyer-ba");
            when(bannedAfterConfirm.statePhaseProperty()).thenReturn(phase2);
            when(bannedAfterConfirm.getTradePhase()).thenAnswer(invocation -> phase2.get());
            when(bannedAfterConfirm.disputeStateProperty()).thenReturn(dispute2);
            when(bannedAfterConfirm.getHold()).thenReturn(Optional.empty());
            when(bannedAfterConfirm.sellerPaymentAccountScreenedProperty()).thenReturn(screened2);
            when(bannedAfterConfirm.isSellerPaymentAccountScreened()).thenAnswer(invocation -> screened2.get());

            // Case 3: Allowed seller account finishes screening first, then deposit confirms
            Trade screenFirst = mock(BuyerAsTakerTrade.class);
            useRealPaymentRule(screenFirst);
            SimpleObjectProperty<Trade.Phase> phase3 = new SimpleObjectProperty<>(Trade.Phase.DEPOSIT_PUBLISHED);
            SimpleObjectProperty<Trade.DisputeState> dispute3 = new SimpleObjectProperty<>(Trade.DisputeState.NO_DISPUTE);
            SimpleBooleanProperty screened3 = new SimpleBooleanProperty(false);
            when(screenFirst.getId()).thenReturn("buyer-screen-first");
            when(screenFirst.getShortId()).thenReturn("buyer-sc");
            when(screenFirst.statePhaseProperty()).thenReturn(phase3);
            when(screenFirst.getTradePhase()).thenAnswer(invocation -> phase3.get());
            when(screenFirst.disputeStateProperty()).thenReturn(dispute3);
            when(screenFirst.getHold()).thenReturn(Optional.empty());
            when(screenFirst.sellerPaymentAccountScreenedProperty()).thenReturn(screened3);
            when(screenFirst.isSellerPaymentAccountScreened()).thenAnswer(invocation -> screened3.get());

            TradeManager tradeManager = mock(TradeManager.class);
            when(tradeManager.getObservableList()).thenReturn(
                    FXCollections.observableArrayList(confirmFirst, bannedAfterConfirm, screenFirst));
            MediationManager mediationManager = mock(MediationManager.class);
            when(mediationManager.getTradeIdsOfRefusedPeerDisputes()).thenReturn(FXCollections.observableArrayList());
            when(mediationManager.getTradeIdsOfHeldMessages()).thenReturn(FXCollections.observableArrayList());
            RefundManager refundManager = mock(RefundManager.class);
            when(refundManager.getTradeIdsOfRefusedPeerDisputes()).thenReturn(FXCollections.observableArrayList());
            when(refundManager.getTradeIdsOfHeldMessages()).thenReturn(FXCollections.observableArrayList());
            Navigation navigation = mock(Navigation.class);
            when(navigation.getCurrentPath()).thenReturn(mock(ViewPath.class));
            FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);

            NotificationCenter center = new NotificationCenter(tradeManager, mediationManager, refundManager,
                    preferences, navigation, filterPolicyService);
            center.onAllServicesAndViewsInitialized();

            Field mapField = NotificationCenter.class.getDeclaredField("paymentNotificationsByTradeId");
            mapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, ?> notifications = (Map<String, ?>) mapField.get(center);

            // Case 1: confirm first -> no prompt until screening succeeds -> one prompt
            phase1.set(Trade.Phase.DEPOSIT_CONFIRMED);
            assertFalse(notifications.containsKey("buyer-confirm-first"));
            screened1.set(true);
            assertTrue(notifications.containsKey("buyer-confirm-first"));

            // Case 2: confirm first -> ApplyFilter rejects banned account -> never prompts
            phase2.set(Trade.Phase.DEPOSIT_CONFIRMED);
            when(bannedAfterConfirm.hasFailed()).thenReturn(true);
            when(bannedAfterConfirm.getHold()).thenReturn(Optional.of(TradeHold.BANNED));
            assertFalse(notifications.containsKey("buyer-banned-after-confirm"));

            // Case 3: screen first -> no prompt until deposit confirms -> one prompt
            screened3.set(true);
            assertFalse(notifications.containsKey("buyer-screen-first"));
            phase3.set(Trade.Phase.DEPOSIT_CONFIRMED);
            assertTrue(notifications.containsKey("buyer-screen-first"));
        }
    }

    @Test
    void errorPropertyChangeDismissesTrackedPaymentNotificationAndUnsubscribesOnRemoval() throws Exception {
        Preferences preferences = mock(Preferences.class);
        when(preferences.getUseAnimationsProperty()).thenReturn(new SimpleBooleanProperty(false));
        when(preferences.showAgain(org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
        DontShowAgainLookup.setPreferences(preferences);
        try (MockedStatic<DevEnv> devEnv = mockStatic(DevEnv.class)) {
            devEnv.when(DevEnv::isIgnorePopupsInDevMode).thenReturn(true);

            Trade trade = mock(BuyerAsTakerTrade.class);
            useRealPaymentRule(trade);
            SimpleObjectProperty<Trade.Phase> phase = new SimpleObjectProperty<>(Trade.Phase.DEPOSIT_PUBLISHED);
            SimpleObjectProperty<Trade.DisputeState> dispute = new SimpleObjectProperty<>(Trade.DisputeState.NO_DISPUTE);
            SimpleBooleanProperty screened = new SimpleBooleanProperty(true);
            SimpleStringProperty errorProp = new SimpleStringProperty(null);
            when(trade.getId()).thenReturn("buyer-error-dismiss");
            when(trade.getShortId()).thenReturn("buyer-er");
            when(trade.statePhaseProperty()).thenReturn(phase);
            when(trade.getTradePhase()).thenAnswer(invocation -> phase.get());
            when(trade.disputeStateProperty()).thenReturn(dispute);
            when(trade.errorMessageProperty()).thenReturn(errorProp);
            when(trade.hasFailed()).thenAnswer(invocation -> errorProp.get() != null);
            when(trade.getHold()).thenReturn(Optional.empty());
            when(trade.sellerPaymentAccountScreenedProperty()).thenReturn(screened);
            when(trade.isSellerPaymentAccountScreened()).thenAnswer(invocation -> screened.get());

            ObservableList<Trade> trades = FXCollections.observableArrayList(trade);
            TradeManager tradeManager = mock(TradeManager.class);
            when(tradeManager.getObservableList()).thenReturn(trades);
            MediationManager mediationManager = mock(MediationManager.class);
            when(mediationManager.getTradeIdsOfRefusedPeerDisputes()).thenReturn(FXCollections.observableArrayList());
            when(mediationManager.getTradeIdsOfHeldMessages()).thenReturn(FXCollections.observableArrayList());
            RefundManager refundManager = mock(RefundManager.class);
            when(refundManager.getTradeIdsOfRefusedPeerDisputes()).thenReturn(FXCollections.observableArrayList());
            when(refundManager.getTradeIdsOfHeldMessages()).thenReturn(FXCollections.observableArrayList());
            Navigation navigation = mock(Navigation.class);
            when(navigation.getCurrentPath()).thenReturn(mock(ViewPath.class));
            FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);

            NotificationCenter center = new NotificationCenter(tradeManager, mediationManager, refundManager,
                    preferences, navigation, filterPolicyService);
            center.onAllServicesAndViewsInitialized();

            Field mapField = NotificationCenter.class.getDeclaredField("paymentNotificationsByTradeId");
            mapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, NotificationCenter.DismissibleNotification> notifications =
                    (Map<String, NotificationCenter.DismissibleNotification>) mapField.get(center);

            Field errSubsField = NotificationCenter.class.getDeclaredField("errorMessageSubscriptionsMap");
            errSubsField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, ?> errorSubs = (Map<String, ?>) errSubsField.get(center);
            assertTrue(errorSubs.containsKey("buyer-error-dismiss"));

            phase.set(Trade.Phase.DEPOSIT_CONFIRMED);
            assertTrue(notifications.containsKey("buyer-error-dismiss"));

            // Setting an error without changing phase or policy dismisses the tracked notification immediately
            errorProp.set("Deposit tx was rejected");
            assertFalse(notifications.containsKey("buyer-error-dismiss"));

            // Removing the trade unsubscribes the error listener
            trades.remove(trade);
            assertFalse(errorSubs.containsKey("buyer-error-dismiss"));
        }
    }

    // The deposit can confirm during a hold, and a hold dismisses a prompt which is open. The user has seen neither
    // of them to the end, so the buyer is asked to pay once the hold has ended.
    @Test
    void thePaymentPromptComesBackWhenTheHoldEnds() throws Exception {
        try (MockedStatic<DevEnv> devEnv = mockStatic(DevEnv.class)) {
            devEnv.when(DevEnv::isIgnorePopupsInDevMode).thenReturn(true);
            Set<String> closedPrompts = new HashSet<>();
            SimpleObjectProperty<Trade.Phase> phase = new SimpleObjectProperty<>(Trade.Phase.DEPOSIT_PUBLISHED);
            Trade trade = openBuyerTrade("trade-id", phase);
            List<Runnable> policyListeners = new ArrayList<>();
            Map<String, ?> notifications = initializeCenter(trade, policyListeners, closedPrompts);

            // The deposit confirms during a hold
            setHold(trade, Optional.of(TradeHold.SECURITY_ADVISORY_WAITS), policyListeners);
            phase.set(Trade.Phase.DEPOSIT_CONFIRMED);
            assertFalse(notifications.containsKey("trade-id"));
            setHold(trade, Optional.empty(), policyListeners);
            assertTrue(notifications.containsKey("trade-id"));

            // Another hold dismisses the prompt
            setHold(trade, Optional.of(TradeHold.SECURITY_ADVISORY_WAITS), policyListeners);
            assertFalse(notifications.containsKey("trade-id"));
            setHold(trade, Optional.empty(), policyListeners);
            assertTrue(notifications.containsKey("trade-id"));

            // The user has closed the prompt before the hold
            closedPrompts.add("NotificationCenter_DEPOSIT_CONFIRMEDtrade-id");
            setHold(trade, Optional.of(TradeHold.SECURITY_ADVISORY_WAITS), policyListeners);
            setHold(trade, Optional.empty(), policyListeners);
            assertFalse(notifications.containsKey("trade-id"));
        }
    }

    @Test
    void theEndOfAHoldAsksForAPaymentOnlyWhileItIsDue() throws Exception {
        try (MockedStatic<DevEnv> devEnv = mockStatic(DevEnv.class)) {
            devEnv.when(DevEnv::isIgnorePopupsInDevMode).thenReturn(true);
            SimpleObjectProperty<Trade.Phase> phase = new SimpleObjectProperty<>(Trade.Phase.DEPOSIT_PUBLISHED);
            Trade trade = openBuyerTrade("trade-id", phase);
            List<Runnable> policyListeners = new ArrayList<>();
            Map<String, ?> notifications = initializeCenter(trade, policyListeners, new HashSet<>());

            setHold(trade, Optional.of(TradeHold.SECURITY_ADVISORY_WAITS), policyListeners);
            setHold(trade, Optional.empty(), policyListeners);
            assertFalse(notifications.containsKey("trade-id"));

            setHold(trade, Optional.of(TradeHold.SECURITY_ADVISORY_WAITS), policyListeners);
            phase.set(Trade.Phase.FIAT_SENT);
            setHold(trade, Optional.empty(), policyListeners);
            assertFalse(notifications.containsKey("trade-id"));

            // The payout of a mediation can follow a deposit which has confirmed during the hold
            setHold(trade, Optional.of(TradeHold.SECURITY_ADVISORY_WAITS), policyListeners);
            phase.set(Trade.Phase.DEPOSIT_CONFIRMED);
            phase.set(Trade.Phase.PAYOUT_PUBLISHED);
            when(trade.isPayoutPublished()).thenReturn(true);
            setHold(trade, Optional.empty(), policyListeners);
            assertFalse(notifications.containsKey("trade-id"));
        }
    }

    @Test
    void openingADisputeDismissesThePaymentNotification() throws Exception {
        try (MockedStatic<DevEnv> devEnv = mockStatic(DevEnv.class)) {
            devEnv.when(DevEnv::isIgnorePopupsInDevMode).thenReturn(true);
            SimpleObjectProperty<Trade.Phase> phase = new SimpleObjectProperty<>(Trade.Phase.DEPOSIT_PUBLISHED);
            Trade trade = openBuyerTrade("trade-id", phase);
            SimpleObjectProperty<Trade.DisputeState> dispute = new SimpleObjectProperty<>(Trade.DisputeState.NO_DISPUTE);
            when(trade.disputeStateProperty()).thenReturn(dispute);
            when(trade.getDisputeState()).thenAnswer(invocation -> dispute.get());
            Map<String, ?> notifications = initializeCenter(trade, new ArrayList<>(), new HashSet<>());
            phase.set(Trade.Phase.DEPOSIT_CONFIRMED);
            assertTrue(notifications.containsKey("trade-id"));

            dispute.set(Trade.DisputeState.MEDIATION_STARTED_BY_PEER);

            assertFalse(notifications.containsKey("trade-id"));
        }
    }

    @Test
    void theEndOfAHoldDoesNotAskForAPaymentInADispute() throws Exception {
        try (MockedStatic<DevEnv> devEnv = mockStatic(DevEnv.class)) {
            devEnv.when(DevEnv::isIgnorePopupsInDevMode).thenReturn(true);
            SimpleObjectProperty<Trade.Phase> phase = new SimpleObjectProperty<>(Trade.Phase.DEPOSIT_PUBLISHED);
            Trade trade = openBuyerTrade("trade-id", phase);
            List<Runnable> policyListeners = new ArrayList<>();
            Map<String, ?> notifications = initializeCenter(trade, policyListeners, new HashSet<>());

            setHold(trade, Optional.of(TradeHold.BANNED), policyListeners);
            phase.set(Trade.Phase.DEPOSIT_CONFIRMED);
            when(trade.getDisputeState()).thenReturn(Trade.DisputeState.MEDIATION_REQUESTED);
            setHold(trade, Optional.empty(), policyListeners);

            assertFalse(notifications.containsKey("trade-id"));
        }
    }

    // The user has seen the trade when the deposit confirmed, and can have paid meanwhile
    @Test
    void aPolicyChangeWithoutAHoldDoesNotAskForThePayment() throws Exception {
        try (MockedStatic<DevEnv> devEnv = mockStatic(DevEnv.class)) {
            devEnv.when(DevEnv::isIgnorePopupsInDevMode).thenReturn(true);
            Set<String> closedPrompts = new HashSet<>(Set.of("NotificationCenter_DEPOSIT_CONFIRMEDtrade-id"));
            SimpleObjectProperty<Trade.Phase> phase = new SimpleObjectProperty<>(Trade.Phase.DEPOSIT_PUBLISHED);
            Trade trade = openBuyerTrade("trade-id", phase);
            List<Runnable> policyListeners = new ArrayList<>();
            Map<String, ?> notifications = initializeCenter(trade, policyListeners, closedPrompts);
            phase.set(Trade.Phase.DEPOSIT_CONFIRMED);
            closedPrompts.clear();

            policyListeners.forEach(Runnable::run);

            assertFalse(notifications.containsKey("trade-id"));
        }
    }

    // The step of the selected trade asks with its own popup
    @ParameterizedTest
    @CsvSource({
            // The hold closes the popup, and the user leaves the step before the hold ends
            "true, true, true",
            // The step is still open and shows its popup again
            "true, false, false",
            // The user has closed the popup before the hold, and can have paid meanwhile
            "false, true, false"})
    void theEndOfAHoldNotifiesInPlaceOfAPopupWhichTheHoldHasClosed(boolean isPopupClosedByHold,
                                                                   boolean isStepLeft,
                                                                   boolean isNotified) throws Exception {
        try (MockedStatic<DevEnv> devEnv = mockStatic(DevEnv.class)) {
            devEnv.when(DevEnv::isIgnorePopupsInDevMode).thenReturn(true);
            SimpleObjectProperty<Trade.Phase> phase = new SimpleObjectProperty<>(Trade.Phase.DEPOSIT_PUBLISHED);
            Trade trade = openBuyerTrade("trade-id", phase);
            List<Runnable> policyListeners = new ArrayList<>();
            Map<String, ?> notifications = initializeCenter(trade, policyListeners, new HashSet<>());
            when(currentPath.contains(PendingTradesView.class)).thenReturn(true);
            center.setSelectedTradeId("trade-id");
            phase.set(Trade.Phase.DEPOSIT_CONFIRMED);
            assertFalse(notifications.containsKey("trade-id"));

            setHold(trade, Optional.of(TradeHold.BANNED), policyListeners);
            if (isPopupClosedByHold) {
                center.onPaymentPopupHeld("trade-id");
            }
            if (isStepLeft) {
                when(currentPath.contains(PendingTradesView.class)).thenReturn(false);
                center.setSelectedTradeId(null);
            }
            setHold(trade, Optional.empty(), policyListeners);

            assertEquals(isNotified, notifications.containsKey("trade-id"));
        }
    }

    private static void setHold(Trade trade, Optional<TradeHold> hold, List<Runnable> policyListeners) {
        when(trade.getHold()).thenReturn(hold);
        policyListeners.forEach(Runnable::run);
    }

    private static Trade openBuyerTrade(String id, SimpleObjectProperty<Trade.Phase> phase) {
        Trade trade = buyerTrade(true, false, Optional.empty());
        when(trade.getId()).thenReturn(id);
        when(trade.getShortId()).thenReturn(id);
        when(trade.statePhaseProperty()).thenReturn(phase);
        when(trade.getTradePhase()).thenAnswer(invocation -> phase.get());
        when(trade.disputeStateProperty()).thenReturn(new SimpleObjectProperty<>(Trade.DisputeState.NO_DISPUTE));
        return trade;
    }

    @SuppressWarnings("unchecked")
    private Map<String, ?> initializeCenter(Trade trade,
                                            List<Runnable> policyListeners,
                                            Set<String> closedPrompts) throws ReflectiveOperationException {
        Preferences preferences = mock(Preferences.class);
        when(preferences.getUseAnimationsProperty()).thenReturn(new SimpleBooleanProperty(false));
        when(preferences.showAgain(anyString()))
                .thenAnswer(invocation -> !closedPrompts.contains(invocation.<String>getArgument(0)));
        DontShowAgainLookup.setPreferences(preferences);
        TradeManager tradeManager = mock(TradeManager.class);
        when(tradeManager.getObservableList()).thenReturn(FXCollections.observableArrayList(trade));
        MediationManager mediationManager = mock(MediationManager.class);
        when(mediationManager.getTradeIdsOfRefusedPeerDisputes()).thenReturn(FXCollections.observableArrayList());
        when(mediationManager.getTradeIdsOfHeldMessages()).thenReturn(FXCollections.observableArrayList());
        RefundManager refundManager = mock(RefundManager.class);
        when(refundManager.getTradeIdsOfRefusedPeerDisputes()).thenReturn(FXCollections.observableArrayList());
        when(refundManager.getTradeIdsOfHeldMessages()).thenReturn(FXCollections.observableArrayList());
        Navigation navigation = mock(Navigation.class);
        currentPath = mock(ViewPath.class);
        when(navigation.getCurrentPath()).thenReturn(currentPath);
        FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
        doAnswer(invocation -> policyListeners.add(invocation.getArgument(0)))
                .when(filterPolicyService).addListener(any());

        center = new NotificationCenter(tradeManager, mediationManager, refundManager,
                preferences, navigation, filterPolicyService);
        center.onAllServicesAndViewsInitialized();

        Field notificationsField = NotificationCenter.class.getDeclaredField("paymentNotificationsByTradeId");
        notificationsField.setAccessible(true);
        return (Map<String, ?>) notificationsField.get(center);
    }

    private static Trade buyerTrade(boolean sellerAccountScreened, boolean failed, Optional<TradeHold> hold) {
        Trade trade = mock(BuyerAsTakerTrade.class);
        when(trade.isSellerPaymentAccountScreened()).thenReturn(sellerAccountScreened);
        when(trade.hasFailed()).thenReturn(failed);
        when(trade.getHold()).thenReturn(hold);
        when(trade.getTradePhase()).thenReturn(Trade.Phase.DEPOSIT_CONFIRMED);
        useRealPaymentRule(trade);
        return trade;
    }

    private static void useRealPaymentRule(Trade trade) {
        when(trade.isPaymentDue()).thenCallRealMethod();
        when(trade.isDepositConfirmed()).thenCallRealMethod();
        when(trade.isFiatSent()).thenCallRealMethod();
        when(trade.getDisputeState()).thenReturn(Trade.DisputeState.NO_DISPUTE);
    }

    @Test
    void discardedQueuedPaymentNotificationIsSkippedAndAdvancesNotificationQueue() {
        RecordingNotification first = new RecordingNotification();
        AtomicBoolean paymentDisplayed = new AtomicBoolean();
        AtomicBoolean paymentFinished = new AtomicBoolean();
        NotificationCenter.DismissibleNotification payment = new NotificationCenter.DismissibleNotification(
                () -> true,
                ignored -> paymentFinished.set(true)) {
            @Override
            public void display() {
                paymentDisplayed.set(true);
            }
        };
        RecordingNotification third = new RecordingNotification();

        try {
            NotificationManager.queueForDisplay(first);
            NotificationManager.queueForDisplay(payment);
            NotificationManager.queueForDisplay(third);
            assertTrue(first.displayed);
            assertFalse(paymentDisplayed.get());
            assertFalse(third.displayed);

            payment.discard();
            NotificationManager.onHidden(first);

            assertFalse(paymentDisplayed.get());
            assertTrue(paymentFinished.get());
            assertTrue(third.displayed);
        } finally {
            NotificationManager.onHidden(third);
        }
    }

    @Test
    void queuedPaymentNotificationSkippedWhenTradeEntersHoldBeforeDisplay() {
        RecordingNotification first = new RecordingNotification();
        AtomicBoolean canDisplay = new AtomicBoolean(true);
        AtomicBoolean paymentDisplayed = new AtomicBoolean();
        AtomicBoolean paymentFinished = new AtomicBoolean();
        NotificationCenter.DismissibleNotification payment = new NotificationCenter.DismissibleNotification(
                canDisplay::get,
                ignored -> paymentFinished.set(true)) {
            @Override
            public void display() {
                paymentDisplayed.set(true);
            }
        };
        RecordingNotification third = new RecordingNotification();

        try {
            NotificationManager.queueForDisplay(first);
            NotificationManager.queueForDisplay(payment);
            NotificationManager.queueForDisplay(third);

            canDisplay.set(false);
            NotificationManager.onHidden(first);

            assertFalse(paymentDisplayed.get());
            assertTrue(paymentFinished.get());
            assertTrue(third.displayed);
        } finally {
            NotificationManager.onHidden(third);
        }
    }

    private static final class RecordingNotification extends Notification {
        private boolean displayed;

        @Override
        void onReadyForDisplay() {
            displayed = true;
        }
    }
}
