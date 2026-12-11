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

import bisq.core.offer.bisq_v1.OfferPayload;
import bisq.core.offer.bsq_swap.BsqSwapOfferPayload;
import bisq.core.payment.payload.PaymentMethod;

import bisq.network.p2p.NodeAddress;

import bisq.common.crypto.ProofOfWork;
import bisq.common.crypto.PubKeyRing;

import org.bitcoinj.core.Coin;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class OfferTest {

    @Test
    public void testHasNoRange() {
        OfferPayload payload = mock(OfferPayload.class);
        when(payload.getMinAmount()).thenReturn(1000L);
        when(payload.getAmount()).thenReturn(1000L);

        Offer offer = new Offer(payload);
        assertFalse(offer.isRange());
    }

    @Test
    public void testHasRange() {
        OfferPayload payload = mock(OfferPayload.class);
        when(payload.getMinAmount()).thenReturn(1000L);
        when(payload.getAmount()).thenReturn(2000L);

        Offer offer = new Offer(payload);
        assertTrue(offer.isRange());
    }

    @Test
    public void getVolumeByAmountReturnsNullOnOverflowOrNonPositiveAmount() {
        BsqSwapOfferPayload bsqPayload = new BsqSwapOfferPayload(
                "offerId",
                0L,
                new NodeAddress("a".repeat(56) + ".onion", 9999),
                mock(PubKeyRing.class),
                OfferDirection.SELL,
                1L,
                Long.MAX_VALUE,
                Long.MAX_VALUE,
                mock(ProofOfWork.class),
                "1.10.13",
                4);
        Offer bsqOffer = new Offer(bsqPayload);

        assertNull(bsqOffer.getVolumeByAmount(Coin.valueOf(Long.MAX_VALUE)));
        assertNull(bsqOffer.getMinVolume());
        assertNull(bsqOffer.getVolumeByAmount(Coin.ZERO));
        assertNull(bsqOffer.getVolumeByAmount(Coin.valueOf(-1)));

        OfferPayload fiatPayload = new OfferPayload(
                "offerId",
                0L,
                new NodeAddress("a".repeat(56) + ".onion", 9999),
                mock(PubKeyRing.class),
                OfferDirection.BUY,
                Long.MAX_VALUE,
                0.0,
                false,
                200_000_000L,
                200_000_000L,
                "BTC",
                "USD",
                null,
                null,
                PaymentMethod.SEPA_ID,
                "",
                null,
                null,
                null,
                null,
                null,
                "1.10.13",
                0L,
                0L,
                0L,
                false,
                0L,
                0L,
                0L,
                0L,
                false,
                false,
                0L,
                0L,
                false,
                null,
                null,
                4);
        Offer fiatOffer = new Offer(fiatPayload);

        assertNull(fiatOffer.getVolumeByAmount(Coin.valueOf(Long.MAX_VALUE)));
        assertNull(fiatOffer.getMinVolume());
        assertNull(fiatOffer.getVolumeByAmount(Coin.ZERO));
        assertNull(fiatOffer.getVolumeByAmount(Coin.valueOf(-1)));
    }
}
