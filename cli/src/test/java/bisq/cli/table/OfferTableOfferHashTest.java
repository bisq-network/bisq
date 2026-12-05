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
package bisq.cli.table;

import bisq.proto.grpc.OfferInfo;

import java.util.List;

import org.junit.jupiter.api.Test;

import static bisq.cli.table.builder.TableType.OFFER_TBL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;



import bisq.cli.table.builder.TableBuilder;

// A user takes an offer with the ID and the hash of the row of the offer
class OfferTableOfferHashTest {
    @Test
    void aRowOfAnOfferToTakeShowsThePayloadHashOfTheOfferBeforeItsId() {
        String offerHash = "0123456789abcdef".repeat(4);
        OfferInfo.Builder offer = OfferInfo.newBuilder()
                .setId("offerId")
                .setOfferPayloadHash(offerHash)
                .setDirection("BUY")
                .setPrice("10000")
                .setMinAmount(100_000)
                .setAmount(200_000)
                .setMinVolume("10")
                .setVolume("20");
        OfferInfo fiatOffer = offer.setBaseCurrencyCode("BTC").setCounterCurrencyCode("EUR").build();
        OfferInfo bsqSwapOffer = offer.setBaseCurrencyCode("BSQ").setCounterCurrencyCode("BTC")
                .setIsBsqSwapOffer(true)
                .build();

        for (OfferInfo offerInfo : List.of(fiatOffer, bsqSwapOffer)) {
            List<String> lines = new TableBuilder(OFFER_TBL, offerInfo).build().toString().lines().toList();
            assertTrue(lines.get(0).contains("Offer Hash"), lines.get(0));
            String[] columns = lines.get(1).trim().split("\\s+");
            assertEquals(offerHash, columns[columns.length - 2], lines.get(1));
            assertEquals("offerId", columns[columns.length - 1], lines.get(1));
        }
    }
}
