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
import bisq.desktop.common.model.ActivatableWithDataModel;
import bisq.desktop.common.model.ViewModel;
import bisq.desktop.main.overlays.popups.Popup;
import bisq.desktop.util.DisplayUtils;
import bisq.desktop.util.GUIUtil;

import bisq.core.account.witness.AccountAgeWitnessService;
import bisq.core.btc.wallet.Restrictions;
import bisq.core.locale.Res;
import bisq.core.network.MessageState;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferUtil;
import bisq.core.payment.StableCoinAccount;
import bisq.core.provider.fee.FeeService;
import bisq.core.provider.mempool.FeeValidationStatus;
import bisq.core.provider.mempool.MempoolService;
import bisq.core.trade.ClosedTradableManager;
import bisq.core.trade.bisq_v1.TradeUtil;
import bisq.core.trade.model.bisq_v1.BuyerTrade;
import bisq.core.trade.model.bisq_v1.Contract;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.user.DontShowAgainLookup;
import bisq.core.user.User;
import bisq.core.util.FormattingUtils;
import bisq.core.util.VolumeUtil;
import bisq.core.util.coin.BsqFormatter;
import bisq.core.util.coin.CoinFormatter;
import bisq.core.util.validation.BtcAddressValidator;

import bisq.network.p2p.P2PService;

import bisq.common.ClockWatcher;
import bisq.common.UserThread;
import bisq.common.app.DevEnv;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.Transaction;

import com.google.inject.Inject;

import javax.inject.Named;

import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import javafx.beans.property.ObjectProperty;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.SimpleObjectProperty;

import javafx.collections.FXCollections;
import javafx.collections.ObservableMap;

import java.time.Duration;
import java.time.Instant;

import java.util.Date;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import lombok.Getter;

import javax.annotation.Nullable;

import static bisq.desktop.main.portfolio.pendingtrades.PendingTradesViewModel.SellerState.UNDEFINED;
import static com.google.common.base.Preconditions.checkNotNull;

public class PendingTradesViewModel extends ActivatableWithDataModel<PendingTradesDataModel> implements ViewModel {

    @Getter
    @Nullable
    private Trade trade;

    interface State {
    }

    enum BuyerState implements State {
        UNDEFINED,
        STEP1,
        STEP2,
        STEP3,
        STEP4
    }

    enum SellerState implements State {
        UNDEFINED,
        STEP1,
        STEP2,
        STEP3,
        STEP4
    }

    public final CoinFormatter btcFormatter;
    private final BsqFormatter bsqFormatter;
    public final BtcAddressValidator btcAddressValidator;
    final AccountAgeWitnessService accountAgeWitnessService;
    public final P2PService p2PService;
    private final MempoolService mempoolService;
    private final ClosedTradableManager closedTradableManager;
    private final OfferUtil offerUtil;
    private final TradeUtil tradeUtil;
    public final ClockWatcher clockWatcher;
    @Getter
    private final Navigation navigation;
    @Getter
    private final User user;

    private final ObjectProperty<BuyerState> buyerState = new SimpleObjectProperty<>();
    private final ObjectProperty<SellerState> sellerState = new SimpleObjectProperty<>();
    @Getter
    private final ObjectProperty<MessageState> messageStateProperty = new SimpleObjectProperty<>(MessageState.UNDEFINED);
    private Subscription tradeStateSubscription;
    private Subscription messageStateSubscription;
    // Transient, UI-local marker: trades whose deposit tx every block explorer reported as unknown,
    // keyed to the time of the first such observation. Not persisted, so a restart re-evaluates the
    // situation from scratch. Observable so the view can reveal the "move to failed trades" column
    // as soon as the (asynchronous) lookup comes back.
    private final ObservableMap<String, Instant> deadDepositUnknownSince = FXCollections.observableHashMap();
    private final Set<String> deadDepositRechecksInFlight = new HashSet<>();

    // A transaction broadcast moments ago may not have reached the explorers yet, so the move to
    // failed trades is only authorized by a second unanimous not-found answer arriving at least
    // this long after the first observation.
    static final Duration DEAD_DEPOSIT_SAFETY_INTERVAL = Duration.ofMinutes(30);


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor, initialization
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    public PendingTradesViewModel(PendingTradesDataModel dataModel,
                                  @Named(FormattingUtils.BTC_FORMATTER_KEY) CoinFormatter btcFormatter,
                                  BsqFormatter bsqFormatter,
                                  BtcAddressValidator btcAddressValidator,
                                  P2PService p2PService,
                                  MempoolService mempoolService,
                                  ClosedTradableManager closedTradableManager,
                                  OfferUtil offerUtil,
                                  TradeUtil tradeUtil,
                                  AccountAgeWitnessService accountAgeWitnessService,
                                  ClockWatcher clockWatcher,
                                  Navigation navigation,
                                  User user) {
        super(dataModel);

        this.btcFormatter = btcFormatter;
        this.bsqFormatter = bsqFormatter;
        this.btcAddressValidator = btcAddressValidator;
        this.p2PService = p2PService;
        this.mempoolService = mempoolService;
        this.closedTradableManager = closedTradableManager;
        this.offerUtil = offerUtil;
        this.tradeUtil = tradeUtil;
        this.accountAgeWitnessService = accountAgeWitnessService;
        this.clockWatcher = clockWatcher;
        this.navigation = navigation;
        this.user = user;
    }


    @Override
    protected void deactivate() {
        if (tradeStateSubscription != null) {
            tradeStateSubscription.unsubscribe();
            tradeStateSubscription = null;
        }

        if (messageStateSubscription != null) {
            messageStateSubscription.unsubscribe();
            messageStateSubscription = null;
        }
    }

    // Don't set own listener as we need to control the order of the calls
    public void onSelectedItemChanged(PendingTradesListItem selectedItem) {
        if (tradeStateSubscription != null) {
            tradeStateSubscription.unsubscribe();
            sellerState.set(SellerState.UNDEFINED);
            buyerState.set(BuyerState.UNDEFINED);
        }

        if (messageStateSubscription != null) {
            messageStateSubscription.unsubscribe();
            messageStateProperty.set(MessageState.UNDEFINED);
        }

        if (selectedItem != null) {
            this.trade = selectedItem.getTrade();
            tradeStateSubscription = EasyBind.subscribe(trade.stateProperty(), this::onTradeStateChanged);

            messageStateSubscription = EasyBind.subscribe(trade.getProcessModel().getPaymentStartedMessageStateProperty(), this::onMessageStateChanged);
        }
    }

    public void setMessageStateProperty(MessageState messageState) {
        if (messageStateProperty.get() == MessageState.ACKNOWLEDGED) {
            log.warn("We have already an ACKNOWLEDGED message received. " +
                    "We would not expect any other message after that. Received messageState={}", messageState);
            return;
        }

        if (trade != null)
            trade.getProcessModel().setPaymentStartedMessageState(messageState);
    }

    private void onMessageStateChanged(MessageState messageState) {
        messageStateProperty.set(messageState);
    }

    public void checkForTimeoutAtTradeStep1() {
        // Pin the trade we are checking. The lookup is asynchronous and can take minutes, while the
        // field follows the user's selection, so the result must not be applied to another trade.
        Trade trade = this.trade;
        if (trade == null) {
            return;
        }
        if (trade.getDepositTxId() == null) {
            return;
        }
        // Trade is waiting confirmation.  If it has been unconfirmed for too long, prompt the user.
        long unconfirmedHours = Duration.between(trade.getDate().toInstant(), Instant.now()).toHours();
        if (unconfirmedHours >= 24 && !trade.hasFailed()) {
            // PR #6994 - only show a warning popup if a block explorer says it has confirmed
            mempoolService.checkTxIsConfirmed(trade.getDepositTxId(), (validator -> {
                if (validator.getStatus() == FeeValidationStatus.NACK_TX_LOOKUP_UNREACHABLE) {
                    // We could not get an answer from any block explorer, so we know nothing.
                    log.info("Mempool lookup of deposit tx for trade {} could not reach any block explorer",
                            trade.getShortId());
                    return;
                }
                long confirms = validator.parseJsonValidateTx();
                log.info("Mempool lookup of deposit tx returned {} confirms for trade {}", confirms, trade.getShortId());
                if (confirms >= 0) {
                    // A provider returned a status for the tx, so it is not gone from the network,
                    // whatever its confirmation count. Drop an earlier unknown-to-all verdict.
                    deadDepositUnknownSince.remove(trade.getId());
                }
                if (confirms >= 1) {
                    String key = "tradeUnconfirmedTooLong_" + trade.getShortId();
                    if (DontShowAgainLookup.showAgain(key)) {
                        new Popup().warning(Res.get("portfolio.pending.unconfirmedTooLong", trade.getShortId(), unconfirmedHours))
                                .dontShowAgainId(key)
                                .actionButtonText(Res.get("settings.net.reSyncSPVChainButton"))
                                .closeButtonText(Res.get("shared.ok"))
                                .onAction(GUIUtil::reSyncSPVChain)
                                .show();
                    }
                } else if (validator.getStatus() == FeeValidationStatus.NACK_BTC_TX_NOT_FOUND) {
                    if (lacksDepositBroadcastEvidence(trade)) {
                        // The seller sends DepositTxAndDelayedPayoutTxMessage before publishing the
                        // deposit tx (fiat publication even waits for its delivery), so the buyer
                        // can hold a signed deposit tx which was never broadcast. The explorers
                        // truthfully not knowing it does not mean it is dead then; the seller can
                        // still publish it later.
                        log.info("Deposit tx of trade {} is unknown to all block explorers, but we have " +
                                "no evidence it was ever broadcast, so no verdict is derived from that",
                                trade.getShortId());
                        return;
                    }
                    // Every block explorer positively reported the deposit tx as unknown, which is what
                    // it looks like when one of its inputs has since been spent by another transaction.
                    // Nodes will then neither relay nor mine it. Keep the first observation time: the
                    // move to failed trades only unlocks after DEAD_DEPOSIT_SAFETY_INTERVAL.
                    deadDepositUnknownSince.putIfAbsent(trade.getId(), Instant.now());
                    String key = "tradeDepositTxDead_" + trade.getShortId();
                    if (DontShowAgainLookup.showAgain(key)) {
                        new Popup().warning(Res.get("portfolio.pending.depositTxDead", trade.getShortId(), unconfirmedHours))
                                .dontShowAgainId(key)
                                .actionButtonText(Res.get("settings.net.reSyncSPVChainButton"))
                                .closeButtonText(Res.get("shared.ok"))
                                .onAction(GUIUtil::reSyncSPVChain)
                                .show();
                    }
                }
                // confirms == 0 means the tx is sitting in a mempool: valid, just slow. Stay silent.
            }));
        }
    }

    public void checkTakerFeeTx(Trade trade) {
        UserThread.runAfter(() -> {
            mempoolService.validateOfferTakerTx(trade, (txValidator -> {
                if (txValidator.getStatus().fail()) {
                    String errorMessage = txValidator.getStatus().toString();
                    log.warn(errorMessage);
                    // prompt user to open mediation
                    if (trade.getDisputeState() == Trade.DisputeState.NO_DISPUTE) {
                        UserThread.runAfter(() -> {
                            Popup popup = new Popup();
                            popup.headLine(Res.get("portfolio.pending.openSupportTicket.headline"))
                                    .message(Res.get("portfolio.pending.invalidTx", errorMessage))
                                    .actionButtonText(Res.get("portfolio.pending.openSupportTicket.headline"))
                                    .onAction(dataModel::onOpenSupportTicket)
                                    .closeButtonText(Res.get("shared.cancel"))
                                    .onClose(popup::hide)
                                    .show();
                        }, 100, TimeUnit.MILLISECONDS);
                    }
                }
            }));
        }, Math.max(5000 - trade.getTradeAge(), 100), TimeUnit.MILLISECONDS);
        // we wait until the trade has confirmed for at least 5 seconds to allow for DAO to process the block
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Getters
    ///////////////////////////////////////////////////////////////////////////////////////////

    ReadOnlyObjectProperty<BuyerState> getBuyerState() {
        return buyerState;
    }

    ReadOnlyObjectProperty<SellerState> getSellerState() {
        return sellerState;
    }

    public String getRemainingTradeDurationAsWords() {
        checkNotNull(dataModel.getTrade(), "model's trade must not be null");
        return tradeUtil.getRemainingTradeDurationAsWords(dataModel.getTrade());
    }

    public double getRemainingTradeDurationAsPercentage() {
        checkNotNull(dataModel.getTrade(), "model's trade must not be null");
        return tradeUtil.getRemainingTradeDurationAsPercentage(dataModel.getTrade());
    }

    public String getDateForOpenDispute() {
        checkNotNull(dataModel.getTrade(), "model's trade must not be null");
        return DisplayUtils.formatDateTime(tradeUtil.getDateForOpenDispute(dataModel.getTrade()));
    }

    public boolean showWarning() {
        checkNotNull(dataModel.getTrade(), "model's trade must not be null");
        Date halfTradePeriodDate = tradeUtil.getHalfTradePeriodDate(dataModel.getTrade());
        return halfTradePeriodDate != null && new Date().after(halfTradePeriodDate);
    }

    public boolean showDispute() {
        return getMaxTradePeriodDate() != null && new Date().after(getMaxTradePeriodDate());
    }

    public boolean isDepositTxProvenDead(Trade trade) {
        // A tx which was only dropped from the mempools looks the same to us but can still confirm
        // later, so the marker never outlives an actual confirmation.
        return trade != null && deadDepositUnknownSince.containsKey(trade.getId()) && !trade.isDepositConfirmed();
    }

    ObservableMap<String, Instant> getDeadDepositUnknownSince() {
        return deadDepositUnknownSince;
    }

    public enum DeadDepositRecheckResult {
        STILL_DEAD, TOO_RECENT, FOUND, UNREACHABLE
    }

    // The dead verdict can be arbitrarily old by the time the user acts on it, so the move to
    // failed trades re-checks the explorers and is only authorized by a fresh unanimous not-found
    // answer arriving at least DEAD_DEPOSIT_SAFETY_INTERVAL after the first one. The handler is
    // invoked on the UserThread, like all mempool lookup callbacks, and is not invoked at all
    // when there is no recorded verdict for the trade or a re-check for it is already running.
    public void recheckDeadDepositTx(Trade trade, Consumer<DeadDepositRecheckResult> resultHandler) {
        String tradeId = trade.getId();
        String depositTxId = trade.getDepositTxId();

        if (depositTxId == null || !deadDepositUnknownSince.containsKey(tradeId)
                || !deadDepositRechecksInFlight.add(tradeId)) {
            return;
        }
        try {
            mempoolService.checkTxIsConfirmed(depositTxId, validator -> {
                deadDepositRechecksInFlight.remove(tradeId);
                Instant unknownSince = deadDepositUnknownSince.get(tradeId);
                if (unknownSince == null) {
                    // A concurrent step 1 lookup revoked the verdict while this re-check was running.
                    resultHandler.accept(DeadDepositRecheckResult.FOUND);
                } else if (validator.getStatus() == FeeValidationStatus.NACK_TX_LOOKUP_UNREACHABLE) {
                    resultHandler.accept(DeadDepositRecheckResult.UNREACHABLE);
                } else if (validator.parseJsonValidateTx() >= 0) {
                    // A provider returned a status for the tx, so it is not gone from the network.
                    deadDepositUnknownSince.remove(tradeId);
                    resultHandler.accept(DeadDepositRecheckResult.FOUND);
                } else if (validator.getStatus() != FeeValidationStatus.NACK_BTC_TX_NOT_FOUND) {
                    // Whatever else came back is no positive evidence of death.
                    resultHandler.accept(DeadDepositRecheckResult.UNREACHABLE);
                } else if (Duration.between(unknownSince, Instant.now()).compareTo(DEAD_DEPOSIT_SAFETY_INTERVAL) < 0) {
                    resultHandler.accept(DeadDepositRecheckResult.TOO_RECENT);
                } else {
                    resultHandler.accept(DeadDepositRecheckResult.STILL_DEAD);
                }
            });
        } catch (RuntimeException exception) {
            // A lookup that could not be started must not keep the trade marked as being re-checked.
            deadDepositRechecksInFlight.remove(tradeId);
            log.error("Re-checking deposit tx {} of trade {} could not be started", depositTxId, tradeId, exception);
            resultHandler.accept(DeadDepositRecheckResult.UNREACHABLE);
        }
    }

    private static boolean lacksDepositBroadcastEvidence(Trade trade) {
        // The seller reaches step 1 once he has published the deposit tx or his wallet has seen it
        // in the network, so his step 1 implies a broadcast. The buyer applies it from a message
        // which the seller sends before publishing (fiat publication even waits for its delivery),
        // so positive evidence is needed: either the wallet saw the network relay the tx before the
        // message arrived (the confidence listener stops updating the state afterwards), or
        // broadcast peers were seen on the committed tx. That evidence is persisted with the wallet
        // but wiped by an SPV resync; without evidence no verdict is derived.
        // See docs/specifications/trade/deposit-transaction-liveness.md.
        if (!(trade instanceof BuyerTrade)) {
            return false;
        }
        if (trade.getTradeState() == Trade.State.BUYER_SAW_DEPOSIT_TX_IN_NETWORK) {
            return false;
        }
        Transaction depositTx = trade.getDepositTx();
        return depositTx == null || depositTx.getConfidence().numBroadcastPeers() == 0;
    }

    //

    String getMyRole(PendingTradesListItem item) {
        Trade trade = item.getTrade();
        Contract contract = trade.getContract();
        if (contract != null) {
            Offer offer = trade.getOffer();
            checkNotNull(offer);
            checkNotNull(offer.getCurrencyCode());
            return tradeUtil.getRole(contract.isBuyerMakerAndSellerTaker(),
                    dataModel.isMaker(offer),
                    offer.getCurrencyCode());
        } else {
            return "";
        }
    }

    // summary
    public String getTradeVolume() {
        return dataModel.getTrade() != null
                ? btcFormatter.formatCoinWithCode(dataModel.getTrade().getAmount())
                : "";
    }

    public String getFiatVolume() {
        Trade trade = dataModel.getTrade();
        if (trade == null) {
            return "";
        }
        Offer offer = trade.getOffer();
        if (trade.getVolume() != null && offer != null && offer.getPaymentMethod().isStableCoin()) {
            // The volume of a trade with a stablecoin payment method is in the currency the coin is pegged to and
            // is paid with the same number of units of the coin
            return VolumeUtil.formatVolume(trade.getVolume()) + " " +
                    StableCoinAccount.getStableCoin(offer.getPaymentMethod()).getCode();
        }
        return VolumeUtil.formatVolumeWithCode(trade.getVolume());
    }

    public String getTxFee() {
        if (trade != null && trade.getAmount() != null) {
            Coin txFee = dataModel.getTxFee();
            String percentage = GUIUtil.getPercentageOfTradeAmount(txFee,
                    trade.getAmount(),
                    Coin.ZERO);
            return btcFormatter.formatCoinWithCode(txFee) + percentage;
        } else {
            return "";
        }
    }

    public String getTradeFee() {
        if (trade != null && dataModel.getOffer() != null && trade.getAmount() != null) {
            checkNotNull(dataModel.getTrade());
            if (dataModel.isMaker() && dataModel.getOffer().isCurrencyForMakerFeeBtc() ||
                    !dataModel.isMaker() && dataModel.getTrade().isCurrencyForTakerFeeBtc()) {
                Coin tradeFeeInBTC = dataModel.getTradeFeeInBTC();

                Coin minTradeFee = dataModel.isMaker() ?
                        FeeService.getMinMakerFee(true) :
                        FeeService.getMinTakerFee(true);

                String percentage = GUIUtil.getPercentageOfTradeAmount(tradeFeeInBTC, trade.getAmount(),
                        minTradeFee);
                return btcFormatter.formatCoinWithCode(tradeFeeInBTC) + percentage;
            } else {
                return bsqFormatter.formatCoinWithCode(dataModel.getTradeFeeAsBsq());
            }
        } else {
            return "";
        }
    }

    public String getSecurityDeposit() {
        Offer offer = dataModel.getOffer();
        Trade trade = dataModel.getTrade();
        if (offer != null && trade != null && trade.getAmount() != null) {
            Coin securityDeposit = dataModel.isBuyer() ?
                    offer.getBuyerSecurityDeposit()
                    : offer.getSellerSecurityDeposit();

            Coin minSecurityDeposit = dataModel.isBuyer() ?
                    Restrictions.getMinBuyerSecurityDepositAsCoin() :
                    Restrictions.getMinSellerSecurityDepositAsCoin();

            String percentage = GUIUtil.getPercentageOfTradeAmount(securityDeposit,
                    trade.getAmount(),
                    minSecurityDeposit);
            return btcFormatter.formatCoinWithCode(securityDeposit) + percentage;
        } else {
            return "";
        }
    }

    public boolean isBlockChainMethod() {
        return offerUtil.isBlockChainPaymentMethod(dataModel.getOffer());
    }

    public int getNumPastTrades(Trade trade) {
        return closedTradableManager.getObservableList().stream()
                .filter(e -> {
                    if (e instanceof Trade) {
                        Trade t = (Trade) e;
                        return t.getTradingPeerNodeAddress() != null &&
                                trade.getTradingPeerNodeAddress() != null &&
                                t.getTradingPeerNodeAddress().getFullAddress().equals(trade.getTradingPeerNodeAddress().getFullAddress());
                    } else
                        return false;

                })
                .collect(Collectors.toSet())
                .size();
    }

    @Nullable
    private Date getMaxTradePeriodDate() {
        return dataModel.getTrade() != null
                ? dataModel.getTrade().getMaxTradePeriodDate()
                : null;
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // States
    ///////////////////////////////////////////////////////////////////////////////////////////

    private void onTradeStateChanged(Trade.State tradeState) {
        log.info("UI tradeState={}, id={}",
                tradeState,
                trade != null ? trade.getShortId() : "trade is null");

        switch (tradeState) {
            // #################### Phase PREPARATION
            case PREPARATION:
                sellerState.set(UNDEFINED);
                buyerState.set(BuyerState.UNDEFINED);
                break;

            // At first part maker/taker have different roles
            // taker perspective
            // #################### Phase TAKER_FEE_PAID
            case TAKER_PUBLISHED_TAKER_FEE_TX:

                // PUBLISH_DEPOSIT_TX_REQUEST
                // maker perspective
            case MAKER_SENT_PUBLISH_DEPOSIT_TX_REQUEST:
            case MAKER_SAW_ARRIVED_PUBLISH_DEPOSIT_TX_REQUEST:
            case MAKER_STORED_IN_MAILBOX_PUBLISH_DEPOSIT_TX_REQUEST:
            case MAKER_SEND_FAILED_PUBLISH_DEPOSIT_TX_REQUEST:

                // taker perspective
            case TAKER_RECEIVED_PUBLISH_DEPOSIT_TX_REQUEST:
                // We don't have a UI state for that, we still have not a ready initiated trade
                sellerState.set(UNDEFINED);
                buyerState.set(BuyerState.UNDEFINED);
                break;


            // #################### Phase DEPOSIT_PAID
            // DEPOSIT_TX_PUBLISHED_MSG
            // seller perspective
            case SELLER_PUBLISHED_DEPOSIT_TX:
                // buyer perspective
            case BUYER_RECEIVED_DEPOSIT_TX_PUBLISHED_MSG:

                // Alternatively the maker could have seen the deposit tx earlier before he received the DEPOSIT_TX_PUBLISHED_MSG
            case BUYER_SAW_DEPOSIT_TX_IN_NETWORK:
                buyerState.set(BuyerState.STEP1);
                sellerState.set(SellerState.STEP1);
                break;


            // buyer and seller step 2
            // #################### Phase DEPOSIT_CONFIRMED
            case DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN:
                sellerState.set(SellerState.STEP2);
                buyerState.set(BuyerState.STEP2);
                break;

            // buyer step 3
            case BUYER_CONFIRMED_IN_UI_FIAT_PAYMENT_INITIATED: // UI action
            case BUYER_SENT_FIAT_PAYMENT_INITIATED_MSG:  // FIAT_PAYMENT_INITIATED_MSG sent
                // We don't switch the UI before we got the feedback of the msg delivery
                buyerState.set(BuyerState.STEP2);
                break;
            case BUYER_SAW_ARRIVED_FIAT_PAYMENT_INITIATED_MSG:  // FIAT_PAYMENT_INITIATED_MSG arrived
            case BUYER_STORED_IN_MAILBOX_FIAT_PAYMENT_INITIATED_MSG:  // FIAT_PAYMENT_INITIATED_MSG in mailbox
                buyerState.set(BuyerState.STEP3);
                break;
            case BUYER_SEND_FAILED_FIAT_PAYMENT_INITIATED_MSG:  // FIAT_PAYMENT_INITIATED_MSG failed
                // if failed we need to repeat sending so back to step 2
                buyerState.set(BuyerState.STEP2);
                break;

            // seller step 3
            case SELLER_RECEIVED_FIAT_PAYMENT_INITIATED_MSG: // FIAT_PAYMENT_INITIATED_MSG received
                sellerState.set(SellerState.STEP3);
                break;

            // seller step 4
            case SELLER_CONFIRMED_IN_UI_FIAT_PAYMENT_RECEIPT:   // UI action
            case SELLER_PUBLISHED_PAYOUT_TX: // payout tx broad casted
            case SELLER_SENT_PAYOUT_TX_PUBLISHED_MSG: // PAYOUT_TX_PUBLISHED_MSG sent
                sellerState.set(SellerState.STEP3);
                break;
            case SELLER_SAW_ARRIVED_PAYOUT_TX_PUBLISHED_MSG: // PAYOUT_TX_PUBLISHED_MSG arrived
            case SELLER_STORED_IN_MAILBOX_PAYOUT_TX_PUBLISHED_MSG: // PAYOUT_TX_PUBLISHED_MSG mailbox
            case SELLER_SEND_FAILED_PAYOUT_TX_PUBLISHED_MSG: // PAYOUT_TX_PUBLISHED_MSG failed -  payout tx is published, peer will see it in network so we ignore failure and complete
                sellerState.set(SellerState.STEP4);
                break;

            // buyer step 4
            case BUYER_RECEIVED_PAYOUT_TX_PUBLISHED_MSG:
                // Alternatively the maker could have seen the payout tx earlier before he received the PAYOUT_TX_PUBLISHED_MSG:
            case BUYER_SAW_PAYOUT_TX_IN_NETWORK:
                buyerState.set(BuyerState.STEP4);
                break;

            case WITHDRAW_COMPLETED:
                sellerState.set(UNDEFINED);
                buyerState.set(BuyerState.UNDEFINED);
                break;

            default:
                sellerState.set(UNDEFINED);
                buyerState.set(BuyerState.UNDEFINED);
                log.warn("unhandled processState " + tradeState);
                DevEnv.logErrorAndThrowIfDevMode("unhandled processState " + tradeState);
                break;
        }
    }
}
