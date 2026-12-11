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

package bisq.apitest.method.trade;

import bisq.apitest.dao.DaoTestUtils;
import bisq.cli.GrpcStubs;
import bisq.proto.grpc.GetVersionRequest;
import bisq.proto.grpc.OfferInfo;
import bisq.proto.grpc.TakeOfferRequest;
import bisq.proto.grpc.TradeInfo;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import lombok.extern.slf4j.Slf4j;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static bisq.apitest.config.ApiTestConfig.BTC;
import static bisq.apitest.config.ApiTestConfig.USD;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static protobuf.OfferDirection.BUY;

/**
 * Fresh-stack test: the daemon starts no take for a request which its client has ended while the
 * daemon checked the maker fee transaction of the offer. On regtest the daemon makes no check and
 * answers it as bypassed after one second, so a request with a shorter deadline has ended by then.
 * Alice is the taker so the assertion exercises the current daemon with a release-version Bob.
 * See docs/specifications/offer/take-offer-preconditions.md.
 */
@Slf4j
@Tag("freshstack")
public class TakeOfferWithEndedRequestTest extends DockerTradeTest {
    private static final long REQUEST_DEADLINE_MS = 500;
    // A take which starts after the check asks the maker and creates the trade within this time
    private static final long TAKE_START_MS = 5_000;

    @Test
    public void testTakeIsNotStartedForARequestWhichItsClientHasEnded() {
        ensureF2FAccounts("US");
        OfferInfo offer = DaoTestUtils.placeV1OfferWhenReady(() -> bobClient.createFixedPricedOffer(BUY.name(),
                USD, 1_250_000L, 1_250_000L, "50000",
                defaultBuyerSecurityDepositPct.get(),
                bobsF2F.getId(), BTC));
        chain.confirmTxAndAwaitWallet(bobClient, offer.getOfferFeePaymentTxId());
        awaitCond(() -> bobClient.getOffer(offer.getId()).getIsActivated(), "Bob's offer is activated");
        awaitCond(() -> aliceClient.getOffer(offer.getId()).getId().equals(offer.getId()), "Alice sees Bob's offer");
        chain.awaitDaoStateReady(aliceClient, "alice");
        String payloadHash = aliceClient.getOffer(offer.getId()).getOfferPayloadHash();

        GrpcStubs aliceStubs = aliceStubs();
        // The first call of a channel opens the connection, which can take longer than the deadline
        aliceStubs.versionService.getVersion(GetVersionRequest.newBuilder().build());
        TakeOfferRequest request = TakeOfferRequest.newBuilder()
                .setOfferId(offer.getId())
                .setOfferPayloadHash(payloadHash)
                .setPaymentAccountId(alicesF2F.getId())
                .setTakerFeeCurrencyCode(BTC)
                .setAmount(offer.getAmount())
                .build();

        StatusRuntimeException ended = assertThrows(StatusRuntimeException.class,
                () -> aliceStubs.tradesService.withDeadlineAfter(REQUEST_DEADLINE_MS, MILLISECONDS).takeOfferByHash(request));
        assertEquals(Status.Code.DEADLINE_EXCEEDED, ended.getStatus().getCode(), ended.getMessage());

        sleep(TAKE_START_MS);
        StatusRuntimeException noTrade = assertThrows(StatusRuntimeException.class,
                () -> aliceClient.getTrade(offer.getId()));
        assertEquals(Status.Code.NOT_FOUND, noTrade.getStatus().getCode(), noTrade.getMessage());

        // The offer was not used in a trade: a request whose client waits takes it
        TradeInfo trade = aliceClient.takeOffer(offer.getId(), payloadHash, alicesF2F.getId(), BTC, offer.getAmount());
        assertEquals(offer.getId(), trade.getTradeId());
    }

    private static GrpcStubs aliceStubs() {
        return new GrpcStubs(System.getProperty("apiHost.alice", "localhost"),
                Integer.parseInt(System.getProperty("apiPort.alice", "9998")),
                System.getProperty("apiPassword", "xyz"));
    }
}
