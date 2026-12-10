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

import bisq.core.account.witness.AccountAgeWitnessService;
import bisq.core.btc.wallet.Restrictions;
import bisq.core.filter.FilterPolicyService;
import bisq.core.user.Preferences;

import bisq.network.p2p.NodeAddress;

import bisq.common.app.Version;

import org.bitcoinj.core.Coin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The taker is told when the deposits of an offer are outside of the bounds, see
// docs/specifications/offer/security-deposit-bounds.md
public class OfferFilterServiceSecurityDepositTest {
    private static final Coin OFFER_AMOUNT = Coin.valueOf(10_000_000);
    private static final Coin MIN_SECURITY_DEPOSIT = Restrictions.getMinBuyerSecurityDepositAsCoin();
    private static final Coin MAX_SECURITY_DEPOSIT = OfferRestrictions.getMaxSecurityDeposit(OFFER_AMOUNT);

    private FilterPolicyService filterPolicyService;
    private OfferFilterService service;

    @BeforeEach
    public void setUp() {
        filterPolicyService = mock(FilterPolicyService.class);
        service = new OfferFilterService(null,
                mock(Preferences.class),
                filterPolicyService,
                mock(AccountAgeWitnessService.class)) {
            @Override
            public boolean isAnyPaymentAccountValidForOffer(Offer offer) {
                return true;
            }
        };
        // The check which follows the deposits in canTakeOffer. Its result shows that the deposits passed.
        when(filterPolicyService.requireUpdateToNewVersionForTrading()).thenReturn(true);
    }

    @Test
    public void depositsAtTheBoundsPass() {
        assertEquals(OfferFilterService.Result.REQUIRE_UPDATE_TO_NEW_VERSION,
                service.canTakeOffer(offer(MIN_SECURITY_DEPOSIT, MAX_SECURITY_DEPOSIT), false));
        assertEquals(OfferFilterService.Result.REQUIRE_UPDATE_TO_NEW_VERSION,
                service.canTakeOffer(offer(MAX_SECURITY_DEPOSIT, MIN_SECURITY_DEPOSIT), false));
    }

    @Test
    public void aDepositBelowTheMinimumIsNamed() {
        Coin belowMin = MIN_SECURITY_DEPOSIT.subtract(Coin.SATOSHI);

        assertEquals(OfferFilterService.Result.HAS_INVALID_SECURITY_DEPOSIT,
                service.canTakeOffer(offer(belowMin, MIN_SECURITY_DEPOSIT), false));
        assertEquals(OfferFilterService.Result.HAS_INVALID_SECURITY_DEPOSIT,
                service.canTakeOffer(offer(MIN_SECURITY_DEPOSIT, belowMin), false));
    }

    @Test
    public void aDepositAboveTheMaximumIsNamed() {
        Coin aboveMax = MAX_SECURITY_DEPOSIT.add(Coin.SATOSHI);

        assertEquals(OfferFilterService.Result.HAS_EXCESSIVE_SECURITY_DEPOSIT,
                service.canTakeOffer(offer(aboveMax, MIN_SECURITY_DEPOSIT), false));
        assertEquals(OfferFilterService.Result.HAS_EXCESSIVE_SECURITY_DEPOSIT,
                service.canTakeOffer(offer(MIN_SECURITY_DEPOSIT, aboveMax), false));
    }

    // The API user gets the same reason
    @Test
    public void theApiUserGetsTheSameReason() {
        Coin aboveMax = MAX_SECURITY_DEPOSIT.add(Coin.SATOSHI);

        assertEquals(OfferFilterService.Result.HAS_EXCESSIVE_SECURITY_DEPOSIT,
                service.canTakeOffer(offer(aboveMax, MIN_SECURITY_DEPOSIT), true));
    }

    private static Offer offer(Coin buyerSecurityDeposit, Coin sellerSecurityDeposit) {
        Offer offer = mock(Offer.class);
        when(offer.getMakerNodeAddress()).thenReturn(new NodeAddress("maker.onion:9999"));
        when(offer.getProtocolVersion()).thenReturn((long) Version.TRADE_PROTOCOL_VERSION);
        when(offer.getAmount()).thenReturn(OFFER_AMOUNT);
        when(offer.getBuyerSecurityDeposit()).thenReturn(buyerSecurityDeposit);
        when(offer.getSellerSecurityDeposit()).thenReturn(sellerSecurityDeposit);
        return offer;
    }
}
