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
package bisq.core.offer.bisq_v1;

import bisq.core.account.witness.AccountAgeWitnessService;
import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.monetary.Price;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferDirection;
import bisq.core.offer.OfferUtil;
import bisq.core.payment.PaymentAccount;
import bisq.core.payment.TradeLimits;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.provider.fee.FeeService;
import bisq.core.provider.price.PriceFeedService;

import org.bitcoinj.core.Coin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static bisq.core.btc.model.AddressEntry.Context.OFFER_FUNDING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// The model of an API take uses the amount which the taker asked for, or refuses the take before the wallet reserves
// an address for it. See docs/specifications/offer/take-offer-preconditions.md.
class TakeOfferModelTest {
    private static final String OFFER_ID = "offerId";
    private static final long OFFER_MIN_AMOUNT = 100_000;
    private static final long OFFER_AMOUNT = 1_000_000;
    // The dust limit is 546 satoshi
    private static final long DUST = 545;

    private AccountAgeWitnessService accountAgeWitnessService;
    private BtcWalletService btcWalletService;
    private PaymentAccount paymentAccount;
    private TakeOfferModel model;

    @BeforeEach
    void setUp() {
        accountAgeWitnessService = mock(AccountAgeWitnessService.class);
        btcWalletService = mock(BtcWalletService.class);
        FeeService feeService = mock(FeeService.class);
        OfferUtil offerUtil = mock(OfferUtil.class);
        paymentAccount = mock(PaymentAccount.class);
        when(paymentAccount.getId()).thenReturn("accountId");
        when(feeService.getTxFeePerVbyte()).thenReturn(Coin.valueOf(10));
        when(offerUtil.getTxFeeByVsize(any(), anyInt())).thenReturn(Coin.valueOf(1920));
        when(offerUtil.isCurrencyForTakerFeeBtc(any())).thenReturn(true);
        when(offerUtil.getTakerFee(anyBoolean(), any())).thenReturn(Coin.valueOf(5000));
        when(offerUtil.getBalanceShortage(any(), any())).thenReturn(Coin.ZERO);
        when(offerUtil.isBalanceSufficient(any(), any())).thenReturn(true);
        when(btcWalletService.getOrCreateAddressEntry(OFFER_ID, OFFER_FUNDING)).thenReturn(mock(AddressEntry.class));
        when(btcWalletService.getBalanceForAddress(any())).thenReturn(Coin.ZERO);
        when(btcWalletService.getSavingWalletBalance()).thenReturn(Coin.COIN);
        model = new TakeOfferModel(accountAgeWitnessService,
                btcWalletService,
                feeService,
                offerUtil,
                mock(PriceFeedService.class));
    }

    @Test
    void theFullAmountOfTheOfferIsUsedAtTheTradeLimitOfTheAccount() {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT);

        model.initModel(offer, paymentAccount, OFFER_AMOUNT, true);

        assertEquals(Coin.valueOf(OFFER_AMOUNT), model.getAmount());
        assertTrue(model.isBtcWalletFunded());
        verify(btcWalletService).getOrCreateAddressEntry(OFFER_ID, OFFER_FUNDING);
    }

    @Test
    void aPartOfTheOfferAmountIsUsedAsAskedFor() {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT);

        model.initModel(offer, paymentAccount, 250_000, true);

        assertEquals(Coin.valueOf(250_000), model.getAmount());
    }

    // The model had reduced such an amount to the trade limit, while the trade was created with the amount asked for
    @Test
    void anAmountAboveTheTradeLimitOfTheAccountIsRefused() {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT - 1);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> model.initModel(offer, paymentAccount, OFFER_AMOUNT, true));

        assertEquals("intended trade amount 0.01 is above the trade limit of 0.00999999 of payment account " +
                "with id 'accountId'", exception.getMessage());
        assertNull(model.getAmount());
        verifyNoInteractions(btcWalletService);
    }

    @Test
    void anAmountOutsideOfTheRangeOfTheOfferIsRefused() {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(Coin.COIN.value);

        assertThrows(IllegalArgumentException.class,
                () -> model.initModel(offer, paymentAccount, OFFER_MIN_AMOUNT - 1, true));
        assertThrows(IllegalArgumentException.class,
                () -> model.initModel(offer, paymentAccount, OFFER_AMOUNT + 1, true));
        assertThrows(IllegalArgumentException.class,
                () -> model.initModel(offer, paymentAccount, 0, true));

        verifyNoInteractions(btcWalletService);
    }

    // The maker drops a take offer request with such an amount without a reply, see
    // docs/specifications/trade/deposit-maker-change.md
    @Test
    void anAmountWhichLeavesADustRemainderOfTheOfferIsRefused() {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> model.initModel(offer, paymentAccount, OFFER_AMOUNT - DUST, true));

        assertTrue(exception.getMessage().startsWith("Trade amount must not leave a dust amount of the offer"),
                exception.getMessage());
        verifyNoInteractions(btcWalletService);
    }

    @Test
    void anAmountWhichLeavesTheDustLimitOfTheOfferIsUsed() {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT);

        model.initModel(offer, paymentAccount, OFFER_AMOUNT - DUST - 1, true);

        assertEquals(Coin.valueOf(OFFER_AMOUNT - DUST - 1), model.getAmount());
    }

    // An offer of an early version can have an amount above the maximum trade amount
    @Test
    void anAmountAboveTheMaximumTradeAmountIsRefused() {
        long aboveMax = TradeLimits.MAX_TRADE_AMOUNT.value + 1;
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, aboveMax);
        setTradeLimit(aboveMax);

        assertThrows(IllegalArgumentException.class,
                () -> model.initModel(offer, paymentAccount, aboveMax, true));

        verifyNoInteractions(btcWalletService);
    }

    // An altcoin volume below half of the smallest unit rounds to zero, so that nothing would be paid for the BTC
    @Test
    void anAmountWithAVolumeOfZeroIsRefused() {
        Offer offer = offer(OFFER_MIN_AMOUNT, OFFER_AMOUNT, "XMR", PaymentMethod.BLOCK_CHAINS_ID);
        // 10 million BTC for one XMR: 0.001 BTC buy a hundredth of the smallest XMR unit of a trade
        when(offer.getPrice()).thenReturn(Price.valueOf("XMR", 1_000_000_000_000_000L));
        setTradeLimit(OFFER_AMOUNT);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> model.initModel(offer, paymentAccount, OFFER_MIN_AMOUNT, true));

        assertTrue(exception.getMessage().startsWith("Trade volume must not be zero"), exception.getMessage());
        verifyNoInteractions(btcWalletService);
    }

    private void setTradeLimit(long tradeLimit) {
        when(accountAgeWitnessService.getMyTradeLimit(any(), any(), any())).thenReturn(tradeLimit);
    }

    private static Offer fiatOffer(long minAmount, long amount) {
        Offer offer = offer(minAmount, amount, "EUR", PaymentMethod.SEPA_ID);
        when(offer.isFiatOffer()).thenReturn(true);
        when(offer.getPrice()).thenReturn(Price.valueOf("EUR", 500_000_000));
        return offer;
    }

    private static Offer offer(long minAmount, long amount, String currencyCode, String paymentMethodId) {
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn(OFFER_ID);
        when(offer.getMinAmount()).thenReturn(Coin.valueOf(minAmount));
        when(offer.getAmount()).thenReturn(Coin.valueOf(amount));
        when(offer.getCurrencyCode()).thenReturn(currencyCode);
        when(offer.getPaymentMethod()).thenReturn(PaymentMethod.getPaymentMethod(paymentMethodId));
        when(offer.getDirection()).thenReturn(OfferDirection.SELL);
        when(offer.getMirroredDirection()).thenReturn(OfferDirection.BUY);
        when(offer.getBuyerSecurityDeposit()).thenReturn(Coin.valueOf(150_000));
        when(offer.getSellerSecurityDeposit()).thenReturn(Coin.valueOf(150_000));
        return offer;
    }
}
