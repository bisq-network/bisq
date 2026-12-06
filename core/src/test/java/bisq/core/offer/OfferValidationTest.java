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
import bisq.core.provider.price.PriceFeedService;

import bisq.network.p2p.NodeAddress;

import bisq.common.crypto.ProofOfWork;
import bisq.common.crypto.PubKeyRing;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

public class OfferValidationTest {

    @Test
    public void bsqSwapOfferWithNonPositivePriceIsOutOfBoundsWithoutMarketPrice() {
        PriceFeedService priceFeedService = mock(PriceFeedService.class);

        Offer zeroPriceOffer = bsqSwapOffer(0L);
        Offer negativePriceOffer = bsqSwapOffer(-1L);
        Offer positivePriceOffer = bsqSwapOffer(100_000L);

        assertFalse(OfferValidation.isPriceInBounds(priceFeedService, zeroPriceOffer, 1.05));
        assertThrows(IllegalArgumentException.class,
                () -> OfferValidation.verifyPriceInBounds(priceFeedService, zeroPriceOffer, 1.05));

        assertFalse(OfferValidation.isPriceInBounds(priceFeedService, negativePriceOffer, 1.05));
        assertThrows(IllegalArgumentException.class,
                () -> OfferValidation.verifyPriceInBounds(priceFeedService, negativePriceOffer, 1.05));

        assertTrue(OfferValidation.isPriceInBounds(priceFeedService, positivePriceOffer, 1.05));
    }

    @Test
    public void fixedPriceFiatOfferWithNonPositivePriceIsOutOfBoundsWithoutMarketPrice() {
        PriceFeedService priceFeedService = mock(PriceFeedService.class);

        Offer zeroPriceOffer = fixedPriceFiatOffer(0L);
        Offer negativePriceOffer = fixedPriceFiatOffer(-100L);
        Offer positivePriceOffer = fixedPriceFiatOffer(100_000_00L);

        assertFalse(OfferValidation.isPriceInBounds(priceFeedService, zeroPriceOffer, 1.05));
        assertFalse(OfferValidation.isPriceInBounds(priceFeedService, negativePriceOffer, 1.05));
        assertTrue(OfferValidation.isPriceInBounds(priceFeedService, positivePriceOffer, 1.05));
    }

    private static Offer bsqSwapOffer(long price) {
        BsqSwapOfferPayload payload = new BsqSwapOfferPayload(
                "offerId",
                0L,
                new NodeAddress("a".repeat(56) + ".onion", 9999),
                mock(PubKeyRing.class),
                OfferDirection.SELL,
                price,
                1_000_000L,
                1_000_000L,
                mock(ProofOfWork.class),
                "1.10.13",
                4);
        return new Offer(payload);
    }

    private static Offer fixedPriceFiatOffer(long price) {
        OfferPayload payload = new OfferPayload(
                "offerId",
                0L,
                new NodeAddress("a".repeat(56) + ".onion", 9999),
                mock(PubKeyRing.class),
                OfferDirection.BUY,
                price,
                0.0,
                false,
                1_000_000L,
                1_000_000L,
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
        return new Offer(payload);
    }
}
