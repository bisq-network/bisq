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

package bisq.apitest.config;

import bisq.cli.GrpcClient;
import bisq.cli.GrpcStubs;

import bisq.proto.grpc.OfferInfo;
import bisq.proto.grpc.TakeOfferRequest;
import bisq.proto.grpc.TradeInfo;

public final class TradeTestClient {
    private static final boolean LEGACY_BOB = Boolean.parseBoolean(System.getenv("E2E_LEGACY_BOB_TAKE_OFFER"));

    private TradeTestClient() {
    }

    public static TradeInfo takeOfferAsBob(GrpcClient bob, OfferInfo offer, String accountId, String feeCurrency, long amount) {
        String offerId = offer.getId();
        if (LEGACY_BOB) {
            return takeLegacyOffer(offerId, accountId, feeCurrency, amount);
        }
        return bob.takeOffer(offerId, bob.getOffer(offerId).getOfferPayloadHash(), accountId, feeCurrency, amount);
    }

    public static TradeInfo takeSwapOfferAsBob(GrpcClient bob, OfferInfo offer, long amount) {
        String offerId = offer.getId();
        if (LEGACY_BOB) {
            return takeLegacyOffer(offerId, "", "", amount);
        }
        String payloadHash = bob.getBsqSwapOffers(offer.getDirection()).stream()
                .filter(listed -> listed.getId().equals(offerId))
                .findFirst().orElseThrow().getOfferPayloadHash();
        return bob.takeBsqSwapOffer(offerId, payloadHash, amount);
    }

    // The test runner enables this only for a Bob release that predates TakeOfferByHash.
    @SuppressWarnings("deprecation")
    private static TradeInfo takeLegacyOffer(String offerId, String accountId, String feeCurrency, long amount) {
        var request = TakeOfferRequest.newBuilder()
                .setOfferId(offerId)
                .setPaymentAccountId(accountId)
                .setTakerFeeCurrencyCode(feeCurrency)
                .setAmount(amount)
                .build();
        var reply = LegacyBob.STUBS.tradesService.takeOffer(request);
        if (reply.hasTrade()) {
            return reply.getTrade();
        }
        throw new IllegalStateException(reply.getFailureReason().getDescription());
    }

    private static class LegacyBob {
        private static final GrpcStubs STUBS = new GrpcStubs(System.getProperty("apiHost.bob", "localhost"),
                Integer.parseInt(System.getProperty("apiPort.bob", "9999")),
                System.getProperty("apiPassword", "xyz"));
    }
}
