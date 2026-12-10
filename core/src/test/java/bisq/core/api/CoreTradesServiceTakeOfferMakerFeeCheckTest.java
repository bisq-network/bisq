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

import bisq.core.account.witness.AccountAgeWitnessService;
import bisq.core.api.exception.FailedPreconditionException;
import bisq.core.api.exception.NotAvailableException;
import bisq.core.api.exception.NotFoundException;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.monetary.Price;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferDirection;
import bisq.core.offer.OfferUtil;
import bisq.core.offer.bisq_v1.OfferPayload;
import bisq.core.offer.bisq_v1.TakeOfferModel;
import bisq.core.offer.bsq_swap.BsqSwapTakeOfferModel;
import bisq.core.payment.FasterPaymentsAccount;
import bisq.core.payment.MoneyBeamAccount;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.provider.fee.FeeService;
import bisq.core.provider.mempool.FeeValidationStatus;
import bisq.core.provider.mempool.MempoolService;
import bisq.core.provider.mempool.TxValidator;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.trade.ClosedTradableFormatter;
import bisq.core.trade.ClosedTradableManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.FailedTradesManager;
import bisq.core.trade.bisq_v1.TradeUtil;
import bisq.core.trade.bsq_swap.BsqSwapTradeManager;
import bisq.core.user.Preferences;
import bisq.core.user.User;

import protobuf.AvailabilityResult;

import org.bitcoinj.core.Coin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import static java.util.Arrays.stream;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// An API take of a Bisq v1 offer starts only after the maker fee transaction of the offer has passed the check. See
// docs/specifications/offer/take-offer-preconditions.md.
class CoreTradesServiceTakeOfferMakerFeeCheckTest {
    private static final String ACCOUNT_ID = "accountId";
    private static final long AMOUNT = 1_000_000;
    private static final long PRICE = 500_000_000;

    private CoreTradesService coreTradesService;
    private CoreWalletsService coreWalletsService;
    private CoreOffersService coreOffersService;
    private BtcWalletService btcWalletService;
    private OfferUtil offerUtil;
    private MempoolService mempoolService;
    private TakeOfferModel takeOfferModel;
    private BsqSwapTakeOfferModel bsqSwapTakeOfferModel;
    private TakeOfferPreconditions takeOfferPreconditions;
    private TradeManager tradeManager;
    private User user;
    private OfferPayload offerPayload;
    private Offer offer;
    private final List<String> errorMessages = new ArrayList<>();
    // What the service reports after its request method has returned
    private final List<Throwable> exceptions = new ArrayList<>();
    private boolean isClientWaiting = true;

    @BeforeEach
    void setUp() {
        coreWalletsService = mock(CoreWalletsService.class);
        coreOffersService = mock(CoreOffersService.class);
        btcWalletService = mock(BtcWalletService.class);
        offerUtil = mock(OfferUtil.class);
        when(offerUtil.maybeSetFeePaymentCurrencyPreference("BTC")).thenReturn(true);
        mempoolService = mock(MempoolService.class);
        takeOfferModel = mock(TakeOfferModel.class);
        when(takeOfferModel.isBtcWalletFunded()).thenReturn(true);
        bsqSwapTakeOfferModel = mock(BsqSwapTakeOfferModel.class);
        takeOfferPreconditions = mock(TakeOfferPreconditions.class);
        tradeManager = mock(TradeManager.class);
        user = mock(User.class);
        when(user.getPaymentAccount(ACCOUNT_ID)).thenReturn(new MoneyBeamAccount());
        offerPayload = mock(OfferPayload.class);
        offer = offer("offerId", offerPayload);
        coreTradesService = newCoreTradesService(offerUtil, takeOfferModel);
    }

    private CoreTradesService newCoreTradesService(OfferUtil offerUtil, TakeOfferModel takeOfferModel) {
        return new CoreTradesService(new CoreContext(),
                coreWalletsService,
                coreOffersService,
                btcWalletService,
                offerUtil,
                mock(BsqSwapTradeManager.class),
                mock(ClosedTradableManager.class),
                mock(ClosedTradableFormatter.class),
                mock(FailedTradesManager.class),
                mempoolService,
                () -> takeOfferModel,
                () -> bsqSwapTakeOfferModel,
                takeOfferPreconditions,
                tradeManager,
                mock(TradeUtil.class),
                user);
    }

    private static Offer offer(String id, OfferPayload offerPayload) {
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn(id);
        when(offer.getPaymentMethod()).thenReturn(PaymentMethod.getPaymentMethod(PaymentMethod.MONEY_BEAM_ID));
        when(offer.getCurrencyCode()).thenReturn("EUR");
        when(offer.getMinAmount()).thenReturn(Coin.valueOf(AMOUNT / 2));
        when(offer.getAmount()).thenReturn(Coin.valueOf(AMOUNT));
        when(offer.getPrice()).thenReturn(Price.valueOf("EUR", PRICE));
        when(offer.getDirection()).thenReturn(OfferDirection.SELL);
        when(offer.getBuyerSecurityDeposit()).thenReturn(Coin.valueOf(60_000));
        when(offer.isFiatOffer()).thenReturn(true);
        when(offer.getOfferPayload()).thenReturn(Optional.of(offerPayload));
        return offer;
    }

    @Test
    void theTakeDoesNotStartBeforeTheCheckHasAnswered() {
        takeOffer();

        verify(mempoolService).validateOfferMakerTx(same(offerPayload), any());
        verifyNoInteractions(tradeManager);
        assertTrue(errorMessages.isEmpty());
        assertTrue(exceptions.isEmpty());
    }

    @ParameterizedTest
    @EnumSource(value = FeeValidationStatus.class, names = {"ACK_FEE_OK", "ACK_BSQ_TX_IS_NEW", "ACK_CHECK_BYPASSED"})
    void theTakeStartsWhenTheCheckHasPassed(FeeValidationStatus status) {
        Consumer<TxValidator> check = takeOffer();

        check.accept(MakerFeeTxCheck.result(status));

        verify(tradeManager).onTakeOffer(any(), any(), any(), anyBoolean(), anyLong(), any(), same(offer),
                eq(ACCOUNT_ID), eq(true), anyBoolean(), any(), any());
        assertTrue(errorMessages.isEmpty());
        assertTrue(exceptions.isEmpty());
    }

    // Also a check which no block explorer has answered is not passed, and a status without a result
    @ParameterizedTest
    @EnumSource(value = FeeValidationStatus.class, mode = EnumSource.Mode.EXCLUDE,
            names = {"ACK_FEE_OK", "ACK_BSQ_TX_IS_NEW", "ACK_CHECK_BYPASSED"})
    void theTakeIsRefusedAndStartsNothingWhenTheCheckHasNotPassed(FeeValidationStatus status) {
        Consumer<TxValidator> check = takeOffer();

        check.accept(MakerFeeTxCheck.result(status));

        assertEquals(List.of("maker fee transaction of the offer failed the check: " + status.name()), errorMessages);
        assertTrue(exceptions.isEmpty());
        verifyNoInteractions(tradeManager);
        assertTheRequestWasVerifiedOnce();
    }

    // The check can take minutes. A client which has ended its request in that time does not expect a trade any more.
    // The client is asked when the check has answered, not when the request arrives. Such a request does not set the
    // fee preference of the user or the model again, which a later request can have set by then.
    @Test
    void theTakeDoesNotStartIfTheClientHasEndedTheRequestDuringTheCheck() {
        Consumer<TxValidator> check = takeOffer();
        isClientWaiting = false;

        check.accept(MakerFeeTxCheck.result(FeeValidationStatus.ACK_FEE_OK));

        verifyNoInteractions(tradeManager);
        assertTrue(errorMessages.isEmpty());
        assertTrue(exceptions.isEmpty());
        assertTheRequestWasVerifiedOnce();
    }

    // The daemon answers a request whose call of the core api throws. Nothing has started then.
    @Test
    void aCheckWhichCannotBeStartedFailsTheRequestAndStartsNothing() {
        IllegalStateException failure = new IllegalStateException("test");
        doThrow(failure).when(mempoolService).validateOfferMakerTx(any(OfferPayload.class), any());

        IllegalStateException exception = assertThrows(IllegalStateException.class, this::requestTake);

        assertSame(failure, exception);
        verifyNoInteractions(tradeManager);
        assertTrue(errorMessages.isEmpty());
        assertTrue(exceptions.isEmpty());
    }

    // A BSQ swap offer has no maker fee transaction
    @Test
    void aBsqSwapTakeMakesNoCheck() {
        when(offer.isBsqSwapOffer()).thenReturn(true);
        when(bsqSwapTakeOfferModel.getMaxTradeLimit()).thenReturn(AMOUNT);
        when(bsqSwapTakeOfferModel.getMissingFundsAsCoin()).thenReturn(Coin.ZERO);

        coreTradesService.takeBsqSwapOffer(offer, AMOUNT, trade -> {
        }, errorMessages::add);

        verify(bsqSwapTakeOfferModel).onTakeOffer(any(), any(), any(), anyBoolean());
        verifyNoInteractions(mempoolService);
    }

    // The check can take minutes. The take uses the values which the model has calculated in the step which starts
    // the take, and the price which the offer has then. The request to the maker which follows in that step carries
    // the price of the offer of that moment as well, so the maker answers for the price of the trade.
    @Test
    void theTakeUsesTheValuesOfTheMomentWhenTheCheckHasAnswered() {
        when(takeOfferModel.getAmount()).thenReturn(Coin.valueOf(7));
        when(takeOfferModel.getTxFeeFromFeeService()).thenReturn(Coin.valueOf(7));
        when(takeOfferModel.getTakerFee()).thenReturn(Coin.valueOf(7));
        when(takeOfferModel.getFundsNeededForTrade()).thenReturn(Coin.valueOf(7));
        when(offer.getPrice()).thenReturn(Price.valueOf("EUR", 7));
        Consumer<TxValidator> check = takeOffer();
        Coin amount = Coin.valueOf(AMOUNT);
        Coin txFee = Coin.valueOf(2_000);
        Coin takerFee = Coin.valueOf(3_000);
        Coin fundsNeededForTrade = Coin.valueOf(4_000);
        when(takeOfferModel.getAmount()).thenReturn(amount);
        when(takeOfferModel.getTxFeeFromFeeService()).thenReturn(txFee);
        when(takeOfferModel.getTakerFee()).thenReturn(takerFee);
        when(takeOfferModel.isCurrencyForTakerFeeBtc()).thenReturn(true);
        when(takeOfferModel.getFundsNeededForTrade()).thenReturn(fundsNeededForTrade);
        when(offer.getPrice()).thenReturn(Price.valueOf("EUR", PRICE));

        check.accept(MakerFeeTxCheck.result(FeeValidationStatus.ACK_FEE_OK));

        verify(tradeManager).onTakeOffer(same(amount), same(txFee), same(takerFee), eq(true), eq(PRICE),
                same(fundsNeededForTrade), same(offer), eq(ACCOUNT_ID), eq(true), eq(false), any(), any());
    }

    @ParameterizedTest
    @CsvSource({"'', false", "BSQ, false", "'', true", "BTC, true"})
    void aPendingTakeKeepsItsFeeCurrencyAndPreservesTheNewerPreference(String firstCurrency, boolean firstFeeInBtc) {
        AtomicBoolean payFeeInBtc = new AtomicBoolean(firstFeeInBtc);
        Preferences preferences = mock(Preferences.class);
        when(preferences.isPayFeeInBtc()).thenAnswer(call -> payFeeInBtc.get());
        when(preferences.getPayFeeInBtc()).thenAnswer(call -> payFeeInBtc.get());
        doAnswer(call -> {
            payFeeInBtc.set(call.getArgument(0));
            return null;
        }).when(preferences).setPayFeeInBtc(anyBoolean());
        coreTradesService = tradesServiceWithFundedWallets(preferences, mock(BsqWalletService.class));
        requestTake(firstCurrency);
        Offer otherOffer = offer("other", mock(OfferPayload.class));
        String newerCurrency = firstFeeInBtc ? "BSQ" : "BTC";
        coreTradesService.takeOffer(otherOffer, ACCOUNT_ID, newerCurrency, AMOUNT / 2, () -> true, trade -> {},
                errorMessages::add, exceptions::add);
        assertEquals(!firstFeeInBtc, preferences.isPayFeeInBtc());

        makerFeeCheck().accept(MakerFeeTxCheck.result(FeeValidationStatus.ACK_FEE_OK));

        assertTrue(exceptions.isEmpty(), exceptions.toString());
        Coin expectedFee = Coin.valueOf(firstFeeInBtc ? 2000 : 1000);
        verify(tradeManager).onTakeOffer(eq(Coin.valueOf(AMOUNT)), any(), eq(expectedFee), eq(firstFeeInBtc),
                anyLong(), any(), same(offer), eq(ACCOUNT_ID), eq(true), anyBoolean(), any(), any());
        assertEquals(!firstFeeInBtc, preferences.isPayFeeInBtc());
    }

    @Test
    void aPendingBsqTakeStillNeedsBsqWhenTheDefaultChangesToBtc() {
        Preferences preferences = mock(Preferences.class);
        BsqWalletService bsqWalletService = mock(BsqWalletService.class);
        coreTradesService = tradesServiceWithFundedWallets(preferences, bsqWalletService);
        requestTake("");

        when(preferences.isPayFeeInBtc()).thenReturn(true);
        when(preferences.getPayFeeInBtc()).thenReturn(true);
        when(bsqWalletService.getAvailableBalance()).thenReturn(Coin.ZERO);
        makerFeeCheck().accept(MakerFeeTxCheck.result(FeeValidationStatus.ACK_FEE_OK));

        assertEquals(1, exceptions.size());
        NotAvailableException refusal = assertThrows(NotAvailableException.class, () -> requestTake("BSQ"));
        assertEquals(refusal.getClass(), exceptions.get(0).getClass());
        assertEquals(refusal.getMessage(), exceptions.get(0).getMessage());
        verifyNoInteractions(tradeManager);
    }

    private CoreTradesService tradesServiceWithFundedWallets(Preferences preferences,
                                                             BsqWalletService bsqWalletService) {
        when(bsqWalletService.getAvailableBalance()).thenReturn(Coin.COIN);
        when(btcWalletService.getSavingWalletBalance(any())).thenReturn(Coin.COIN);
        OfferUtil fundedOfferUtil = spy(new OfferUtil(null, bsqWalletService, null, preferences, null, null, null, null));
        doReturn(Coin.valueOf(1000)).when(fundedOfferUtil).getTakerFee(eq(false), any());
        doReturn(Coin.valueOf(2000)).when(fundedOfferUtil).getTakerFee(eq(true), any());
        AccountAgeWitnessService witnessService = mock(AccountAgeWitnessService.class);
        when(witnessService.getMyTradeLimit(any(), any(), any())).thenReturn(AMOUNT);
        FeeService feeService = mock(FeeService.class);
        when(feeService.getTxFeePerVbyte()).thenReturn(Coin.valueOf(10));
        TakeOfferModel fundedModel = new TakeOfferModel(witnessService, btcWalletService, bsqWalletService,
                feeService, fundedOfferUtil, mock(PriceFeedService.class));
        return newCoreTradesService(fundedOfferUtil, fundedModel);
    }

    // What the node has verified when the request arrived can have changed while the check was on its way. The take
    // is verified again when the check has answered. A take which fails then gets the refusal which a new request
    // gets on its arrival, and nothing starts.
    @ParameterizedTest
    @EnumSource(ChangeDuringTheCheck.class)
    void aTakeWhichCannotStartAnyMoreWhenTheCheckHasAnsweredIsRefused(ChangeDuringTheCheck change) {
        Consumer<TxValidator> check = takeOffer();
        change.apply(this);

        check.accept(MakerFeeTxCheck.result(FeeValidationStatus.ACK_FEE_OK));

        verifyNoInteractions(tradeManager);
        assertTrue(errorMessages.isEmpty());
        assertEquals(1, exceptions.size());
        Throwable refusal = exceptions.get(0);
        RuntimeException refusalOfANewRequest = assertThrows(RuntimeException.class, this::requestTake);
        assertEquals(refusalOfANewRequest.getClass(), refusal.getClass());
        assertEquals(refusalOfANewRequest.getMessage(), refusal.getMessage());
        assertEquals(1, exceptions.size());
    }

    // The lookup of the request has applied the rules for an offer which the API presents and which the user can
    // take. A new filter can have banned the offer, its maker or its currency during the check. The rules are
    // applied again to the offer of the request, before anything else is verified.
    @Test
    void anOfferWhichFailsTheRulesOfTheLookupWhenTheCheckHasAnsweredIsNotTaken() {
        Consumer<TxValidator> check = takeOffer();
        NotFoundException refusal = new NotFoundException("offer with id 'offerId' not found");
        doThrow(refusal).when(coreOffersService).verifyOfferCanStillBeTaken(offer);

        check.accept(MakerFeeTxCheck.result(FeeValidationStatus.ACK_FEE_OK));

        assertEquals(1, exceptions.size());
        assertSame(refusal, exceptions.get(0));
        assertTrue(errorMessages.isEmpty());
        verifyNoInteractions(tradeManager);
        assertTheRequestWasVerifiedOnce();
    }

    private enum ChangeDuringTheCheck {
        WALLET_IS_NOT_AVAILABLE {
            @Override
            void apply(CoreTradesServiceTakeOfferMakerFeeCheckTest test) {
                doThrow(new NotAvailableException("wallet is not yet available"))
                        .when(test.coreWalletsService).verifyWalletsAreAvailable();
            }
        },
        WALLET_IS_LOCKED {
            @Override
            void apply(CoreTradesServiceTakeOfferMakerFeeCheckTest test) {
                doThrow(new FailedPreconditionException("wallet is locked"))
                        .when(test.coreWalletsService).verifyEncryptedWalletIsUnlocked();
            }
        },
        // The readiness of the node, the unconfirmed transactions, an offer which was used in a trade, the market
        // price
        PRECONDITION_FAILS {
            @Override
            void apply(CoreTradesServiceTakeOfferMakerFeeCheckTest test) {
                doThrow(new FailedPreconditionException("offer with id 'offerId' was already used in a trade"))
                        .when(test.takeOfferPreconditions).verify(test.offer);
            }
        },
        PAYMENT_ACCOUNT_IS_REMOVED {
            @Override
            void apply(CoreTradesServiceTakeOfferMakerFeeCheckTest test) {
                when(test.user.getPaymentAccount(ACCOUNT_ID)).thenReturn(null);
            }
        },
        PAYMENT_ACCOUNT_DOES_NOT_MATCH {
            @Override
            void apply(CoreTradesServiceTakeOfferMakerFeeCheckTest test) {
                when(test.user.getPaymentAccount(ACCOUNT_ID)).thenReturn(new FasterPaymentsAccount());
            }
        },
        // For example the trade limit of the payment account
        MODEL_REFUSES_THE_AMOUNT {
            @Override
            void apply(CoreTradesServiceTakeOfferMakerFeeCheckTest test) {
                doThrow(new IllegalArgumentException("reason"))
                        .when(test.takeOfferModel).initModel(any(), any(), anyLong(), anyBoolean(), anyBoolean());
            }
        },
        BTC_FUNDS_ARE_MISSING {
            @Override
            void apply(CoreTradesServiceTakeOfferMakerFeeCheckTest test) {
                when(test.takeOfferModel.isBtcWalletFunded()).thenReturn(false);
            }
        };

        abstract void apply(CoreTradesServiceTakeOfferMakerFeeCheckTest test);
    }

    // The request method has returned when the check answers, so the daemon does not see what the trade manager
    // throws. The exception is reported as it is, and the daemon answers it as an exception of the request method.
    @Test
    void anExceptionOfTheStartOfTheTakeIsReportedAfterTheCheck() {
        IllegalArgumentException failure = new IllegalArgumentException("test");
        doThrow(failure).when(tradeManager).onTakeOffer(any(), any(), any(), anyBoolean(),
                anyLong(), any(), any(), any(), anyBoolean(), anyBoolean(), any(), any());
        Consumer<TxValidator> check = takeOffer();

        check.accept(MakerFeeTxCheck.result(FeeValidationStatus.ACK_FEE_OK));

        assertEquals(1, exceptions.size());
        assertSame(failure, exceptions.get(0));
        assertTrue(errorMessages.isEmpty());
    }

    // The error handler of the daemon reads an AvailabilityResult from any enum name in the text of a take offer
    // error and then answers with that result instead of the error
    @ParameterizedTest
    @EnumSource(FeeValidationStatus.class)
    void noAnswerOfTheCheckNamesAnAvailabilityResult(FeeValidationStatus status) {
        assertNamesNoAvailabilityResult(CoreTradesService.MAKER_FEE_TX_CHECK_FAILED + status.name());
    }

    private static void assertNamesNoAvailabilityResult(String errorMessage) {
        String upperCaseErrorMessage = errorMessage.toUpperCase(Locale.ROOT);
        assertTrue(stream(AvailabilityResult.values()).noneMatch(e -> upperCaseErrorMessage.contains(e.name())),
                errorMessage);
    }

    // The fee preference of the user and the model were set on the arrival of the request only
    private void assertTheRequestWasVerifiedOnce() {
        verify(offerUtil).maybeSetFeePaymentCurrencyPreference("BTC");
        verify(takeOfferModel).initModel(any(), any(), anyLong(), anyBoolean(), anyBoolean());
    }

    // Returns the handler which the service has passed to the check
    private Consumer<TxValidator> takeOffer() {
        requestTake();
        return makerFeeCheck();
    }

    private Consumer<TxValidator> makerFeeCheck() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Consumer<TxValidator>> check = ArgumentCaptor.forClass(Consumer.class);
        verify(mempoolService).validateOfferMakerTx(same(offerPayload), check.capture());
        return check.getValue();
    }

    private void requestTake() {
        requestTake("BTC");
    }

    private void requestTake(String feeCurrency) {
        coreTradesService.takeOffer(offer, ACCOUNT_ID, feeCurrency, AMOUNT, () -> isClientWaiting, trade -> {
        }, errorMessages::add, exceptions::add);
    }
}
