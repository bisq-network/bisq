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
package bisq.cli;

import bisq.proto.grpc.GetOfferReply;
import bisq.proto.grpc.GetOfferRequest;
import bisq.proto.grpc.OfferInfo;
import bisq.proto.grpc.OffersGrpc;
import bisq.proto.grpc.TakeOfferReply;
import bisq.proto.grpc.TakeOfferRequest;
import bisq.proto.grpc.TradeInfo;
import bisq.proto.grpc.TradesGrpc;

import io.grpc.Server;
import io.grpc.Status;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;

import java.net.InetAddress;
import java.net.InetSocketAddress;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// A take, and getoffer with a hash, name the offer by its ID and the payload hash of its listing, see
// docs/specifications/offer/offer-book-offer-id.md
class TakeOfferClientTest {
    private static final String OFFER_HASH = "0123456789abcdef".repeat(4);

    private final List<TakeOfferRequest> takesByPayloadHash = new ArrayList<>();
    private final List<TakeOfferRequest> takesById = new ArrayList<>();
    private final List<GetOfferRequest> offerLookups = new ArrayList<>();
    private final InetAddress loopbackAddress = InetAddress.getLoopbackAddress();
    private Server server;
    private GrpcClient client;

    @BeforeEach
    void startServer() throws IOException {
        server = NettyServerBuilder.forAddress(new InetSocketAddress(loopbackAddress, 0))
                .addService(new TradesGrpc.TradesImplBase() {
                    @Override
                    public void takeOfferByHash(TakeOfferRequest request,
                                                StreamObserver<TakeOfferReply> responseObserver) {
                        takesByPayloadHash.add(request);
                        responseObserver.onNext(TakeOfferReply.newBuilder()
                                .setTrade(TradeInfo.newBuilder().setTradeId(request.getOfferId()))
                                .build());
                        responseObserver.onCompleted();
                    }

                    @Override
                    public void takeOffer(TakeOfferRequest request, StreamObserver<TakeOfferReply> responseObserver) {
                        takesById.add(request);
                        responseObserver.onError(Status.FAILED_PRECONDITION.asRuntimeException());
                    }
                })
                .addService(new OffersGrpc.OffersImplBase() {
                    @Override
                    public void getOffer(GetOfferRequest request, StreamObserver<GetOfferReply> responseObserver) {
                        offerLookups.add(request);
                        // The daemon answers with the hash in lower case. A daemon of a version without payload
                        // hashes does not know the hash of the request and answers with an offer with the ID.
                        String hash = request.getId().startsWith("old")
                                ? ""
                                : request.getOfferPayloadHash().toLowerCase(Locale.ROOT);
                        responseObserver.onNext(GetOfferReply.newBuilder()
                                .setOffer(OfferInfo.newBuilder()
                                        .setId(request.getId())
                                        .setOfferPayloadHash(hash)
                                        .setIsBsqSwapOffer(request.getId().startsWith("swap"))
                                        .setDirection("BUY")
                                        .setPrice("10000")
                                        .setMinAmount(100_000)
                                        .setAmount(200_000)
                                        .setMinVolume("10")
                                        .setVolume("20")
                                        .setBaseCurrencyCode("BTC")
                                        .setCounterCurrencyCode("EUR"))
                                .build());
                        responseObserver.onCompleted();
                    }
                })
                .build()
                .start();
        client = new GrpcClient(loopbackAddress.getHostAddress(), server.getPort(), "password");
    }

    @AfterEach
    void stopServer() {
        server.shutdownNow();
    }

    @Test
    void aTakeSendsTheIdAndThePayloadHashOfTheOfferWithTheTakeByPayloadHash() {
        client.takeOffer("offerId", OFFER_HASH, "accountId", "BTC", 100_000);
        client.takeBsqSwapOffer("swapOfferId", OFFER_HASH, 200_000);

        assertTrue(takesById.isEmpty());
        assertEquals(List.of(TakeOfferRequest.newBuilder()
                        .setOfferId("offerId")
                        .setOfferPayloadHash(OFFER_HASH)
                        .setPaymentAccountId("accountId")
                        .setTakerFeeCurrencyCode("BTC")
                        .setAmount(100_000)
                        .build(),
                TakeOfferRequest.newBuilder()
                        .setOfferId("swapOfferId")
                        .setOfferPayloadHash(OFFER_HASH)
                        .setAmount(200_000)
                        .build()), takesByPayloadHash);
    }

    // The CLI looks up the offer of a take with the payload hash, to choose the protocol of the take
    @Test
    void theLookupOfTheOfferToTakeSendsThePayloadHash() {
        OfferInfo offer = client.getOffer("offerId", OFFER_HASH);

        assertEquals(List.of(GetOfferRequest.newBuilder().setId("offerId").setOfferPayloadHash(OFFER_HASH).build()),
                offerLookups);
        assertEquals(OFFER_HASH, offer.getOfferPayloadHash());
    }

    @Test
    void aLookupWithAnUpperCaseHashAcceptsTheAnswerWithTheLowerCaseHash() {
        OfferInfo offer = client.getOffer("offerId", OFFER_HASH.toUpperCase(Locale.ROOT));

        assertEquals(OFFER_HASH, offer.getOfferPayloadHash());
    }

    @Test
    void aLookupRefusesAnAnswerWithoutThePayloadHashOfTheRequest() {
        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> client.getOffer("oldDaemonOfferId", OFFER_HASH));

        assertTrue(refusal.getMessage().contains(OFFER_HASH), refusal.getMessage());
    }

    // The daemon refuses a lookup by an ID which several offers have, and names the payload hash as the remedy
    @Test
    void theGetofferCommandLooksTheOfferUpByItsIdAndThePayloadHash() {
        String output = runCli("getoffer", "--offer-id=offerId", "--offer-hash=" + OFFER_HASH);

        assertEquals(List.of(GetOfferRequest.newBuilder().setId("offerId").setOfferPayloadHash(OFFER_HASH).build()),
                offerLookups);
        assertTrue(output.contains(OFFER_HASH), output);
    }

    @Test
    void theGetofferCommandWithoutAPayloadHashLooksTheOfferUpByItsIdOnly() {
        String output = runCli("getoffer", "--offer-id=offerId");

        assertEquals(List.of(GetOfferRequest.newBuilder().setId("offerId").build()), offerLookups);
        assertTrue(output.contains("offerId"), output);
    }

    @Test
    void theTakeofferCommandTakesNothingIfTheDaemonIgnoresThePayloadHash() {
        assertThrows(IllegalStateException.class, () -> runCli("takeoffer", "--offer-id=oldDaemonOfferId",
                "--offer-hash=" + OFFER_HASH, "--payment-account-id=accountId"));

        assertTrue(takesByPayloadHash.isEmpty());
        assertTrue(takesById.isEmpty());
    }

    @Test
    void theTakeofferCommandTakesTheOfferOfTheIdAndThePayloadHash() {
        String output = runCli("takeoffer", "--offer-id=offerId", "--offer-hash=" + OFFER_HASH,
                "--payment-account-id=accountId", "--fee-currency=bsq", "--amount=0.001");

        assertEquals("trade offerId successfully taken", output.trim());
        assertEquals(List.of(GetOfferRequest.newBuilder().setId("offerId").setOfferPayloadHash(OFFER_HASH).build()),
                offerLookups);
        assertEquals(List.of(TakeOfferRequest.newBuilder()
                .setOfferId("offerId")
                .setOfferPayloadHash(OFFER_HASH)
                .setPaymentAccountId("accountId")
                .setTakerFeeCurrencyCode("bsq")
                .setAmount(100_000)
                .build()), takesByPayloadHash);
        assertTrue(takesById.isEmpty());
    }

    @Test
    void theTakeofferCommandTakesTheBsqSwapOfferOfTheIdAndThePayloadHash() {
        String output = runCli("takeoffer", "--offer-id=swapOfferId", "--offer-hash=" + OFFER_HASH,
                "--amount=0.002");

        assertEquals("trade swapOfferId successfully taken", output.trim());
        assertEquals(List.of(GetOfferRequest.newBuilder().setId("swapOfferId").setOfferPayloadHash(OFFER_HASH).build()),
                offerLookups);
        assertEquals(List.of(TakeOfferRequest.newBuilder()
                .setOfferId("swapOfferId")
                .setOfferPayloadHash(OFFER_HASH)
                .setAmount(200_000)
                .build()), takesByPayloadHash);
        assertTrue(takesById.isEmpty());
    }

    private String runCli(String... methodArgs) {
        List<String> args = new ArrayList<>(List.of("--password=password",
                "--host=" + loopbackAddress.getHostAddress(),
                "--port=" + server.getPort()));
        args.addAll(List.of(methodArgs));
        PrintStream stdout = System.out;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        System.setOut(new PrintStream(output, true, UTF_8));
        try {
            CliMain.run(args.toArray(new String[0]));
        } finally {
            System.setOut(stdout);
        }
        return output.toString(UTF_8);
    }
}
