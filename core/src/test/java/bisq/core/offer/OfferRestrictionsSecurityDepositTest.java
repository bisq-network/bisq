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
package bisq.core.offer;

import bisq.core.btc.TxFeeEstimationService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.Restrictions;
import bisq.core.offer.bisq_v1.CreateOfferService;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.user.User;

import bisq.network.p2p.P2PService;

import bisq.common.crypto.PubKeyRing;

import org.bitcoinj.core.Coin;

import java.util.stream.DoubleStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The rule of docs/specifications/offer/security-deposit-bounds.md
class OfferRestrictionsSecurityDepositTest {
    private static final Coin MIN_SECURITY_DEPOSIT = Restrictions.getMinBuyerSecurityDepositAsCoin();
    private static final Coin HIGHEST_HISTORIC_MIN_SECURITY_DEPOSIT = Coin.parseCoin("0.006");

    private CreateOfferService createOfferService;

    @BeforeEach
    void setUp() {
        OfferUtil offerUtil = mock(OfferUtil.class);
        when(offerUtil.isBuyOffer(any())).thenCallRealMethod();
        createOfferService = new CreateOfferService(offerUtil,
                mock(TxFeeEstimationService.class),
                mock(PriceFeedService.class),
                mock(P2PService.class),
                mock(PubKeyRing.class),
                mock(User.class),
                mock(BtcWalletService.class));
    }

    // The deposits come from the code of the maker, so the test fails if that code starts to set a deposit which
    // the taker refuses
    @ParameterizedTest
    @MethodSource("offerAmountsAndPercentages")
    void theDepositsWhichAMakerSetsAreNotExcessive(long offerAmount, double percentage) {
        Coin amount = Coin.valueOf(offerAmount);
        Coin buyerSecurityDeposit = createOfferService.getSecurityDeposit(OfferDirection.BUY,
                amount, percentage, percentage);
        Coin sellerSecurityDeposit = createOfferService.getSecurityDeposit(OfferDirection.SELL,
                amount, percentage, percentage);
        assertFalse(buyerSecurityDeposit.isLessThan(MIN_SECURITY_DEPOSIT));
        assertFalse(sellerSecurityDeposit.isLessThan(MIN_SECURITY_DEPOSIT));

        assertFalse(OfferRestrictions.hasExcessiveSecurityDeposit(
                offer(amount, buyerSecurityDeposit, sellerSecurityDeposit)));
    }

    static Stream<Arguments> offerAmountsAndPercentages() {
        // From the minimum to the maximum trade amount, with amounts whose half is not a whole satoshi and the
        // amounts around 0.012 BTC, where half of the amount reaches the tolerated minimum of earlier versions
        long[] amounts = {10_000, 33_333, 600_000, 1_199_999, 1_200_000, 1_200_001, 1_200_003, 12_345_679,
                49_999_999, 50_000_000};
        double[] percentages = {Restrictions.getMinBuyerSecurityDepositAsPercent(), 0.3333, 0.4999,
                Restrictions.getMaxBuyerSecurityDepositAsPercent()};
        return LongStream.of(amounts).boxed()
                .flatMap(amount -> DoubleStream.of(percentages)
                        .mapToObj(percentage -> Arguments.of(amount, percentage)));
    }

    @Test
    void theMaximumIsHalfOfTheOfferAmount() {
        Coin amount = Coin.valueOf(50_000_000);
        Coin max = Coin.valueOf(25_000_000);

        assertEquals(max, OfferRestrictions.getMaxSecurityDeposit(amount));
        assertFalse(OfferRestrictions.hasExcessiveSecurityDeposit(offer(amount, max, max)));
    }

    @Test
    void oneSatoshiAboveTheMaximumIsExcessiveForEitherDeposit() {
        Coin amount = Coin.valueOf(50_000_000);
        Coin max = OfferRestrictions.getMaxSecurityDeposit(amount);
        Coin aboveMax = max.add(Coin.SATOSHI);

        assertTrue(OfferRestrictions.hasExcessiveSecurityDeposit(offer(amount, aboveMax, max)));
        assertTrue(OfferRestrictions.hasExcessiveSecurityDeposit(offer(amount, max, aboveMax)));
        assertTrue(OfferRestrictions.hasExcessiveSecurityDeposit(offer(amount, aboveMax, MIN_SECURITY_DEPOSIT)));
        assertTrue(OfferRestrictions.hasExcessiveSecurityDeposit(offer(amount, MIN_SECURITY_DEPOSIT, aboveMax)));
    }

    // The maker rounds half of a satoshi up, and so does the maximum
    @Test
    void halfOfTheAmountIsRoundedLikeTheDepositOfAMaker() {
        assertEquals(Coin.valueOf(600_001), OfferRestrictions.getMaxSecurityDeposit(Coin.valueOf(1_200_001)));
        assertEquals(Coin.valueOf(600_002), OfferRestrictions.getMaxSecurityDeposit(Coin.valueOf(1_200_003)));
    }

    // An offer keeps the deposits of the version which created it. The minimum was 0.001 BTC before v1.9.19,
    // 0.006 BTC from v1.2.5 until v1.6.0 and 0.005 BTC for the seller before that.
    @ParameterizedTest
    @ValueSource(strings = {"0.0003", "0.001", "0.005", "0.006"})
    void aSmallOfferCanCarryTheMinimumDepositOfAnEarlierVersion(String minimumOfEarlierVersion) {
        Coin amount = Restrictions.getMinTradeAmount();
        Coin deposit = Coin.parseCoin(minimumOfEarlierVersion);

        assertEquals(HIGHEST_HISTORIC_MIN_SECURITY_DEPOSIT, OfferRestrictions.getMaxSecurityDeposit(amount));
        assertFalse(OfferRestrictions.hasExcessiveSecurityDeposit(offer(amount, deposit, deposit)));
    }

    @Test
    void aSmallOfferCannotCarryMoreThanTheHighestMinimumOfAnEarlierVersion() {
        Coin amount = Restrictions.getMinTradeAmount();
        Coin aboveMax = HIGHEST_HISTORIC_MIN_SECURITY_DEPOSIT.add(Coin.SATOSHI);

        assertTrue(OfferRestrictions.hasExcessiveSecurityDeposit(offer(amount, aboveMax, MIN_SECURITY_DEPOSIT)));
        assertTrue(OfferRestrictions.hasExcessiveSecurityDeposit(offer(amount, MIN_SECURITY_DEPOSIT, aboveMax)));
    }

    // The tolerated minimum applies up to an offer amount of 0.012 BTC. Above, half of the amount is the maximum.
    @Test
    void halfOfTheAmountReplacesTheToleratedMinimumAboveItsDouble() {
        assertEquals(HIGHEST_HISTORIC_MIN_SECURITY_DEPOSIT,
                OfferRestrictions.getMaxSecurityDeposit(Coin.valueOf(1_200_000)));
        assertEquals(Coin.valueOf(600_001), OfferRestrictions.getMaxSecurityDeposit(Coin.valueOf(1_200_002)));
    }

    // A BSQ swap has no deposits
    @Test
    void aBsqSwapOfferIsNotChecked() {
        Offer offer = mock(Offer.class);
        when(offer.isBsqSwapOffer()).thenReturn(true);

        assertFalse(OfferRestrictions.hasExcessiveSecurityDeposit(offer));
    }

    private static Offer offer(Coin amount, Coin buyerSecurityDeposit, Coin sellerSecurityDeposit) {
        Offer offer = mock(Offer.class);
        when(offer.getAmount()).thenReturn(amount);
        when(offer.getBuyerSecurityDeposit()).thenReturn(buyerSecurityDeposit);
        when(offer.getSellerSecurityDeposit()).thenReturn(sellerSecurityDeposit);
        return offer;
    }
}
