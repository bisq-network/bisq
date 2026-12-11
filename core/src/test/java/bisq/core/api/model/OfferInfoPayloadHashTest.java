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
package bisq.core.api.model;

import bisq.core.locale.Res;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferDirection;
import bisq.core.offer.bsq_swap.BsqSwapOfferPayload;

import bisq.network.p2p.NodeAddress;

import bisq.common.crypto.Hash;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.KeyStorage;
import bisq.common.crypto.ProofOfWork;
import bisq.common.util.Utilities;

import java.io.File;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

// A client takes an offer by its ID and the payload hash of its listing, see
// docs/specifications/offer/offer-book-offer-id.md
class OfferInfoPayloadHashTest {
    @TempDir
    File keyDir;

    @Test
    void theListingOfAnOfferCarriesThePayloadHashOfTheOffer() {
        Res.setBaseCurrencyCode("BTC");
        Res.setBaseCurrencyName("Bitcoin");
        KeyRing keyRing = new KeyRing(new KeyStorage(keyDir));
        ProofOfWork proofOfWork = new ProofOfWork(new byte[]{1}, 0, new byte[]{2}, 1.0, 0, new byte[]{3}, 1);
        BsqSwapOfferPayload payload = new BsqSwapOfferPayload("offerId", 0, new NodeAddress("maker.onion:9999"),
                keyRing.getPubKeyRing(), OfferDirection.BUY, 5000, 100_000, 100_000, proofOfWork, "1.10.13", 1);
        Offer offer = new Offer(payload);
        String payloadHash = Utilities.encodeToHex(Hash.getSha256Hash(payload.encodeCanonical()));

        bisq.proto.grpc.OfferInfo listing = OfferInfo.toOfferInfo(offer).toProtoMessage();

        assertEquals(64, payloadHash.length());
        assertEquals(payloadHash, listing.getOfferPayloadHash());
        assertEquals(payloadHash, OfferInfo.fromProto(listing).toProtoMessage().getOfferPayloadHash());
    }
}
