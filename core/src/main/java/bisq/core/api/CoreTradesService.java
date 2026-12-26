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

package bisq.core.api;

import bisq.core.api.exception.FailedPreconditionException;
import bisq.core.api.exception.NotAvailableException;
import bisq.core.api.exception.NotFoundException;
import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.Restrictions;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferUtil;
import bisq.core.offer.OpenOffer;
import bisq.core.offer.bisq_v1.TakeOfferModel;
import bisq.core.offer.bsq_swap.BsqSwapTakeOfferModel;
import bisq.core.payment.PaymentAccount;
import bisq.core.provider.mempool.FeeValidationStatus;
import bisq.core.provider.mempool.MempoolService;
import bisq.core.trade.ClosedTradableFormatter;
import bisq.core.trade.ClosedTradableManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.FailedTradesManager;
import bisq.core.trade.bisq_v1.TradeResultHandler;
import bisq.core.trade.bisq_v1.TradeUtil;
import bisq.core.trade.bsq_swap.BsqSwapTradeManager;
import bisq.core.trade.model.Tradable;
import bisq.core.trade.model.TradeModel;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;
import bisq.core.trade.protocol.bisq_v1.BuyerProtocol;
import bisq.core.trade.protocol.bisq_v1.SellerProtocol;
import bisq.core.user.User;
import bisq.core.util.validation.BtcAddressValidator;

import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.handlers.ExceptionHandler;

import bisq.proto.grpc.GetTradesRequest;

import org.bitcoinj.core.Coin;

import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

import static bisq.core.btc.model.AddressEntry.Context.TRADE_PAYOUT;
import static bisq.core.payment.PaymentAccountUtil.isPaymentAccountValidForOffer;
import static bisq.proto.grpc.GetTradesRequest.Category.CLOSED;
import static com.google.common.base.Preconditions.checkArgument;
import static java.lang.String.format;

@Singleton
@Slf4j
class CoreTradesService {
    // The text goes through the error handler of the take, which reads the name of an AvailabilityResult from any
    // text which contains one. It contains no text of a peer, such as the ID of the offer.
    static final String MAKER_FEE_TX_CHECK_FAILED = "maker fee transaction of the offer failed the check: ";
    // An API take pays from the wallet of the node
    private static final boolean USE_SAVINGS_WALLET = true;

    private final CoreContext coreContext;
    // Dependencies on core api services in this package must be kept to an absolute
    // minimum, but some trading functions require an unlocked wallet's key, so an
    // exception is made in this case.
    private final CoreWalletsService coreWalletsService;
    // A take applies the rules of the offer lookup again when it starts
    private final CoreOffersService coreOffersService;
    private final BtcWalletService btcWalletService;
    private final OfferUtil offerUtil;
    private final BsqSwapTradeManager bsqSwapTradeManager;
    private final ClosedTradableManager closedTradableManager;
    private final ClosedTradableFormatter closedTradableFormatter;
    private final FailedTradesManager failedTradesManager;
    private final MempoolService mempoolService;
    // Each take gets its own model. A Bisq v1 take continues after the check of the maker fee transaction, while
    // other requests are made.
    private final Provider<TakeOfferModel> takeOfferModelProvider;
    private final Provider<BsqSwapTakeOfferModel> bsqSwapTakeOfferModelProvider;
    private final TakeOfferPreconditions takeOfferPreconditions;
    private final TradeManager tradeManager;
    private final TradeUtil tradeUtil;
    private final User user;

    @Inject
    public CoreTradesService(CoreContext coreContext,
                             CoreWalletsService coreWalletsService,
                             CoreOffersService coreOffersService,
                             BtcWalletService btcWalletService,
                             OfferUtil offerUtil,
                             BsqSwapTradeManager bsqSwapTradeManager,
                             ClosedTradableManager closedTradableManager,
                             ClosedTradableFormatter closedTradableFormatter,
                             FailedTradesManager failedTradesManager,
                             MempoolService mempoolService,
                             Provider<TakeOfferModel> takeOfferModelProvider,
                             Provider<BsqSwapTakeOfferModel> bsqSwapTakeOfferModelProvider,
                             TakeOfferPreconditions takeOfferPreconditions,
                             TradeManager tradeManager,
                             TradeUtil tradeUtil,
                             User user) {
        this.coreContext = coreContext;
        this.coreWalletsService = coreWalletsService;
        this.coreOffersService = coreOffersService;
        this.btcWalletService = btcWalletService;
        this.offerUtil = offerUtil;
        this.bsqSwapTradeManager = bsqSwapTradeManager;
        this.closedTradableManager = closedTradableManager;
        this.closedTradableFormatter = closedTradableFormatter;
        this.failedTradesManager = failedTradesManager;
        this.mempoolService = mempoolService;
        this.takeOfferModelProvider = takeOfferModelProvider;
        this.bsqSwapTakeOfferModelProvider = bsqSwapTakeOfferModelProvider;
        this.takeOfferPreconditions = takeOfferPreconditions;
        this.tradeManager = tradeManager;
        this.tradeUtil = tradeUtil;
        this.user = user;
    }

    void takeBsqSwapOffer(Offer offer,
                          long intendedTradeAmount,
                          TradeResultHandler<BsqSwapTrade> tradeResultHandler,
                          ErrorMessageHandler errorMessageHandler) {
        // The caller has looked the offer up and chosen the protocol by the kind of the offer. A take starts only for
        // an offer which a lookup returns.
        checkArgument(offer.isBsqSwapOffer(), "offer with id '%s' is not a bsq swap offer", offer.getId());
        coreOffersService.verifyOfferCanStillBeTaken(offer);
        coreWalletsService.verifyWalletsAreAvailable();
        coreWalletsService.verifyEncryptedWalletIsUnlocked();
        takeOfferPreconditions.verify(offer);

        verifyIntendedTradeAmountIsInRange(intendedTradeAmount, offer);
        verifyIntendedTradeAmountIsAboveDust(intendedTradeAmount);
        BsqSwapTakeOfferModel bsqSwapTakeOfferModel = bsqSwapTakeOfferModelProvider.get();
        verifyIntendedTradeAmountIsWithinBsqSwapLimit(bsqSwapTakeOfferModel, intendedTradeAmount);

        bsqSwapTakeOfferModel.initWithData(offer);
        bsqSwapTakeOfferModel.applyAmount(Coin.valueOf(intendedTradeAmount));
        bsqSwapTakeOfferModel.verifySwapAmounts();

        // Block attempt to take swap offer if there are insufficient funds for the trade.
        var missingCoin = bsqSwapTakeOfferModel.getMissingFundsAsCoin();
        if (missingCoin.value > 0)
            throw new NotAvailableException(
                    format("wallet has insufficient funds to take offer with id '%s'", offer.getId()));
        bsqSwapTakeOfferModel.verifyPayoutIsAboveDust();

        log.info("Initiating take {} offer, {}",
                offer.isBuyOffer() ? "buy" : "sell",
                bsqSwapTakeOfferModel);
        // The model reports a take which it refuses as a warning. The request needs an answer in that case as well.
        bsqSwapTakeOfferModel.onTakeOffer(tradeResultHandler,
                errorMessageHandler,
                errorMessageHandler,
                coreContext.isApiUser());
    }

    // isClientWaiting answers false once the client has ended its request and does not wait for the result any more.
    // The exceptionHandler gets the exception of a refusal which is made after this method has returned.
    void takeOffer(Offer offer,
                   String paymentAccountId,
                   String takerFeeCurrencyCode,
                   long intendedTradeAmount,
                   BooleanSupplier isClientWaiting,
                   Consumer<Trade> resultHandler,
                   ErrorMessageHandler errorMessageHandler,
                   ExceptionHandler exceptionHandler) {
        // A request which the node refuses anyway asks no block explorer. The caller has looked the offer up and
        // chosen the protocol by the kind of the offer. A take starts only for an offer which a lookup returns.
        checkArgument(!offer.isBsqSwapOffer(), "offer with id '%s' is a bsq swap offer", offer.getId());
        coreOffersService.verifyOfferCanStillBeTaken(offer);
        PaymentAccount paymentAccount = verifyTakePreconditions(offer, paymentAccountId);
        boolean payFeeInBtc = offerUtil.maybeSetFeePaymentCurrencyPreference(takerFeeCurrencyCode);
        verifyTakeAmountAndFunds(offer, paymentAccount, intendedTradeAmount, payFeeInBtc);

        // The desktop does not let the user take an offer whose maker fee transaction fails the check
        mempoolService.validateOfferMakerTx(offer.getOfferPayload().orElseThrow(), txValidator -> {
            FeeValidationStatus status = txValidator.getStatus();
            if (!status.pass()) {
                // The name of the status. Its description is a text of the desktop in the language of the user.
                errorMessageHandler.handleErrorMessage(MAKER_FEE_TX_CHECK_FAILED + status.name());
                return;
            }

            // The check can take minutes. A client which has ended its request does not expect a trade any more
            // and can have taken another offer.
            if (!isClientWaiting.getAsBoolean()) {
                log.warn("Take of offer {} is not started. The client has ended the request during the check of " +
                        "the maker fee transaction.", offer.getId());
                return;
            }

            try {
                startTake(offer, paymentAccountId, payFeeInBtc, intendedTradeAmount, resultHandler,
                        errorMessageHandler);
            } catch (RuntimeException e) {
                // The request method has returned, so the daemon does not see the exception of a refusal
                exceptionHandler.handleException(e);
            }
        });
    }

    // While the maker fee transaction was checked the filter, the wallet, the node, the offer and the market price
    // can have changed. The take is verified again with the original offer and fee currency before it is handed to
    // the trade manager.
    private void startTake(Offer offer,
                           String paymentAccountId,
                           boolean payFeeInBtc,
                           long intendedTradeAmount,
                           Consumer<Trade> resultHandler,
                           ErrorMessageHandler errorMessageHandler) {
        coreOffersService.verifyOfferCanStillBeTaken(offer);
        PaymentAccount paymentAccount = verifyTakePreconditions(offer, paymentAccountId);
        TakeOfferModel takeOfferModel = verifyTakeAmountAndFunds(offer, paymentAccount, intendedTradeAmount,
                payFeeInBtc);

        log.info("Initiating take {} offer, {}",
                offer.isBuyOffer() ? "buy" : "sell",
                takeOfferModel);
        //noinspection ConstantConditions
        tradeManager.onTakeOffer(takeOfferModel.getAmount(),
                takeOfferModel.getTxFeeFromFeeService(),
                takeOfferModel.getTakerFee(),
                takeOfferModel.isCurrencyForTakerFeeBtc(),
                offer.getPrice().getValue(),
                takeOfferModel.getFundsNeededForTrade(),
                offer,
                paymentAccountId,
                USE_SAVINGS_WALLET,
                coreContext.isApiUser(),
                resultHandler::accept,
                errorMessageHandler);
    }

    private PaymentAccount verifyTakePreconditions(Offer offer, String paymentAccountId) {
        coreWalletsService.verifyWalletsAreAvailable();
        coreWalletsService.verifyEncryptedWalletIsUnlocked();
        takeOfferPreconditions.verify(offer);

        var paymentAccount = user.getPaymentAccount(paymentAccountId);
        if (paymentAccount == null)
            throw new IllegalArgumentException(format("payment account with id '%s' not found", paymentAccountId));

        // The desktop lets the taker choose only among the accounts which match the offer
        if (!isPaymentAccountValidForOffer(offer, paymentAccount))
            throw new IllegalArgumentException(format("payment account with id '%s' does not match offer with id '%s'",
                    paymentAccountId,
                    offer.getId()));

        return paymentAccount;
    }

    private TakeOfferModel verifyTakeAmountAndFunds(Offer offer,
                                                    PaymentAccount paymentAccount,
                                                    long intendedTradeAmount,
                                                    boolean payFeeInBtc) {
        verifyIntendedTradeAmountIsInRange(intendedTradeAmount, offer);

        // The desktop does not pay the taker fee in BTC either if the user has chosen BSQ
        if (!payFeeInBtc && !offerUtil.isBsqForTakerFeeAvailable(Coin.valueOf(intendedTradeAmount)))
            throw new NotAvailableException(
                    format("wallet has insufficient bsq to pay the taker fee for offer with id '%s'", offer.getId()));

        TakeOfferModel takeOfferModel = takeOfferModelProvider.get();
        takeOfferModel.initModel(offer, paymentAccount, intendedTradeAmount, USE_SAVINGS_WALLET, payFeeInBtc);

        if (!takeOfferModel.isBtcWalletFunded())
            throw new NotAvailableException(
                    format("wallet has insufficient btc to take offer with id '%s'", offer.getId()));
        return takeOfferModel;
    }

    void confirmPaymentStarted(String tradeId, @Nullable String txId, @Nullable String txKey) {
        var trade = getTrade(tradeId);
        if (isFollowingBuyerProtocol(trade)) {
            if (trade.hasFailed()) {
                throw new FailedPreconditionException("Cannot confirm payment started for a failed trade.");
            }

            if (!trade.isDepositConfirmed()) {
                throw new FailedPreconditionException(
                        format("cannot send a payment started message for trade '%s'%n"
                                        + "until trade deposit tx '%s' is confirmed",
                                trade.getId(),
                                trade.getDepositTxId()));
            }

            // The protocol accepts the confirmation only once and resends the message itself. Later calls would
            // otherwise look successful while nothing was sent, and they would replace the proof of an XMR payment.
            if (trade.isFiatSent()) {
                throw new FailedPreconditionException(
                        format("payment started was already confirmed for trade '%s'", trade.getId()));
            }

            // Without the seller's payment account payload the buyer has no details to pay
            // to, so a payment started message would tell the seller a payment happened that
            // cannot have happened. The desktop client disables its confirm button on the
            // same condition.
            if (trade.getContract() == null
                    || trade.getContract().getSellerPaymentAccountPayload() == null) {
                throw new FailedPreconditionException(
                        format("cannot send a payment started message for trade '%s'%n"
                                        + "until the seller's payment account details have been received",
                                trade.getId()));
            }

            if (trade.hasMismatchedSellerPaymentRail()) {
                throw new FailedPreconditionException("Seller payment account details do not match the payment rail of the offer.");
            }

            verifyIsNotOnHold(trade);

            // The protocol carries this as a FluentProtocol precondition, which returns
            // before the task runner holding our handlers is built, so the call would look
            // successful while nothing was sent.
            if (!trade.confirmPermitted()) {
                throw new FailedPreconditionException(
                        format("cannot send a payment started message for trade '%s'%n"
                                        + "while the trade is under arbitration",
                                trade.getId()));
            }

            // pass along counter currency tx proof info if provided
            if (txId != null && txKey != null && !txId.isEmpty() && !txKey.isEmpty()) {
                trade.setCounterCurrencyTxId(txId);
                trade.setCounterCurrencyExtraData(txKey);
            }
            var tradeProtocol = tradeManager.getTradeProtocol(trade);
            ((BuyerProtocol) tradeProtocol).onPaymentStarted(
                    () -> {
                    },
                    errorMessage -> {
                        throw new IllegalStateException(errorMessage);
                    }
            );
        } else {
            throw new FailedPreconditionException("you are the seller, and not sending payment");
        }
    }

    void confirmPaymentReceived(String tradeId) {
        var trade = getTrade(tradeId);
        if (isFollowingBuyerProtocol(trade)) {
            throw new FailedPreconditionException("you are the buyer, and not receiving payment");
        } else {
            if (!trade.isDepositConfirmed()) {
                throw new FailedPreconditionException(
                        format("cannot send a payment received message for trade '%s'%n"
                                        + "until trade deposit tx '%s' is confirmed",
                                trade.getId(),
                                trade.getDepositTxId()));
            }

            if (!trade.isFiatSent()) {
                throw new FailedPreconditionException(
                        format("cannot send a payment received confirmation message for trade '%s'%n"
                                        + "until after a trade payment started message has been sent",
                                trade.getId()));
            }

            verifyIsNotOnHold(trade);

            // Same reason as on the buyer side: the protocol precondition cannot report back.
            if (!trade.confirmPermitted()) {
                throw new FailedPreconditionException(
                        format("cannot send a payment received confirmation message for trade '%s'%n"
                                        + "while the trade is in a dispute",
                                trade.getId()));
            }
            var tradeProtocol = tradeManager.getTradeProtocol(trade);
            ((SellerProtocol) tradeProtocol).onPaymentReceived(
                    () -> {
                    },
                    errorMessage -> {
                        throw new IllegalStateException(errorMessage);
                    }
            );
        }
    }

    private static void verifyIsNotOnHold(Trade trade) {
        trade.getHold().ifPresent(hold -> {
            throw new FailedPreconditionException(hold.getDescription(trade));
        });
    }

    void closeTrade(String tradeId) {
        coreWalletsService.verifyWalletsAreAvailable();
        coreWalletsService.verifyEncryptedWalletIsUnlocked();

        verifyTradeIsNotClosed(tradeId);
        var trade = getOpenTrade(tradeId).orElseThrow(() ->
                new NotFoundException(format("trade with id '%s' not found", tradeId)));
        log.info("Closing trade {}", tradeId);
        tradeManager.onTradeCompleted(trade);
    }

    void withdrawFunds(String tradeId, String toAddress, String memo) {
        coreWalletsService.verifyWalletsAreAvailable();
        coreWalletsService.verifyEncryptedWalletIsUnlocked();

        verifyTradeIsNotClosed(tradeId);
        var trade = getOpenTrade(tradeId).orElseThrow(() ->
                new NotFoundException(format("trade with id '%s' not found", tradeId)));

        verifyIsValidBTCAddress(toAddress);

        var fromAddressEntry = btcWalletService.getOrCreateAddressEntry(trade.getId(), TRADE_PAYOUT);
        verifyFundsNotWithdrawn(fromAddressEntry);

        var amount = trade.getPayoutAmount();
        var fee = getEstimatedTxFee(fromAddressEntry.getAddressString(), toAddress, amount);
        var receiverAmount = amount.subtract(fee);

        log.info(format("Withdrawing funds received from trade %s:"
                        + "%n From %s%n To %s%n Amt %s%n Tx Fee %s%n Receiver Amt %s%n Memo %s%n",
                tradeId,
                fromAddressEntry.getAddressString(),
                toAddress,
                amount.toFriendlyString(),
                fee.toFriendlyString(),
                receiverAmount.toFriendlyString(),
                memo));
        tradeManager.onWithdrawRequest(
                toAddress,
                amount,
                fee,
                coreWalletsService.getKey(),
                trade,
                memo.isEmpty() ? null : memo,
                () -> {
                },
                (errorMessage, throwable) -> {
                    log.error(errorMessage, throwable);
                    throw new IllegalStateException(errorMessage, throwable);
                },
                (errorMessage, throwable) ->
                        log.warn("Withdraw tx broadcast failed after trade {} was completed: {}",
                                tradeId, errorMessage, throwable));
    }

    TradeModel getTradeModel(String tradeId) {
        coreWalletsService.verifyWalletsAreAvailable();
        coreWalletsService.verifyEncryptedWalletIsUnlocked();

        Optional<Trade> openTrade = getOpenTrade(tradeId);
        if (openTrade.isPresent())
            return openTrade.get();

        Optional<Trade> closedTrade = getClosedTrade(tradeId);
        if (closedTrade.isPresent())
            return closedTrade.get();

        return tradeManager.findBsqSwapTradeById(tradeId).orElseThrow(() ->
                new NotFoundException(format("trade with id '%s' not found", tradeId)));
    }

    String getTradeRole(TradeModel tradeModel) {
        coreWalletsService.verifyWalletsAreAvailable();
        coreWalletsService.verifyEncryptedWalletIsUnlocked();
        var isBsqSwapTrade = tradeModel instanceof BsqSwapTrade;
        try {
            return isBsqSwapTrade
                    ? tradeUtil.getRole((BsqSwapTrade) tradeModel)
                    : tradeUtil.getRole((Trade) tradeModel);
        } catch (Exception ex) {
            log.error("Role not found for trade with Id {}.", tradeModel.getId(), ex);
            return "Not Available";
        }
    }

    Trade getTrade(String tradeId) {
        coreWalletsService.verifyWalletsAreAvailable();
        coreWalletsService.verifyEncryptedWalletIsUnlocked();
        return getOpenTrade(tradeId).orElseGet(() ->
                getClosedTrade(tradeId).orElseThrow(() ->
                        new NotFoundException(format("trade with id '%s' not found", tradeId))
                ));
    }

    List<TradeModel> getOpenTrades() {
        coreWalletsService.verifyWalletsAreAvailable();
        coreWalletsService.verifyEncryptedWalletIsUnlocked();
        return new ArrayList<>(tradeManager.getTrades());
    }

    List<TradeModel> getTradeHistory(GetTradesRequest.Category category) {
        coreWalletsService.verifyWalletsAreAvailable();
        coreWalletsService.verifyEncryptedWalletIsUnlocked();
        if (category.equals(CLOSED)) {
            var closedTrades = closedTradableManager.getClosedTrades().stream()
                    .map(t -> (TradeModel) t)
                    .collect(Collectors.toList());
            closedTrades.addAll(bsqSwapTradeManager.getBsqSwapTrades());
            return closedTrades;
        } else {
            var failedV1Trades = failedTradesManager.getTrades();
            return new ArrayList<>(failedV1Trades);
        }
    }

    void failTrade(String tradeId) {
        // TODO Recommend API users call this method with extra care because
        //  the API lacks methods for diagnosing trade problems, and does not support
        //  interaction with mediators.  Users may accidentally fail valid trades,
        //  although they can easily be un-failed with the 'unfailtrade' method.
        coreWalletsService.verifyWalletsAreAvailable();
        coreWalletsService.verifyEncryptedWalletIsUnlocked();

        var trade = getTrade(tradeId);
        tradeManager.onMoveInvalidTradeToFailedTrades(trade);
        log.info("Trade {} changed to failed trade.", tradeId);
    }

    void unFailTrade(String tradeId) {
        coreWalletsService.verifyWalletsAreAvailable();
        coreWalletsService.verifyEncryptedWalletIsUnlocked();

        failedTradesManager.getTradeById(tradeId).ifPresentOrElse(failedTrade -> {
            verifyCanUnfailTrade(failedTrade);
            failedTradesManager.removeTrade(failedTrade);
            tradeManager.addTradeToPendingTrades(failedTrade);
            log.info("Failed trade {} changed to open trade.", tradeId);
        }, () -> {
            throw new NotFoundException(format("failed trade '%s' not found", tradeId));
        });
    }

    List<OpenOffer> getCanceledOpenOffers() {
        return closedTradableManager.getCanceledOpenOffers();
    }

    String getClosedTradeStateAsString(Tradable tradable) {
        return closedTradableFormatter.getStateAsString(tradable);
    }

    private Optional<Trade> getOpenTrade(String tradeId) {
        return tradeManager.getTradeById(tradeId);
    }

    private Optional<Trade> getClosedTrade(String tradeId) {
        Optional<Tradable> tradable = closedTradableManager.getTradableById(tradeId);
        return tradable.filter((t) -> t instanceof Trade).map(value -> (Trade) value);
    }

    private boolean isFollowingBuyerProtocol(Trade trade) {
        return tradeManager.getTradeProtocol(trade) instanceof BuyerProtocol;
    }

    private Coin getEstimatedTxFee(String fromAddress, String toAddress, Coin amount) {
        // TODO This and identical logic should be refactored into TradeUtil.
        try {
            return btcWalletService.getFeeEstimationTransaction(fromAddress,
                    toAddress,
                    amount,
                    TRADE_PAYOUT).getFee();
        } catch (Exception ex) {
            log.error("", ex);
            throw new IllegalStateException(format("could not estimate tx fee: %s", ex.getMessage()));
        }
    }

    // Throws a RuntimeException trade is already closed.
    private void verifyTradeIsNotClosed(String tradeId) {
        if (getClosedTrade(tradeId).isPresent())
            throw new IllegalArgumentException(format("trade '%s' is already closed", tradeId));
    }

    // Throws a RuntimeException if address is not valid.
    private void verifyIsValidBTCAddress(String address) {
        try {
            new BtcAddressValidator().validate(address);
        } catch (Throwable t) {
            log.error("", t);
            throw new IllegalArgumentException(format("'%s' is not a valid btc address", address));
        }
    }

    // Throws a RuntimeException if address has a zero balance.
    private void verifyFundsNotWithdrawn(AddressEntry fromAddressEntry) {
        Coin fromAddressBalance = btcWalletService.getBalanceForAddress(fromAddressEntry.getAddress());
        if (fromAddressBalance.isZero())
            throw new IllegalStateException(format("funds already withdrawn from address '%s'",
                    fromAddressEntry.getAddressString()));
    }

    // Throws a RuntimeException if failed trade cannot be changed to OPEN for any reason.
    private void verifyCanUnfailTrade(Trade failedTrade) {
        if (tradeUtil.getTradeAddresses(failedTrade) == null)
            throw new IllegalStateException(
                    format("cannot change failed trade to open because no trade addresses found for '%s'",
                            failedTrade.getId()));

        // The complete deposit tx of the seller can still be published, for example after a hold
        boolean isDepositTxComplete = failedTrade.getProcessModel().getFinalizedDepositTx() != null;
        if (!isDepositTxComplete && !failedTradesManager.hasDepositTx(failedTrade))
            throw new IllegalStateException(
                    format("cannot change failed trade to open, no deposit tx found for '%s'",
                            failedTrade.getId()));

        if (!failedTradesManager.hasDelayedPayoutTxBytes(failedTrade))
            throw new IllegalStateException(
                    format("cannot change failed trade to open, no delayed payout tx found for '%s'",
                            failedTrade.getId()));

        failedTradesManager.getBlockingTradeIds(failedTrade).ifPresent(tradeIds -> {
            throw new IllegalStateException(
                    format("cannot change failed trade '%s' to open at this time,"
                                    + "%ntry again after completing trade(s):%n\t%s",
                            failedTrade.getId(),
                            String.join(", ", tradeIds)));
        });
    }

    // Throws a RuntimeException if the takeoffer's amount parameter is out of range.
    void verifyIntendedTradeAmountIsInRange(long intendedTradeAmount, Offer offer) {
        if (offer.getMinAmount().value <= 0 || offer.getAmount().value <= 0
                || offer.getMinAmount().value > offer.getAmount().value)
            throw new IllegalArgumentException(
                    format("offer with id '%s' has an invalid amount range", offer.getId()));
        if (intendedTradeAmount <= 0)
            throw new IllegalArgumentException("intended trade amount must be positive");
        if (intendedTradeAmount < offer.getMinAmount().value || intendedTradeAmount > offer.getAmount().value)
            throw new IllegalArgumentException(
                    format("intended trade amount %s is outside offer's min - max amount range of %s - %s",
                            Coin.valueOf(intendedTradeAmount).toPlainString().toLowerCase(Locale.ROOT),
                            offer.getMinAmount().toPlainString().toLowerCase(Locale.ROOT),
                            offer.getAmount().toPlainString().toLowerCase(Locale.ROOT)));
    }

    private void verifyIntendedTradeAmountIsAboveDust(long intendedTradeAmount) {
        if (!Restrictions.isAboveDust(Coin.valueOf(intendedTradeAmount)))
            throw new IllegalArgumentException(
                    format("intended trade amount %s is below the minimum non-dust amount of %s",
                            Coin.valueOf(intendedTradeAmount).toPlainString(),
                            Restrictions.getMinNonDustOutput().toPlainString()));
    }

    // The model of the swap reduces an amount above the limit, as the amount input of the desktop needs it. The
    // API takes the amount which the taker asked for, or refuses. The offer lookup of the API hides an offer
    // above this limit, so the check guards a caller which gets the offer in another way.
    private void verifyIntendedTradeAmountIsWithinBsqSwapLimit(BsqSwapTakeOfferModel bsqSwapTakeOfferModel,
                                                               long intendedTradeAmount) {
        long maxTradeLimit = bsqSwapTakeOfferModel.getMaxTradeLimit();
        if (intendedTradeAmount > maxTradeLimit)
            throw new IllegalArgumentException(
                    format("intended trade amount %s is above the bsq swap trade limit of %s",
                            Coin.valueOf(intendedTradeAmount).toPlainString(),
                            Coin.valueOf(maxTradeLimit).toPlainString()));
    }
}
