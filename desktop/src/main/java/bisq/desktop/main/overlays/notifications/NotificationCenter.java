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
import bisq.desktop.main.MainView;
import bisq.desktop.main.portfolio.PortfolioView;
import bisq.desktop.main.portfolio.pendingtrades.PendingTradesView;
import bisq.desktop.main.support.SupportView;
import bisq.desktop.main.support.dispute.client.DisputeClientView;
import bisq.desktop.main.support.dispute.client.mediation.MediationClientView;
import bisq.desktop.main.support.dispute.client.refund.RefundClientView;

import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.support.dispute.mediation.MediationManager;
import bisq.core.support.dispute.refund.RefundManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.MakerTrade;
import bisq.core.trade.model.bisq_v1.BuyerTrade;
import bisq.core.trade.model.bisq_v1.SellerTrade;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.user.DontShowAgainLookup;
import bisq.core.user.Preferences;

import bisq.common.UserThread;

import com.google.common.annotations.VisibleForTesting;
import com.google.inject.Inject;

import javax.inject.Singleton;

import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

@Slf4j
@Singleton
public class NotificationCenter {

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Static
    ///////////////////////////////////////////////////////////////////////////////////////////

    @SuppressWarnings("MismatchedQueryAndUpdateOfCollection")
    private final static List<Notification> notifications = new ArrayList<>();
    private Consumer<String> selectItemByTradeIdConsumer;

    static void add(Notification notification) {
        notifications.add(notification);
    }

    static boolean useAnimations;

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Instance fields
    ///////////////////////////////////////////////////////////////////////////////////////////

    private final TradeManager tradeManager;
    private final MediationManager mediationManager;
    private final RefundManager refundManager;
    private final Navigation navigation;
    private final FilterPolicyService filterPolicyService;

    private final Map<String, Subscription> disputeStateSubscriptionsMap = new HashMap<>();
    private final Map<String, Subscription> tradePhaseSubscriptionsMap = new HashMap<>();
    private final Map<String, Subscription> sellerAccountScreenedSubscriptionsMap = new HashMap<>();
    private final Map<String, Subscription> errorMessageSubscriptionsMap = new HashMap<>();
    private final Map<String, DismissibleNotification> paymentNotificationsByTradeId = new HashMap<>();
    // The trades for which a hold has suppressed or dismissed the request to pay
    private final Set<String> tradeIdsWithHeldPaymentRequest = new HashSet<>();
    @Nullable
    private String selectedTradeId;

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor, initialisation
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    public NotificationCenter(TradeManager tradeManager,
                              MediationManager mediationManager,
                              RefundManager refundManager,
                              Preferences preferences,
                              Navigation navigation,
                              FilterPolicyService filterPolicyService) {
        this.tradeManager = tradeManager;
        this.mediationManager = mediationManager;
        this.refundManager = refundManager;
        this.navigation = navigation;
        this.filterPolicyService = filterPolicyService;

        EasyBind.subscribe(preferences.getUseAnimationsProperty(), useAnimations -> NotificationCenter.useAnimations = useAnimations);
    }

    public void onAllServicesAndViewsInitialized() {
        filterPolicyService.addListener(this::updatePaymentNotifications);

        tradeManager.getObservableList().addListener((ListChangeListener<Trade>) change -> {
            change.next();
            if (change.wasRemoved()) {
                change.getRemoved().forEach(trade -> {
                    String tradeId = trade.getId();
                    dismissPaymentNotification(tradeId);
                    tradeIdsWithHeldPaymentRequest.remove(tradeId);
                    if (disputeStateSubscriptionsMap.containsKey(tradeId)) {
                        disputeStateSubscriptionsMap.get(tradeId).unsubscribe();
                        disputeStateSubscriptionsMap.remove(tradeId);
                    }

                    if (tradePhaseSubscriptionsMap.containsKey(tradeId)) {
                        tradePhaseSubscriptionsMap.get(tradeId).unsubscribe();
                        tradePhaseSubscriptionsMap.remove(tradeId);
                    }

                    if (sellerAccountScreenedSubscriptionsMap.containsKey(tradeId)) {
                        sellerAccountScreenedSubscriptionsMap.get(tradeId).unsubscribe();
                        sellerAccountScreenedSubscriptionsMap.remove(tradeId);
                    }

                    if (errorMessageSubscriptionsMap.containsKey(tradeId)) {
                        errorMessageSubscriptionsMap.get(tradeId).unsubscribe();
                        errorMessageSubscriptionsMap.remove(tradeId);
                    }
                });
            }
            if (change.wasAdded()) {
                change.getAddedSubList().forEach(this::subscribeToTrade);
            }
        });

        tradeManager.getObservableList().forEach(this::subscribeToTrade);

        observeRefusedPeerDisputes(mediationManager.getTradeIdsOfRefusedPeerDisputes(),
                Res.get("shared.mediationCase"));
        observeRefusedPeerDisputes(refundManager.getTradeIdsOfRefusedPeerDisputes(), Res.get("shared.dispute"));
        observeHeldMessages(mediationManager.getTradeIdsOfHeldMessages());
        observeHeldMessages(refundManager.getTradeIdsOfHeldMessages());
    }

    private void subscribeToTrade(Trade trade) {
        String tradeId = trade.getId();
        if (disputeStateSubscriptionsMap.containsKey(tradeId)) {
            log.debug("We have already an entry in disputeStateSubscriptionsMap.");
        } else {
            Subscription disputeStateSubscription = EasyBind.subscribe(trade.disputeStateProperty(),
                    disputeState -> onDisputeStateChanged(trade, disputeState));
            disputeStateSubscriptionsMap.put(tradeId, disputeStateSubscription);
        }

        if (tradePhaseSubscriptionsMap.containsKey(tradeId)) {
            log.debug("We have already an entry in tradePhaseSubscriptionsMap.");
        } else {
            Subscription tradePhaseSubscription = EasyBind.subscribe(trade.statePhaseProperty(),
                    phase -> onTradePhaseChanged(trade, phase));
            tradePhaseSubscriptionsMap.put(tradeId, tradePhaseSubscription);
        }

        if (!sellerAccountScreenedSubscriptionsMap.containsKey(tradeId) &&
                trade instanceof BuyerTrade &&
                trade.sellerPaymentAccountScreenedProperty() != null) {
            ChangeListener<Boolean> listener = (observable, oldValue, newValue) -> {
                if (Boolean.TRUE.equals(newValue) && trade.getTradePhase() == Trade.Phase.DEPOSIT_CONFIRMED) {
                    onTradePhaseChanged(trade, Trade.Phase.DEPOSIT_CONFIRMED);
                }
            };
            trade.sellerPaymentAccountScreenedProperty().addListener(listener);
            sellerAccountScreenedSubscriptionsMap.put(tradeId,
                    () -> trade.sellerPaymentAccountScreenedProperty().removeListener(listener));
        }

        if (!errorMessageSubscriptionsMap.containsKey(tradeId) &&
                trade instanceof BuyerTrade &&
                trade.errorMessageProperty() != null) {
            ChangeListener<String> errorListener = (observable, oldValue, newValue) -> {
                if (newValue != null) {
                    dismissPaymentNotification(tradeId);
                }
            };
            trade.errorMessageProperty().addListener(errorListener);
            errorMessageSubscriptionsMap.put(tradeId,
                    () -> trade.errorMessageProperty().removeListener(errorListener));
        }
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Setter/Getter
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Nullable
    public String getSelectedTradeId() {
        return selectedTradeId;
    }

    public void setSelectedTradeId(@Nullable String selectedTradeId) {
        this.selectedTradeId = selectedTradeId;
    }

    public void setSelectItemByTradeIdConsumer(Consumer<String> selectItemByTradeIdConsumer) {
        this.selectItemByTradeIdConsumer = selectItemByTradeIdConsumer;
    }

    // The payment step of the selected trade asks with its own popup. If a hold closes the popup, the user can have left
    // the step when the hold ends.
    public void onPaymentPopupHeld(String tradeId) {
        tradeIdsWithHeldPaymentRequest.add(tradeId);
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Private
    ///////////////////////////////////////////////////////////////////////////////////////////

    private void onTradePhaseChanged(Trade trade, Trade.Phase phase) {
        if (trade instanceof BuyerTrade) {
            if (phase != Trade.Phase.DEPOSIT_CONFIRMED) {
                dismissPaymentNotification(trade.getId());
            } else if (trade.getHold().isPresent()) {
                tradeIdsWithHeldPaymentRequest.add(trade.getId());
            }
        }
        String message = getTradePhaseMessage(trade, phase);

        if (message != null) {
            String key = "NotificationCenter_" + phase.name() + trade.getId();
            if (DontShowAgainLookup.showAgain(key)) {
                boolean isBuyerPaymentPrompt = trade instanceof BuyerTrade &&
                        phase == Trade.Phase.DEPOSIT_CONFIRMED;
                Notification notification;
                if (isBuyerPaymentPrompt) {
                    if (paymentNotificationsByTradeId.containsKey(trade.getId())) {
                        return;
                    }
                    DismissibleNotification paymentNotification = new DismissibleNotification(
                            () -> trade.isPaymentDue() && tradeManager.getObservableList().contains(trade),
                            finished -> {
                                if (paymentNotificationsByTradeId.get(trade.getId()) == finished) {
                                    paymentNotificationsByTradeId.remove(trade.getId());
                                }
                            });
                    paymentNotificationsByTradeId.put(trade.getId(), paymentNotification);
                    notification = paymentNotification;
                } else {
                    notification = new Notification();
                }
                notification.tradeHeadLine(trade.getShortId()).message(message);
                if (navigation.getCurrentPath() != null && !navigation.getCurrentPath().contains(PendingTradesView.class)) {
                    notification.actionButtonTextWithGoTo("navigation.portfolio.pending")
                            .onAction(() -> {
                                DontShowAgainLookup.dontShowAgain(key, true);
                                navigation.navigateTo(MainView.class, PortfolioView.class, PendingTradesView.class);
                                if (selectItemByTradeIdConsumer != null)
                                    UserThread.runAfter(() -> selectItemByTradeIdConsumer.accept(trade.getId()), 1);
                            })
                            .onClose(() -> DontShowAgainLookup.dontShowAgain(key, true))
                            .show();
                } else if (selectedTradeId != null && !trade.getId().equals(selectedTradeId)) {
                    notification.actionButtonText(Res.get("notification.trade.selectTrade"))
                            .onAction(() -> {
                                DontShowAgainLookup.dontShowAgain(key, true);
                                if (selectItemByTradeIdConsumer != null)
                                    selectItemByTradeIdConsumer.accept(trade.getId());
                            })
                            .onClose(() -> DontShowAgainLookup.dontShowAgain(key, true))
                            .show();
                } else if (isBuyerPaymentPrompt) {
                    paymentNotificationsByTradeId.remove(trade.getId(), notification);
                }
            }
        }
    }

    // As the user has not closed a request which a hold has kept back, the buyer gets it once the hold has ended
    private void updatePaymentNotifications() {
        for (Trade trade : tradeManager.getObservableList()) {
            String tradeId = trade.getId();
            if (trade.getHold().isPresent()) {
                if (paymentNotificationsByTradeId.containsKey(tradeId)) {
                    dismissPaymentNotification(tradeId);
                    tradeIdsWithHeldPaymentRequest.add(tradeId);
                }
            } else if (tradeIdsWithHeldPaymentRequest.remove(tradeId) && trade.isPaymentDue()) {
                onTradePhaseChanged(trade, Trade.Phase.DEPOSIT_CONFIRMED);
            }
        }
    }

    private void dismissPaymentNotification(String tradeId) {
        DismissibleNotification notification = paymentNotificationsByTradeId.remove(tradeId);
        if (notification != null) {
            notification.discard();
        }
    }

    @VisibleForTesting
    static class DismissibleNotification extends Notification {
        private final BooleanSupplier canDisplay;
        private final Consumer<DismissibleNotification> onFinished;
        private boolean isDiscarded;

        DismissibleNotification(BooleanSupplier canDisplay, Consumer<DismissibleNotification> onFinished) {
            this.canDisplay = canDisplay;
            this.onFinished = onFinished;
        }

        void discard() {
            isDiscarded = true;
            if (stage != null) {
                hide();
            }
        }

        @Override
        void onReadyForDisplay() {
            if (isDiscarded || !canDisplay.getAsBoolean()) {
                onHidden();
                isHiddenProperty.set(true);
            } else {
                super.onReadyForDisplay();
            }
        }

        @Override
        protected void onHidden() {
            super.onHidden();
            onFinished.accept(this);
        }
    }

    @VisibleForTesting
    @Nullable
    static String getTradePhaseMessage(Trade trade, Trade.Phase phase) {
        if (trade.isPayoutPublished() && !trade.isWithdrawn()) {
            return Res.get("notification.trade.completed");
        }
        String message = null;
        if (trade instanceof MakerTrade &&
                phase.ordinal() == Trade.Phase.DEPOSIT_PUBLISHED.ordinal()) {
            final String role = trade instanceof BuyerTrade ? Res.get("shared.seller") : Res.get("shared.buyer");
            message = Res.get("notification.trade.accepted", role);
        }

        if (trade instanceof BuyerTrade && phase.ordinal() == Trade.Phase.DEPOSIT_CONFIRMED.ordinal()) {
            if (trade.isPaymentDue()) {
                message = Res.get("notification.trade.confirmed");
            }
        } else if (trade instanceof SellerTrade && phase.ordinal() == Trade.Phase.FIAT_SENT.ordinal()) {
            message = Res.get("notification.trade.paymentStarted");
        }
        return message;
    }

    private void onDisputeStateChanged(Trade trade, Trade.DisputeState disputeState) {
        if (disputeState != Trade.DisputeState.NO_DISPUTE) {
            dismissPaymentNotification(trade.getId());
            tradeIdsWithHeldPaymentRequest.remove(trade.getId());
        }

        String message = null;
        if (refundManager.findOwnDispute(trade.getId()).isPresent()) {
            String disputeOrTicket = refundManager.findOwnDispute(trade.getId()).get().isSupportTicket() ?
                    Res.get("shared.supportTicket") :
                    Res.get("shared.dispute");
            switch (disputeState) {
                case NO_DISPUTE:
                    break;
                case REFUND_REQUESTED:
                    break;
                case REFUND_REQUEST_STARTED_BY_PEER:
                    message = Res.get("notification.trade.peerOpenedDispute", disputeOrTicket);
                    break;
                case REFUND_REQUEST_CLOSED:
                    message = Res.get("notification.trade.disputeClosed", disputeOrTicket);
                    break;
                default:
//                    if (DevEnv.isDevMode()) {
//                        log.error("refundManager must not contain mediation or arbitration disputes. disputeState={}", disputeState);
//                        throw new RuntimeException("arbitrationDisputeManager must not contain mediation disputes");
//                    }
                    break;
            }
            if (message != null) {
                goToSupport(trade, message, false);
            }
        } else if (mediationManager.findOwnDispute(trade.getId()).isPresent()) {
            String disputeOrTicket = mediationManager.findOwnDispute(trade.getId()).get().isSupportTicket() ?
                    Res.get("shared.supportTicket") :
                    Res.get("shared.mediationCase");
            switch (disputeState) {
                // TODO
                case MEDIATION_REQUESTED:
                    break;
                case MEDIATION_STARTED_BY_PEER:
                    message = Res.get("notification.trade.peerOpenedDispute", disputeOrTicket);
                    break;
                case MEDIATION_CLOSED:
                    message = Res.get("notification.trade.disputeResolved", disputeOrTicket);
                    break;
                default:
//                    if (DevEnv.isDevMode()) {
//                        log.error("mediationDisputeManager must not contain arbitration or refund disputes. disputeState={}", disputeState);
//                        throw new RuntimeException("mediationDisputeManager must not contain arbitration disputes");
//                    }
                    break;
            }
            if (message != null) {
                goToSupport(trade, message, true);
            }
        }
    }

    private void goToSupport(Trade trade, String message, boolean isMediation) {
        Notification notification = new Notification().disputeHeadLine(trade.getShortId()).message(message);
        Class<? extends DisputeClientView> viewClass = isMediation ?
                MediationClientView.class :
                RefundClientView.class;
        if (navigation.getCurrentPath() != null && !navigation.getCurrentPath().contains(viewClass)) {
            notification.actionButtonTextWithGoTo("navigation.support")
                    .onAction(() -> navigation.navigateTo(MainView.class, SupportView.class, viewClass))
                    .show();
        } else {
            notification.show();
        }
    }

    // Our node refused a case that the peer opened, as it was not addressed to us, and we have no case for the trade.
    // The agent might not see the refusal, so only the trader can act.
    private void observeRefusedPeerDisputes(ObservableList<String> tradeIds, String caseName) {
        observeTradeIds(tradeIds,
                tradeId -> showTradeNotification(tradeId,
                        Res.get("notification.trade.peerDisputeRefused", caseName),
                        Notification::new));
    }

    // Only as long as the message waits, as the notification can be queued or open when the ban of the agent ends
    private void observeHeldMessages(ObservableList<String> tradeIds) {
        Map<String, DismissibleNotification> notificationsByTradeId = new HashMap<>();
        observeTradeIds(tradeIds,
                tradeId -> showTradeNotification(tradeId,
                        Res.get("notification.trade.agentMessageHeld"),
                        () -> {
                            DismissibleNotification notification = new DismissibleNotification(
                                    () -> tradeIds.contains(tradeId),
                                    finished -> notificationsByTradeId.remove(tradeId, finished));
                            notificationsByTradeId.put(tradeId, notification);
                            return notification;
                        }));
        tradeIds.addListener((ListChangeListener<String>) change -> {
            while (change.next()) {
                change.getRemoved().forEach(tradeId -> {
                    DismissibleNotification notification = notificationsByTradeId.remove(tradeId);
                    if (notification != null) {
                        notification.discard();
                    }
                });
            }
        });
    }

    private static void observeTradeIds(ObservableList<String> tradeIds, Consumer<String> handler) {
        tradeIds.forEach(handler);
        tradeIds.addListener((ListChangeListener<String>) change -> {
            while (change.next()) {
                if (change.wasAdded()) {
                    change.getAddedSubList().forEach(handler);
                }
            }
        });
    }

    private void showTradeNotification(String tradeId, String message, Supplier<Notification> notificationSupplier) {
        tradeManager.getTradeById(tradeId).ifPresent(trade -> {
            Notification notification = notificationSupplier.get().tradeHeadLine(trade.getShortId())
                    .message(message);
            if (navigation.getCurrentPath() != null && !navigation.getCurrentPath().contains(PendingTradesView.class)) {
                notification.actionButtonTextWithGoTo("navigation.portfolio.pending")
                        .onAction(() -> {
                            navigation.navigateTo(MainView.class, PortfolioView.class, PendingTradesView.class);
                            if (selectItemByTradeIdConsumer != null) {
                                UserThread.runAfter(() -> selectItemByTradeIdConsumer.accept(tradeId), 1);
                            }
                        });
            } else if (selectedTradeId != null && !tradeId.equals(selectedTradeId) &&
                    selectItemByTradeIdConsumer != null) {
                notification.actionButtonText(Res.get("notification.trade.selectTrade"))
                        .onAction(() -> selectItemByTradeIdConsumer.accept(tradeId));
            }
            notification.show();
        });
    }
}
