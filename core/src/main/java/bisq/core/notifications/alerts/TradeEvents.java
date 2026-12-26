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
import bisq.core.notifications.MobileMessage;
import bisq.core.notifications.MobileMessageType;
import bisq.core.notifications.MobileNotificationService;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.bisq_v1.Trade;

import bisq.common.crypto.KeyRing;
import bisq.common.crypto.PubKeyRing;

import javax.inject.Inject;
import javax.inject.Singleton;

import javafx.collections.ListChangeListener;
import javafx.util.Subscription;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Singleton
public class TradeEvents {
    private final PubKeyRing pubKeyRing;
    private final TradeManager tradeManager;
    private final MobileNotificationService mobileNotificationService;
    private final FilterPolicyService filterPolicyService;
    // Not by the ID, as an earlier attempt to take the same offer has the same one
    private final Map<Trade, Runnable> heldAlertByTrade = new HashMap<>();
    private final Map<Trade, Subscription> subscriptions = new HashMap<>();

    @Inject
    public TradeEvents(TradeManager tradeManager,
                       KeyRing keyRing,
                       MobileNotificationService mobileNotificationService,
                       FilterPolicyService filterPolicyService) {
        this.tradeManager = tradeManager;
        this.mobileNotificationService = mobileNotificationService;
        this.filterPolicyService = filterPolicyService;
        this.pubKeyRing = keyRing.getPubKeyRing();
    }

    public void onAllServicesInitialized() {
        tradeManager.getObservableList().addListener((ListChangeListener<Trade>) c -> {
            while (c.next()) {
                c.getRemoved().forEach(trade -> {
                    heldAlertByTrade.remove(trade);
                    Subscription subscription = subscriptions.remove(trade);
                    if (subscription != null) {
                        subscription.unsubscribe();
                    }
                });
                c.getAddedSubList().forEach(this::setTradePhaseListener);
            }
        });
        tradeManager.getObservableList().forEach(this::setTradePhaseListener);
        filterPolicyService.addListener(this::sendHeldAlerts);
    }

    private void setTradePhaseListener(Trade trade) {
        log.info("We got a new trade. id={}", trade.getId());
        if (!trade.isPayoutPublished()) {
            AtomicBoolean buyerDepositConfirmedAlertSent = new AtomicBoolean();
            Subscription subscription = trade.statePhaseProperty().subscribe((oldValue, newValue) -> {
                String msg = null;
                String shortId = trade.getShortId();
                switch (newValue) {
                    case INIT:
                    case TAKER_FEE_PUBLISHED:
                    case DEPOSIT_PUBLISHED:
                        break;
                    case DEPOSIT_CONFIRMED:
                        maybeSendBuyerDepositConfirmedAlert(trade, buyerDepositConfirmedAlertSent);
                        break;
                    case FIAT_SENT:
                        // We only notify the seller
                        if (trade.getContract() != null && pubKeyRing.equals(trade.getContract().getSellerPubKeyRing()))
                            msg = Res.get("account.notifications.trade.message.msg.started", shortId);
                        break;
                    case FIAT_RECEIVED:
                        break;
                    case PAYOUT_PUBLISHED:
                        // We only notify the buyer
                        if (trade.getContract() != null && pubKeyRing.equals(trade.getContract().getBuyerPubKeyRing()))
                            msg = Res.get("account.notifications.trade.message.msg.completed", shortId);
                        break;
                    case WITHDRAWN:
                        break;
                }
                if (msg != null) {
                    sendTradeMessage(shortId, msg);
                }
            });
            if (trade.sellerPaymentAccountScreenedProperty() != null) {
                subscription = subscription.and(trade.sellerPaymentAccountScreenedProperty()
                        .subscribe((oldValue, newValue) -> {
                            if (Boolean.TRUE.equals(newValue)) {
                                maybeSendBuyerDepositConfirmedAlert(trade, buyerDepositConfirmedAlertSent);
                            }
                        }));
            }
            subscriptions.put(trade, subscription);
            // The hold can have kept back the alert before a restart
            if (trade.getHold().isPresent()) {
                maybeSendBuyerDepositConfirmedAlert(trade, buyerDepositConfirmedAlertSent);
            }
        }
    }

    private void maybeSendBuyerDepositConfirmedAlert(Trade trade, AtomicBoolean alreadySent) {
        if (alreadySent.get() ||
                trade.getContract() == null ||
                !pubKeyRing.equals(trade.getContract().getBuyerPubKeyRing())) {
            return;
        }
        if (trade.getHold().isPresent()) {
            heldAlertByTrade.put(trade, () -> maybeSendBuyerDepositConfirmedAlert(trade, alreadySent));
        } else if (trade.isPaymentDue()) {
            alreadySent.set(true);
            sendTradeMessage(trade.getShortId(),
                    Res.get("account.notifications.trade.message.msg.conf", trade.getShortId()));
        }
    }

    // An alert whose hold goes on is held again
    private void sendHeldAlerts() {
        List<Runnable> heldAlerts = List.copyOf(heldAlertByTrade.values());
        heldAlertByTrade.clear();
        heldAlerts.forEach(Runnable::run);
    }

    private void sendTradeMessage(String shortId, String msg) {
        MobileMessage message = new MobileMessage(Res.get("account.notifications.trade.message.title"),
                msg,
                shortId,
                MobileMessageType.TRADE);
        try {
            mobileNotificationService.sendMessage(message);
        } catch (Exception e) {
            log.error(e.toString());
            e.printStackTrace();
        }
    }

    public static List<MobileMessage> getTestMessages() {
        String shortId = UUID.randomUUID().toString().substring(0, 8);
        List<MobileMessage> list = new ArrayList<>();
        list.add(new MobileMessage(Res.get("account.notifications.trade.message.title"),
                Res.get("account.notifications.trade.message.msg.conf", shortId),
                shortId,
                MobileMessageType.TRADE));
        list.add(new MobileMessage(Res.get("account.notifications.trade.message.title"),
                Res.get("account.notifications.trade.message.msg.started", shortId),
                shortId,
                MobileMessageType.TRADE));
        list.add(new MobileMessage(Res.get("account.notifications.trade.message.title"),
                Res.get("account.notifications.trade.message.msg.completed", shortId),
                shortId,
                MobileMessageType.TRADE));
        return list;
    }
}
