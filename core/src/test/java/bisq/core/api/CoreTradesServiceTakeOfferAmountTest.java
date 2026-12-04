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

import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.monetary.Price;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferUtil;
import bisq.core.offer.bisq_v1.OfferPayload;
import bisq.core.offer.bisq_v1.TakeOfferModel;
import bisq.core.offer.bsq_swap.BsqSwapTakeOfferModel;
import bisq.core.payment.MoneyBeamAccount;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.provider.mempool.FeeValidationStatus;
import bisq.core.trade.ClosedTradableFormatter;
import bisq.core.trade.ClosedTradableManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.FailedTradesManager;
import bisq.core.trade.bisq_v1.TradeUtil;
import bisq.core.trade.bsq_swap.BsqSwapTradeManager;
import bisq.core.user.User;

import org.bitcoinj.core.Coin;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// An API take uses the amount which the taker asked for, or it is refused. See
// docs/specifications/offer/take-offer-preconditions.md.
class CoreTradesServiceTakeOfferAmountTest {
    private static final String ACCOUNT_ID = "accountId";
    private static final long MIN_AMOUNT = 100_000;
    private static final long AMOUNT = 1_000_000;

    private CoreTradesService coreTradesService;
    private TakeOfferModel takeOfferModel;
    private BsqSwapTakeOfferModel bsqSwapTakeOfferModel;
    private TradeManager tradeManager;

    @BeforeEach
    void setUp() {
        takeOfferModel = mock(TakeOfferModel.class);
        bsqSwapTakeOfferModel = mock(BsqSwapTakeOfferModel.class);
        tradeManager = mock(TradeManager.class);
        User user = mock(User.class);
        when(user.getPaymentAccount(ACCOUNT_ID)).thenReturn(new MoneyBeamAccount());
        OfferUtil offerUtil = mock(OfferUtil.class);
        when(offerUtil.maybeSetFeePaymentCurrencyPreference("BTC")).thenReturn(true);
        coreTradesService = new CoreTradesService(new CoreContext(),
                mock(CoreWalletsService.class),
                mock(CoreOffersService.class),
                mock(BtcWalletService.class),
                offerUtil,
                mock(BsqSwapTradeManager.class),
                mock(ClosedTradableManager.class),
                mock(ClosedTradableFormatter.class),
                mock(FailedTradesManager.class),
                MakerFeeTxCheck.answering(FeeValidationStatus.ACK_FEE_OK),
                takeOfferModel,
                bsqSwapTakeOfferModel,
                mock(TakeOfferPreconditions.class),
                tradeManager,
                mock(TradeUtil.class),
                user);
    }

    // The model calculates the fees and the funds for its amount, so the trade must have that amount
    @Test
    void theTradeIsCreatedWithTheAmountOfTheModel() {
        Coin amountOfModel = Coin.valueOf(AMOUNT);
        when(takeOfferModel.getAmount()).thenReturn(amountOfModel);
        when(takeOfferModel.isBtcWalletFunded()).thenReturn(true);
        Offer offer = offer();

        coreTradesService.takeOffer(offer, ACCOUNT_ID, "BTC", AMOUNT, () -> true, trade -> {
        }, errorMessage -> {
        }, MakerFeeTxCheck::failOnException);

        verify(tradeManager).onTakeOffer(same(amountOfModel), any(), any(), anyBoolean(), anyLong(), any(),
                same(offer), eq(ACCOUNT_ID), eq(true), anyBoolean(), any(), any());
    }

    @Test
    void aBsqSwapAmountAboveTheSwapLimitIsRefused() {
        when(bsqSwapTakeOfferModel.getMaxTradeLimit()).thenReturn(AMOUNT - 1);
        Offer offer = offer();

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> coreTradesService.takeBsqSwapOffer(offer, AMOUNT, trade -> {
                }, errorMessage -> {
                }));

        assertEquals("intended trade amount 0.01 is above the bsq swap trade limit of 0.00999999",
                exception.getMessage());
        verify(bsqSwapTakeOfferModel, never()).initWithData(any());
        verify(bsqSwapTakeOfferModel, never()).applyAmount(any());
        verify(bsqSwapTakeOfferModel, never()).onTakeOffer(any(), any(), any(), anyBoolean());
    }

    @Test
    void aBsqSwapAmountAtTheSwapLimitIsTaken() {
        when(bsqSwapTakeOfferModel.getMaxTradeLimit()).thenReturn(AMOUNT);
        when(bsqSwapTakeOfferModel.getMissingFundsAsCoin()).thenReturn(Coin.ZERO);
        Offer offer = offer();

        coreTradesService.takeBsqSwapOffer(offer, AMOUNT, trade -> {
        }, errorMessage -> {
        });

        verify(bsqSwapTakeOfferModel).applyAmount(Coin.valueOf(AMOUNT));
        verify(bsqSwapTakeOfferModel).onTakeOffer(any(), any(), any(), anyBoolean());
    }

    private static Offer offer() {
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn("offerId");
        when(offer.getPaymentMethod()).thenReturn(PaymentMethod.getPaymentMethod(PaymentMethod.MONEY_BEAM_ID));
        when(offer.getCurrencyCode()).thenReturn("EUR");
        when(offer.getMinAmount()).thenReturn(Coin.valueOf(MIN_AMOUNT));
        when(offer.getAmount()).thenReturn(Coin.valueOf(AMOUNT));
        when(offer.getPrice()).thenReturn(Price.valueOf("EUR", 500_000_000));
        when(offer.getOfferPayload()).thenReturn(Optional.of(mock(OfferPayload.class)));
        return offer;
    }
}
