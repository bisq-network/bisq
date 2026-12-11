package bisq.core.offer;

import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.Restrictions;
import bisq.core.locale.FiatCurrency;
import bisq.core.monetary.Volume;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.provider.price.MarketPrice;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.trade.statistics.TradeStatistics3;
import bisq.core.trade.statistics.TradeStatisticsManager;
import bisq.core.user.Preferences;
import bisq.core.util.coin.BsqFormatter;

import org.bitcoinj.core.Coin;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

public class OfferUtilTest {

    @Test
    public void testGetOfferIdWithMutationCounter() {
        assertEquals(
                OfferUtil.getOfferIdWithMutationCounter("R2WLX85L-0a7709f1-7857-4136-9a96-2ffdf377abe6-199"),
                "R2WLX85L-0a7709f1-7857-4136-9a96-2ffdf377abe6-199-1"
        );

        assertEquals(
                OfferUtil.getOfferIdWithMutationCounter("R2WLX85L-0a7709f1-7857-4136-9a96-2ffdf377abe6-199-4"),
                "R2WLX85L-0a7709f1-7857-4136-9a96-2ffdf377abe6-199-5"
        );
    }

    @Test
    public void testGetTxFeeByVsizeAveragesWithDepositTxVsize() {
        OfferUtil offerUtil = createOfferUtil();

        assertEquals(Coin.valueOf(424), offerUtil.getTxFeeByVsize(Coin.valueOf(2), 192));
    }

    @Test
    public void testGetTxFeeByVsizeRejectsInvalidVsize() {
        OfferUtil offerUtil = createOfferUtil();

        assertThrows(IllegalArgumentException.class, () -> offerUtil.getTxFeeByVsize(Coin.valueOf(2), 0));
        assertThrows(IllegalArgumentException.class, () -> offerUtil.getTxFeeByVsize(Coin.valueOf(2), -1));
    }

    // The mining fee of each of the three transactions is 1920 satoshi. A trade fee in BSQ is credited up to the
    // mining fee of the fee transaction. The API credited the whole trade fee and so required less BTC for a take
    // than the desktop, by the part of the trade fee above the mining fee of the fee transaction.
    @ParameterizedTest
    @CsvSource({
            "0, 5760",
            "1000, 4760",
            "1919, 3841",
            "1920, 3840",
            "1921, 3840",
            "5000, 3840",
            "50000, 3840"
    })
    public void testTakersTotalTxFeeCreditsATradeFeeInBsqUpToTheMiningFeeOfTheFeeTx(long tradeFeeInBsq,
                                                                                    long expected) {
        Coin txFee = Coin.valueOf(1920);

        assertEquals(Coin.valueOf(expected),
                OfferUtil.getTakersTotalTxFee(txFee, txFee, txFee, false, Coin.valueOf(tradeFeeInBsq)));
    }

    @Test
    public void testTakersTotalTxFeeCreditsOnlyTheMiningFeeOfTheFeeTx() {
        assertEquals(Coin.valueOf(100 + 20_000 + 30_000 - 100),
                OfferUtil.getTakersTotalTxFee(Coin.valueOf(100),
                        Coin.valueOf(20_000),
                        Coin.valueOf(30_000),
                        false,
                        Coin.valueOf(5000)));
    }

    @Test
    public void testTakersTotalTxFeeHasNoCreditForATradeFeeInBtcOrWithoutATradeFee() {
        Coin txFee = Coin.valueOf(1920);

        assertEquals(Coin.valueOf(5760), OfferUtil.getTakersTotalTxFee(txFee, txFee, txFee, true, Coin.valueOf(1000)));
        assertEquals(Coin.valueOf(5760), OfferUtil.getTakersTotalTxFee(txFee, txFee, txFee, false, null));
    }

    @Test
    public void testIsFiatOffer() {
        Offer offer;

        offer = mock(Offer.class);
        when(offer.getBaseCurrencyCode()).thenReturn("BTC");
        when(offer.isBsqSwapOffer()).thenReturn(false);
        assertTrue(OfferUtil.isFiatOffer(offer));

        offer = mock(Offer.class);
        when(offer.getBaseCurrencyCode()).thenReturn("EUR");
        when(offer.isBsqSwapOffer()).thenReturn(false);
        assertFalse(OfferUtil.isFiatOffer(offer));

        offer = mock(Offer.class);
        when(offer.getBaseCurrencyCode()).thenReturn("BTC");
        when(offer.isBsqSwapOffer()).thenReturn(true);
        assertFalse(OfferUtil.isFiatOffer(offer));

        offer = mock(Offer.class);
        when(offer.getBaseCurrencyCode()).thenReturn("EUR");
        when(offer.isBsqSwapOffer()).thenReturn(false);
        assertFalse(OfferUtil.isFiatOffer(offer));
    }

    @Test
    public void testIsAltcoinOffer() {
        Offer offer;

        offer = mock(Offer.class);
        when(offer.getCounterCurrencyCode()).thenReturn("BTC");
        when(offer.isBsqSwapOffer()).thenReturn(false);
        assertTrue(OfferUtil.isAltcoinOffer(offer));

        offer = mock(Offer.class);
        when(offer.getCounterCurrencyCode()).thenReturn("EUR");
        when(offer.isBsqSwapOffer()).thenReturn(false);
        assertFalse(OfferUtil.isAltcoinOffer(offer));

        offer = mock(Offer.class);
        when(offer.getCounterCurrencyCode()).thenReturn("BTC");
        when(offer.isBsqSwapOffer()).thenReturn(true);
        assertFalse(OfferUtil.isAltcoinOffer(offer));

        offer = mock(Offer.class);
        when(offer.getCounterCurrencyCode()).thenReturn("EUR");
        when(offer.isBsqSwapOffer()).thenReturn(false);
        assertFalse(OfferUtil.isAltcoinOffer(offer));
    }

    // Positive control: 100 BSQ at 0.00002 BTC per BSQ and 100000 USD per BTC
    @Test
    public void testBsqFeeInUserFiatCurrency() {
        OfferUtil offerUtil = createOfferUtil(bsqStatistics(2000));

        Optional<Volume> fee = offerUtil.getFeeInUserFiatCurrency(Coin.valueOf(10_000), false, new BsqFormatter());

        assertEquals(Volume.parse("200", "USD").getValue(), fee.orElseThrow().getValue());
    }

    // A valid statistic can set the average BSQ price to 1 BSQ for 2 * 10^8 BTC. A fee of 100 BSQ in USD then
    // exceeds the long range. The fee is shown without its fiat value instead of failing the offer views.
    @Test
    public void testBsqFeeInUserFiatCurrencyIsEmptyIfItExceedsTheLongRange() {
        TradeStatistics3 bsqStatistics = bsqStatistics(20_000_000_000_000_000L);
        assertTrue(bsqStatistics.isValid());
        OfferUtil offerUtil = createOfferUtil(bsqStatistics);

        Optional<Volume> fee = offerUtil.getFeeInUserFiatCurrency(Coin.valueOf(10_000), false, new BsqFormatter());

        assertEquals(Optional.empty(), fee);
    }

    // Only a user who has chosen BSQ for the trade fee misses BSQ
    @ParameterizedTest
    @CsvSource({
            "true, true, false",
            "true, false, false",
            "false, true, false",
            "false, false, true"
    })
    public void testIsBsqMissingForTakerFee(boolean payFeeInBtc, boolean isBsqAvailable, boolean expected) {
        Coin amount = Coin.valueOf(1_000_000);
        Preferences preferences = mock(Preferences.class);
        when(preferences.getPayFeeInBtc()).thenReturn(payFeeInBtc);
        OfferUtil offerUtil = spy(new OfferUtil(null, null, null, preferences, null, null, null, null));
        doReturn(isBsqAvailable).when(offerUtil).isBsqForTakerFeeAvailable(amount);

        assertEquals(expected, offerUtil.isBsqMissingForTakerFee(amount));
    }

    // The BSQ wallet can pay a taker fee of 1.5 BSQ if it holds the fee and on top of it the smallest amount which
    // a BSQ output can hold, 5.46 BSQ. A balance which equals the fee is not enough.
    @ParameterizedTest
    @CsvSource({
            "0, false",
            "149, false",
            "150, false",
            "695, false",
            "696, true",
            "100000, true"
    })
    public void testIsBsqForTakerFeeAvailableAtTheDustLimit(long availableBalance, boolean expected) {
        assertEquals(546, Restrictions.getMinNonDustOutput().value);
        Coin amount = Coin.valueOf(1_000_000);
        BsqWalletService bsqWalletService = mock(BsqWalletService.class);
        when(bsqWalletService.getAvailableBalance()).thenReturn(Coin.valueOf(availableBalance));
        OfferUtil offerUtil = spy(new OfferUtil(null, bsqWalletService, null, null, null, null, null, null));
        // The fee comes from the DAO parameters, which are statics of the JVM
        doReturn(Coin.valueOf(150)).when(offerUtil).getTakerFee(false, amount);

        assertEquals(expected, offerUtil.isBsqForTakerFeeAvailable(amount));
    }

    @Test
    public void testMaybeSetFeePaymentCurrencyPreferenceRejectsInvalidCurrencyInRootLocale() {
        Locale defaultLocale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            OfferUtil offerUtil = createOfferUtil();

            IllegalStateException exception = assertThrows(IllegalStateException.class,
                    () -> offerUtil.maybeSetFeePaymentCurrencyPreference("bi"));

            assertEquals("BI cannot be used to pay trade fees", exception.getMessage());
        } finally {
            Locale.setDefault(defaultLocale);
        }
    }

    private static OfferUtil createOfferUtil() {
        return new OfferUtil(null, null, null, null, null, null, null, null);
    }

    private static OfferUtil createOfferUtil(TradeStatistics3 bsqStatistics) {
        Preferences preferences = mock(Preferences.class);
        when(preferences.getPreferredTradeCurrency()).thenReturn(new FiatCurrency("USD"));
        when(preferences.getBsqAverageTrimThreshold()).thenReturn(0.05);
        PriceFeedService priceFeedService = mock(PriceFeedService.class);
        when(priceFeedService.getMarketPrice("USD")).thenReturn(new MarketPrice("USD", 100_000, 0, true));
        TradeStatisticsManager tradeStatisticsManager = mock(TradeStatisticsManager.class);
        when(tradeStatisticsManager.getNavigableTradeStatisticsSet()).thenReturn(new TreeSet<>(Set.of(bsqStatistics)));
        return new OfferUtil(null, null, null, preferences, priceFeedService, null, null, tradeStatisticsManager);
    }

    private static TradeStatistics3 bsqStatistics(long price) {
        return new TradeStatistics3("BSQ", price, Coin.parseCoin("2").value, PaymentMethod.BLOCK_CHAINS_ID,
                System.currentTimeMillis() - TimeUnit.HOURS.toMillis(1), null, null, (TreeMap<String, String>) null);
    }
}
