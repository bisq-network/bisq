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

import bisq.core.api.exception.NotAvailableException;
import bisq.core.api.exception.NotFoundException;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferUtil;
import bisq.core.offer.bisq_v1.TakeOfferModel;
import bisq.core.offer.bsq_swap.BsqSwapTakeOfferModel;
import bisq.core.payment.MoneyBeamAccount;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.provider.mempool.MempoolService;
import bisq.core.trade.ClosedTradableFormatter;
import bisq.core.trade.ClosedTradableManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.FailedTradesManager;
import bisq.core.trade.bisq_v1.TradeUtil;
import bisq.core.trade.bsq_swap.BsqSwapTradeManager;
import bisq.core.user.User;

import bisq.common.handlers.ErrorMessageHandler;

import org.bitcoinj.core.Coin;

import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// A take which the node refuses is answered with the reason, and it starts nothing. See
// docs/specifications/offer/take-offer-preconditions.md.
class CoreTradesServiceTakeOfferRefusalTest {
    private static final long AMOUNT = 1_000_000;

    private CoreTradesService coreTradesService;
    private CoreWalletsService coreWalletsService;
    private CoreOffersService coreOffersService;
    private BtcWalletService btcWalletService;
    private MempoolService mempoolService;
    private OfferUtil offerUtil;
    private TakeOfferModel takeOfferModel;
    private BsqSwapTakeOfferModel bsqSwapTakeOfferModel;
    private TakeOfferPreconditions takeOfferPreconditions;
    private TradeManager tradeManager;
    private User user;
    private Offer offer;

    @BeforeEach
    void setUp() {
        btcWalletService = mock(BtcWalletService.class);
        mempoolService = mock(MempoolService.class);
        offerUtil = mock(OfferUtil.class);
        when(offerUtil.maybeSetFeePaymentCurrencyPreference("BTC")).thenReturn(true);
        takeOfferModel = mock(TakeOfferModel.class);
        bsqSwapTakeOfferModel = mock(BsqSwapTakeOfferModel.class);
        takeOfferPreconditions = mock(TakeOfferPreconditions.class);
        tradeManager = mock(TradeManager.class);
        user = mock(User.class);
        offer = mock(Offer.class);
        when(offer.getId()).thenReturn("offerId");
        when(offer.getMinAmount()).thenReturn(Coin.valueOf(AMOUNT));
        when(offer.getAmount()).thenReturn(Coin.valueOf(AMOUNT));
        coreWalletsService = mock(CoreWalletsService.class);
        coreOffersService = mock(CoreOffersService.class);
        coreTradesService = new CoreTradesService(new CoreContext(),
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

    @Test
    void aTakeWhichFailsAPreconditionStartsNothing() {
        NotAvailableException refusal = new NotAvailableException("reason");
        doThrow(refusal).when(takeOfferPreconditions).verify(offer);

        NotAvailableException exception = assertThrows(NotAvailableException.class,
                () -> coreTradesService.takeOffer(offer, "accountId", "BSQ", AMOUNT, () -> true, trade -> {
                }, errorMessage -> {
                }, MakerFeeTxCheck::failOnException));

        assertSame(refusal, exception);
        // Not even the fee currency of the request is applied, and no block explorer is asked for a take which is
        // refused anyway
        verifyNoInteractions(user, offerUtil, takeOfferModel, mempoolService, tradeManager);
    }

    @Test
    void aBsqSwapTakeWhichFailsAPreconditionStartsNothing() {
        when(offer.isBsqSwapOffer()).thenReturn(true);
        NotAvailableException refusal = new NotAvailableException("reason");
        doThrow(refusal).when(takeOfferPreconditions).verify(offer);

        NotAvailableException exception = assertThrows(NotAvailableException.class,
                () -> coreTradesService.takeBsqSwapOffer(offer, AMOUNT, trade -> {
                }, errorMessage -> {
                }));

        assertSame(refusal, exception);
        verifyNoInteractions(bsqSwapTakeOfferModel, mempoolService, tradeManager);
    }

    // The core take gets the offer from its caller, and it takes only an offer which a lookup returns, see
    // docs/specifications/offer/offer-book-offer-id.md
    @Test
    void aTakeOfAnOfferWhichALookupDoesNotReturnStartsNothing() {
        NotFoundException refusal = new NotFoundException("offer with id 'offerId' not found");
        doThrow(refusal).when(coreOffersService).verifyOfferCanStillBeTaken(offer);

        NotFoundException exception = assertThrows(NotFoundException.class,
                () -> coreTradesService.takeOffer(offer, "accountId", "BTC", AMOUNT, () -> true, trade -> {
                }, errorMessage -> {
                }, MakerFeeTxCheck::failOnException));

        assertSame(refusal, exception);
        verifyNoInteractions(coreWalletsService, takeOfferPreconditions, user, offerUtil, takeOfferModel, mempoolService,
                tradeManager);
    }

    @Test
    void aBsqSwapTakeOfAnOfferWhichALookupDoesNotReturnStartsNothing() {
        when(offer.isBsqSwapOffer()).thenReturn(true);
        NotFoundException refusal = new NotFoundException("offer with id 'offerId' not found");
        doThrow(refusal).when(coreOffersService).verifyOfferCanStillBeTaken(offer);

        NotFoundException exception = assertThrows(NotFoundException.class,
                () -> coreTradesService.takeBsqSwapOffer(offer, AMOUNT, trade -> {
                }, errorMessage -> {
                }));

        assertSame(refusal, exception);
        verifyNoInteractions(coreWalletsService, takeOfferPreconditions, bsqSwapTakeOfferModel, mempoolService,
                tradeManager);
    }

    // The caller chooses the protocol of the take by the kind of the offer
    @Test
    void aTakeOfABsqSwapOfferStartsNothing() {
        when(offer.isBsqSwapOffer()).thenReturn(true);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> coreTradesService.takeOffer(offer, "accountId", "BTC", AMOUNT, () -> true, trade -> {
                }, errorMessage -> {
                }, MakerFeeTxCheck::failOnException));

        assertEquals("offer with id 'offerId' is a bsq swap offer", exception.getMessage());
        verifyNoInteractions(coreOffersService, coreWalletsService, takeOfferPreconditions, user, offerUtil,
                takeOfferModel, mempoolService, tradeManager);
    }

    @Test
    void aBsqSwapTakeOfAnOfferWhichIsNoBsqSwapOfferStartsNothing() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> coreTradesService.takeBsqSwapOffer(offer, AMOUNT, trade -> {
                }, errorMessage -> {
                }));

        assertEquals("offer with id 'offerId' is not a bsq swap offer", exception.getMessage());
        verifyNoInteractions(coreOffersService, coreWalletsService, takeOfferPreconditions, bsqSwapTakeOfferModel,
                mempoolService, tradeManager);
    }

    @Test
    void aTakeWithAnAmountOutsideOfTheRangeOfTheOfferStartsNothing() {
        userHasAnAccountForTheOffer();

        assertThrows(IllegalArgumentException.class,
                () -> coreTradesService.takeOffer(offer, "accountId", "BTC", AMOUNT + 1, () -> true, trade -> {
                }, errorMessage -> {
                }, MakerFeeTxCheck::failOnException));

        verifyNoInteractions(takeOfferModel, mempoolService, tradeManager);
    }

    // The model refuses an amount by the rules of the trade amount, for example above the limit of the account
    @Test
    void aTakeWithAnAmountWhichTheModelRefusesStartsNothing() {
        userHasAnAccountForTheOffer();
        IllegalArgumentException refusal = new IllegalArgumentException("reason");
        doThrow(refusal).when(takeOfferModel).initModel(any(), any(), anyLong(), anyBoolean(), anyBoolean());

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> coreTradesService.takeOffer(offer, "accountId", "BTC", AMOUNT, () -> true, trade -> {
                }, errorMessage -> {
                }, MakerFeeTxCheck::failOnException));

        assertSame(refusal, exception);
        verifyNoInteractions(mempoolService, tradeManager);
    }

    // The fee is not paid in BTC instead. The currency of the request counts, so it is applied before the check.
    @Test
    void aTakeWithTheFeeInBsqIsRefusedIfTheBsqWalletCannotPayTheFee() {
        userHasAnAccountForTheOffer();
        when(offerUtil.isBsqForTakerFeeAvailable(Coin.valueOf(AMOUNT))).thenReturn(false);

        NotAvailableException exception = assertThrows(NotAvailableException.class,
                () -> coreTradesService.takeOffer(offer, "accountId", "BSQ", AMOUNT, () -> true, trade -> {
                }, errorMessage -> {
                }, MakerFeeTxCheck::failOnException));

        assertEquals("wallet has insufficient bsq to pay the taker fee for offer with id 'offerId'",
                exception.getMessage());
        InOrder inOrder = inOrder(offerUtil);
        inOrder.verify(offerUtil).maybeSetFeePaymentCurrencyPreference("BSQ");
        inOrder.verify(offerUtil).isBsqForTakerFeeAvailable(Coin.valueOf(AMOUNT));
        verifyNoInteractions(takeOfferModel, mempoolService, tradeManager);
    }

    @Test
    void aTakeIsRefusedIfTheWalletCannotPayForIt() {
        userHasAnAccountForTheOffer();
        when(takeOfferModel.isBtcWalletFunded()).thenReturn(false);

        NotAvailableException exception = assertThrows(NotAvailableException.class,
                () -> coreTradesService.takeOffer(offer, "accountId", "BTC", AMOUNT, () -> true, trade -> {
                }, errorMessage -> {
                }, MakerFeeTxCheck::failOnException));

        assertEquals("wallet has insufficient btc to take offer with id 'offerId'", exception.getMessage());
        // The check of the maker fee transaction is the last step, after every refusal of the request
        verifyNoInteractions(btcWalletService, mempoolService, tradeManager);
    }

    // The model of a BSQ swap take reports a take which it refuses to its warning handler. The request was never
    // answered in that case.
    @Test
    void aBsqSwapTakeWhichTheModelRefusesIsAnswered() {
        when(offer.isBsqSwapOffer()).thenReturn(true);
        when(bsqSwapTakeOfferModel.getMaxTradeLimit()).thenReturn(AMOUNT);
        when(bsqSwapTakeOfferModel.getMissingFundsAsCoin()).thenReturn(Coin.ZERO);
        ErrorMessageHandler errorMessageHandler = mock(ErrorMessageHandler.class);

        coreTradesService.takeBsqSwapOffer(offer, AMOUNT, trade -> {
        }, errorMessageHandler);

        ArgumentCaptor<ErrorMessageHandler> warningHandler = ArgumentCaptor.forClass(ErrorMessageHandler.class);
        verify(bsqSwapTakeOfferModel).onTakeOffer(any(), warningHandler.capture(), any(), anyBoolean());
        warningHandler.getValue().handleErrorMessage("refused");
        verify(errorMessageHandler).handleErrorMessage("refused");
    }

    private void userHasAnAccountForTheOffer() {
        when(user.getPaymentAccount("accountId")).thenReturn(new MoneyBeamAccount());
        when(offer.getPaymentMethod()).thenReturn(PaymentMethod.getPaymentMethod(PaymentMethod.MONEY_BEAM_ID));
        when(offer.getCurrencyCode()).thenReturn("EUR");
    }
}
