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
import bisq.core.filter.DenyList;
import bisq.core.filter.Filter;
import bisq.core.filter.FilterManager;
import bisq.core.filter.FilterPolicyService;
import bisq.core.offer.bsq_swap.BsqSwapOfferPayload;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.user.Preferences;

import bisq.network.p2p.NodeAddress;

import bisq.common.crypto.ProofOfWork;
import bisq.common.crypto.ProofOfWorkService;

import org.bitcoinj.core.Coin;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The tests need a network on which the maker needs a Tor v3 address, so not regtest
public class OfferFilterServiceOfferBookAdmissionTest {
    private static final String OFFER_ID = "offerId";
    private static final NodeAddress V3_ADDRESS = new NodeAddress("a".repeat(56) + ".onion", 9999);
    private static final NodeAddress V2_ADDRESS = new NodeAddress("a".repeat(16) + ".onion", 9999);
    private static final Coin TRADE_LIMIT = Coin.valueOf(25_000_000);

    private FilterPolicyService filterPolicyService;
    private OfferFilterService service;

    @BeforeEach
    public void setUp() {
        // The network is a static of the JVM which another test class can have changed
        assertTrue(OfferRestrictions.requiresNodeAddressUpdate(), "The tests do not run on regtest");
        filterPolicyService = mock(FilterPolicyService.class);
        service = new OfferFilterService(null,
                mock(Preferences.class),
                filterPolicyService,
                mock(AccountAgeWitnessService.class));
    }

    @Test
    public void anOfferWhichPassesAllRulesIsAdmitted() {
        Offer offer = offer(V3_ADDRESS, false);

        assertTrue(service.isAdmittableToOfferBook(offer));
        // A Bisq v1 offer has no proof of work
        verify(filterPolicyService, never()).isProofOfWorkValid(offer);
    }

    @Test
    public void anOfferWithAPriceOutOfBoundsIsNotAdmitted() {
        Offer offer = offer(V3_ADDRESS, false);
        when(filterPolicyService.isPriceInBounds(offer)).thenReturn(false);

        assertFalse(service.isAdmittableToOfferBook(offer));
    }

    // The node of an honest maker does not place such an offer
    @Test
    public void anOfferWithAnAmountAboveTheTradeLimitOfItsPaymentMethodIsNotAdmitted() {
        Offer offer = offer(V3_ADDRESS, false);
        when(offer.getAmount()).thenReturn(TRADE_LIMIT.add(Coin.SATOSHI));

        assertFalse(service.isAdmittableToOfferBook(offer));
    }

    @Test
    public void aBsqSwapOfferWithAnAmountAboveTheTradeLimitIsNotAdmitted() {
        Offer offer = offer(V3_ADDRESS, true);
        when(filterPolicyService.isProofOfWorkValid(offer)).thenReturn(true);
        when(offer.getAmount()).thenReturn(TRADE_LIMIT.add(Coin.SATOSHI));

        assertFalse(service.isAdmittableToOfferBook(offer));
    }

    @Test
    public void anOfferWithABannedIdIsNotAdmitted() {
        Offer offer = offer(V3_ADDRESS, false);
        when(filterPolicyService.isOfferIdBanned(OFFER_ID)).thenReturn(true);

        assertFalse(service.isAdmittableToOfferBook(offer));
    }

    @Test
    public void anOfferOfABannedMakerIsNotAdmitted() {
        Offer offer = offer(V3_ADDRESS, false);
        when(filterPolicyService.isNodeAddressBanned(V3_ADDRESS)).thenReturn(true);

        assertFalse(service.isAdmittableToOfferBook(offer));
    }

    @Test
    public void anOfferOfAMakerWithoutATorV3AddressIsNotAdmitted() {
        assertFalse(service.isAdmittableToOfferBook(offer(V2_ADDRESS, false)));
    }

    // A host name with another character in the place of the dot is no onion address
    @Test
    public void anOfferOfAMakerWithoutTheDotOfATorV3AddressIsNotAdmitted() {
        NodeAddress noOnionAddress = new NodeAddress("a".repeat(56) + "xonion", 9999);

        assertFalse(service.isAdmittableToOfferBook(offer(noOnionAddress, false)));
    }

    @Test
    public void aBsqSwapOfferNeedsAValidProofOfWork() {
        Offer offer = offer(V3_ADDRESS, true);

        assertFalse(service.isAdmittableToOfferBook(offer));

        when(filterPolicyService.isProofOfWorkValid(offer)).thenReturn(true);
        assertTrue(service.isAdmittableToOfferBook(offer));
    }

    // The rule is applied to the offers of peers, so the check of the proof of work has to answer for any content
    @Test
    public void aBsqSwapOfferWithAProofOfWorkWhichCannotBeReadIsNotAdmitted() {
        Filter filter = mock(Filter.class);
        when(filter.getEnabledPowVersions()).thenReturn(List.of(1));
        when(filter.getPowDifficulty()).thenReturn(1.0);
        FilterManager filterManager = mock(FilterManager.class);
        when(filterManager.getFilter()).thenReturn(filter);
        when(filterManager.isPriceInBounds(any())).thenReturn(true);
        when(filterManager.getEnabledPowVersions()).thenCallRealMethod();
        when(filterManager.isProofOfWorkValid(any())).thenCallRealMethod();
        OfferFilterService service = new OfferFilterService(null,
                mock(Preferences.class),
                new FilterPolicyService(mock(DenyList.class), filterManager),
                mock(AccountAgeWitnessService.class));
        ProofOfWorkService proofOfWorkService = ProofOfWorkService.forVersion(1).orElseThrow();
        byte[] challenge = proofOfWorkService.getChallenge(OFFER_ID, V3_ADDRESS.toString());
        ProofOfWork proofOfWork = new ProofOfWork(new byte[0], 0, challenge, 1.0, 0, new byte[71], 1);
        BsqSwapOfferPayload payload = mock(BsqSwapOfferPayload.class);
        when(payload.getProofOfWork()).thenReturn(proofOfWork);
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn(OFFER_ID);
        when(offer.getMakerNodeAddress()).thenReturn(V3_ADDRESS);
        when(offer.getOwnerNodeAddress()).thenReturn(V3_ADDRESS);
        when(offer.isBsqSwapOffer()).thenReturn(true);
        when(offer.getBsqSwapOfferPayload()).thenReturn(Optional.of(payload));
        withAmountAtTradeLimit(offer);

        assertFalse(service.isAdmittableToOfferBook(offer));
    }

    private Offer offer(NodeAddress makerNodeAddress, boolean isBsqSwapOffer) {
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn(OFFER_ID);
        when(offer.getMakerNodeAddress()).thenReturn(makerNodeAddress);
        when(offer.isBsqSwapOffer()).thenReturn(isBsqSwapOffer);
        when(filterPolicyService.isPriceInBounds(offer)).thenReturn(true);
        withAmountAtTradeLimit(offer);
        return offer;
    }

    // The rule admits an amount which equals the trade limit. A mocked payment method keeps the test independent of
    // the trade limit of the DAO, which other tests set.
    private static void withAmountAtTradeLimit(Offer offer) {
        PaymentMethod paymentMethod = mock(PaymentMethod.class);
        when(paymentMethod.getMaxTradeLimitAsCoin(any())).thenReturn(TRADE_LIMIT);
        when(offer.getPaymentMethod()).thenReturn(paymentMethod);
        when(offer.getAmount()).thenReturn(TRADE_LIMIT);
    }
}
