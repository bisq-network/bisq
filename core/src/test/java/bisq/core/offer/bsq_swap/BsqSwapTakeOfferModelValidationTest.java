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

package bisq.core.offer.bsq_swap;

import bisq.core.btc.exceptions.InsufficientBsqException;
import bisq.core.btc.model.RawTransactionInput;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.dao.DaoFacade;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.monetary.Price;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferDirection;
import bisq.core.offer.OfferUtil;
import bisq.core.offer.TradeKind;
import bisq.core.provider.fee.FeeService;
import bisq.core.trade.TradeManager;

import bisq.network.p2p.NodeAddress;

import bisq.common.util.Tuple2;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.InsufficientMoneyException;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BsqSwapTakeOfferModelValidationTest {
    private static final String OFFER_ID = "swapOfferId";
    private static final NodeAddress MAKER = new NodeAddress("maker.onion", 9999);

    private BtcWalletService btcWalletService;
    private BsqWalletService bsqWalletService;
    private FeeService feeService;
    private BsqSwapTakeOfferModel model;
    private TradeManager tradeManager;
    private MockedStatic<FeeService> mockedFeeService;
    private final FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);

    @BeforeEach
    void setUp() throws InsufficientBsqException, InsufficientMoneyException {
        mockedFeeService = mockStatic(FeeService.class, CALLS_REAL_METHODS);
        mockedFeeService.when(() -> FeeService.getMinTakerFee(false)).thenReturn(Coin.valueOf(3));
        mockedFeeService.when(() -> FeeService.getMinMakerFee(false)).thenReturn(Coin.valueOf(3));
        btcWalletService = mock(BtcWalletService.class);
        bsqWalletService = mock(BsqWalletService.class);
        feeService = mock(FeeService.class);
        when(feeService.getTxFeePerVbyte()).thenReturn(Coin.valueOf(10));
        when(bsqWalletService.getAvailableBalanceForBsqSwap()).thenReturn(Coin.COIN);
        doReturn(new Tuple2<>(List.of(mock(RawTransactionInput.class)), Coin.ZERO))
                .when(bsqWalletService).getBuyersBsqInputsForBsqSwapTx(any());
        when(btcWalletService.getSelectableBalance(any())).thenReturn(Coin.COIN);
        doReturn(new Tuple2<>(List.of(mock(RawTransactionInput.class)), Coin.ZERO))
                .when(btcWalletService).getInputsAndChange(any(), any());
        tradeManager = mock(TradeManager.class);
        model = new BsqSwapTakeOfferModel(mock(OfferUtil.class, CALLS_REAL_METHODS),
                btcWalletService,
                bsqWalletService,
                mock(DaoFacade.class),
                feeService,
                tradeManager,
                filterPolicyService);
    }

    @AfterEach
    void tearDown() {
        if (mockedFeeService != null) {
            mockedFeeService.close();
        }
    }

    @Test
    void validSwapOfferPassesAmountAndPayoutChecks() {
        // 0.01 BTC at 0.00002 BTC/BSQ = 500 BSQ
        Offer offer = swapOffer(OfferDirection.SELL, 1_000_000L, 2_000L);

        model.initWithData(offer);
        model.applyAmount(Coin.valueOf(1_000_000L));

        assertDoesNotThrow(() -> model.verifySwapAmounts());
        assertDoesNotThrow(() -> model.verifyPayoutIsAboveDust());
    }

    // A model which is initialized for another offer must not keep the BSQ volume or the payout of the earlier one,
    // also if the new offer gives no values for them.
    @Test
    void reinitializingModelClearsPriorVolumeAndPayoutState() {
        Offer validOffer = swapOffer(OfferDirection.SELL, 1_000_000L, 2_000L);
        model.initWithData(validOffer);
        model.applyAmount(Coin.valueOf(1_000_000L));
        assertDoesNotThrow(() -> model.verifySwapAmounts());

        Offer zeroAmountOffer = swapOffer(OfferDirection.SELL, 0L, 2_000L);
        model.initWithData(zeroAmountOffer);

        assertNull(model.getVolume().get());
        assertNull(model.getBsqAmount().get());
        assertNull(model.getInputAmountAsCoin().get());
        assertNull(model.getPayoutAmountAsCoin().get());
        assertThrows(IllegalArgumentException.class, () -> model.verifySwapAmounts());
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, -1L, -2_000L})
    void nonPositiveOfferPriceIsRefused(long invalidPrice) {
        Offer validOffer = swapOffer(OfferDirection.SELL, 1_000_000L, 2_000L);
        model.initWithData(validOffer);

        Offer invalidPriceOffer = swapOffer(OfferDirection.SELL, 1_000_000L, invalidPrice);
        model.initWithData(invalidPriceOffer);
        model.applyAmount(Coin.valueOf(1_000_000L));

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> model.verifySwapAmounts());
        assertTrue(exception.getMessage().contains("non-positive price"), exception.getMessage());
    }

    // A high BTC/BSQ price on a buy offer can round the BSQ trade amount to zero or leave a dust seller BSQ payout
    // even while the seller taker's BTC wallet is fully funded.
    @ParameterizedTest
    @ValueSource(longs = {
            100_000_000_000_000L, // rounds BSQ trade amount to 0
            20_000_000L           // 0.001 BTC / 0.2 BTC per BSQ = 0.005 -> 5.00 BSQ (500 sats), below 546 dust
    })
    void zeroOrSubDustSellerBsqPayoutIsRefused(long highPrice) {
        Offer buyOffer = swapOffer(OfferDirection.BUY, 100_000L, highPrice);

        model.initWithData(buyOffer);
        model.applyAmount(Coin.valueOf(100_000L));

        assertThrows(IllegalArgumentException.class, () -> model.verifySwapAmounts());
    }

    @Test
    void subDustBuyerBtcPayoutAtMinimumTxSizeIsRefused() {
        // At 10 sat/vbyte, 1-input buyer tx fee is 10 * 104 - 3 = 1037 sats; 1500 - 1037 = 463 sats < 546 dust
        Offer smallSellOffer = swapOffer(OfferDirection.SELL, 1_500L, 20L);

        model.initWithData(smallSellOffer);
        model.applyAmount(Coin.valueOf(1_500L));

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> model.verifySwapAmounts());
        assertTrue(exception.getMessage().contains("buyer btc payout below the minimum non-dust amount"),
                exception.getMessage());
    }

    @Test
    void subDustBuyerBtcPayoutFromFragmentedBsqInputsIsRefused() throws InsufficientBsqException {
        // 1 input passes verifySwapAmounts (2000 - 1037 = 963 >= 546), but 3 BSQ inputs cost 10 * 209 - 3 = 2087 sats,
        // leaving a negative (-87 sat) buyer BTC payout after input selection.
        List<RawTransactionInput> fragmentedInputs = List.of(
                mock(RawTransactionInput.class),
                mock(RawTransactionInput.class),
                mock(RawTransactionInput.class));
        doReturn(new Tuple2<>(fragmentedInputs, Coin.ZERO))
                .when(bsqWalletService).getBuyersBsqInputsForBsqSwapTx(any());
        Offer sellOffer = swapOffer(OfferDirection.SELL, 2_000L, 20L);

        model.initWithData(sellOffer);
        model.applyAmount(Coin.valueOf(2_000L));
        assertDoesNotThrow(() -> model.verifySwapAmounts());

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> model.verifyPayoutIsAboveDust());
        assertTrue(exception.getMessage().contains("payout below the minimum non-dust amount"),
                exception.getMessage());
    }

    // The user of the desktop can type the volume before the price or the amount. It must not be cleared then.
    @Test
    void aMissingPriceKeepsTheVolume() {
        model.initWithData(swapOffer(OfferDirection.SELL, 1_000_000L, 2_000L));
        assertNotNull(model.getVolume().get());

        model.setPrice(null);
        model.setBtcAmount(Coin.valueOf(500_000L));
        model.calculateVolume();

        assertNotNull(model.getVolume().get());
        assertNotNull(model.getBsqAmount().get());
    }

    // The desktop takes through onTakeOffer and gets the same refusal as the API, as a warning
    @Test
    void onTakeOfferRefusesASubDustBuyerPayoutWithAWarning() {
        Offer smallSellOffer = swapOffer(OfferDirection.SELL, 1_500L, 20L);
        model.initWithData(smallSellOffer);
        model.applyAmount(Coin.valueOf(1_500L));
        List<String> warnings = new ArrayList<>();

        model.onTakeOffer(trade -> {
        }, warnings::add, errorMessage -> {
        }, false);

        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("buyer btc payout below the minimum non-dust amount"), warnings.get(0));
        verify(tradeManager, never()).onTakeBsqSwapOffer(any(), any(), anyLong(), anyLong(), anyLong(), anyBoolean(),
                any(), any());
    }

    private enum Refusal {
        BANNED_CURRENCY("offerbook.warning.bannedCurrency",
                (policy, trades) -> when(policy.isCurrencyBanned(any())).thenReturn(true)),
        BANNED_PAYMENT_METHOD("offerbook.warning.bannedPaymentMethod",
                (policy, trades) -> when(policy.isPaymentMethodBanned(any())).thenReturn(true)),
        BANNED_OFFER("offerbook.warning.offerBanned",
                (policy, trades) -> when(policy.isOfferIdBanned(OFFER_ID)).thenReturn(true)),
        BANNED_MAKER("offerbook.warning.traderBanned",
                (policy, trades) -> when(policy.isNodeAddressBanned(MAKER)).thenReturn(true)),
        BSQ_SWAPS_STOPPED("offerbook.warning.bsqSwapsStopped",
                (policy, trades) -> when(policy.isBsqSwapDisabled()).thenReturn(true)),
        TRADING_STOPPED("popup.warning.tradingStopped",
                (policy, trades) -> {
                    when(policy.isTradingDisabled()).thenReturn(true);
                    when(policy.isTradingDisabledOnAllVersions()).thenReturn(true);
                }),
        UPDATE_REQUIRED("offerbook.warning.requireUpdateToNewVersion",
                (policy, trades) -> when(policy.isTradingDisabled()).thenReturn(true)),
        NEW_TRADES_PAUSED("offerbook.warning.newTradesPaused",
                (policy, trades) -> when(policy.isNewTradePaused(TradeKind.BSQ_SWAP)).thenReturn(true)),
        USED_OFFER("offerbook.warning.offerWasAlreadyUsedInTrade",
                (policy, trades) -> when(trades.wasOfferAlreadyUsedInTrade(OFFER_ID)).thenReturn(true));

        private final String key;
        private final BiConsumer<FilterPolicyService, TradeManager> cause;

        Refusal(String key, BiConsumer<FilterPolicyService, TradeManager> cause) {
            this.key = key;
            this.cause = cause;
        }
    }

    // Each ban and each stop of new trades refuses the take with its own text, before the maker is asked
    @ParameterizedTest
    @EnumSource(Refusal.class)
    void onTakeOfferRefusesABannedOrStoppedTakeWithTheReason(Refusal refusal) {
        Res.setup();
        Offer offer = swapOffer(OfferDirection.SELL, 1_000_000L, 2_000L);
        model.initWithData(offer);
        model.applyAmount(Coin.valueOf(1_000_000L));
        refusal.cause.accept(filterPolicyService, tradeManager);
        List<String> warnings = new ArrayList<>();

        model.onTakeOffer(trade -> {
        }, warnings::add, errorMessage -> {
        }, false);

        assertEquals(List.of(Res.get(refusal.key)), warnings);
        verify(tradeManager, never()).onTakeBsqSwapOffer(any(), any(), anyLong(), anyLong(), anyLong(), anyBoolean(),
                any(), any());
    }

    @Test
    void onTakeOfferStartsTheTakeWithoutABanOrStop() {
        Offer offer = swapOffer(OfferDirection.SELL, 1_000_000L, 2_000L);
        model.initWithData(offer);
        model.applyAmount(Coin.valueOf(1_000_000L));
        List<String> warnings = new ArrayList<>();

        model.onTakeOffer(trade -> {
        }, warnings::add, errorMessage -> {
        }, false);

        assertEquals(List.of(), warnings);
        verify(tradeManager).onTakeBsqSwapOffer(any(), any(), anyLong(), anyLong(), anyLong(), anyBoolean(),
                any(), any());
    }

    private static Offer swapOffer(OfferDirection direction, long amount, long price) {
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn(OFFER_ID);
        when(offer.getMakerNodeAddress()).thenReturn(MAKER);
        when(offer.isBsqSwapOffer()).thenReturn(true);
        when(offer.getDirection()).thenReturn(direction);
        when(offer.isBuyOffer()).thenReturn(direction == OfferDirection.BUY);
        when(offer.isSellOffer()).thenReturn(direction == OfferDirection.SELL);
        when(offer.getAmount()).thenReturn(Coin.valueOf(amount));
        when(offer.getMinAmount()).thenReturn(Coin.valueOf(amount));
        when(offer.getPrice()).thenReturn(Price.valueOf("BSQ", price));
        return offer;
    }
}
