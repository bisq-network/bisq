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

import bisq.proto.grpc.GetOfferCategoryReply;
import bisq.proto.grpc.GetOfferCategoryRequest;
import bisq.proto.grpc.GetOfferReply;
import bisq.proto.grpc.GetOfferRequest;
import bisq.proto.grpc.OfferInfo;
import bisq.proto.grpc.OffersGrpc;
import bisq.proto.grpc.TakeOfferReply;
import bisq.proto.grpc.TakeOfferRequest;
import bisq.proto.grpc.TradeInfo;
import bisq.proto.grpc.TradesGrpc;

import io.grpc.Server;
import io.grpc.ServerServiceDefinition;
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

import static bisq.proto.grpc.GetOfferCategoryReply.OfferCategory.BSQ_SWAP;
import static bisq.proto.grpc.GetOfferCategoryReply.OfferCategory.FIAT;
import static io.grpc.stub.ServerCalls.asyncUnaryCall;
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
    private final List<GetOfferCategoryRequest> categoryLookups = new ArrayList<>();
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
                        // The daemon answers an operation which it does not support with UNIMPLEMENTED
                        if (request.getOfferId().startsWith("unsupported")) {
                            responseObserver.onError(Status.UNIMPLEMENTED.withDescription("not supported")
                                    .asRuntimeException());
                            return;
                        }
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
                    public void getOfferCategory(GetOfferCategoryRequest request,
                                                 StreamObserver<GetOfferCategoryReply> responseObserver) {
                        categoryLookups.add(request);
                        responseObserver.onNext(GetOfferCategoryReply.newBuilder()
                                .setOfferCategory(request.getId().startsWith("swap") ? BSQ_SWAP : FIAT)
                                .build());
                        responseObserver.onCompleted();
                    }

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

    @Test
    void aLookupOfAnOfferWithAPayloadHashSendsThePayloadHash() {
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

    // A daemon of an earlier version ignores the payload hash of the lookup of the category and answers for an
    // offer with the ID. It does not have the take by payload hash.
    @Test
    void theTakeofferCommandTakesNothingFromADaemonWithoutTheTakeByPayloadHash() throws IOException {
        restartAsEarlierDaemon();

        RuntimeException refusal = assertThrows(RuntimeException.class, () -> runCli("takeoffer",
                "--offer-id=offerId", "--offer-hash=" + OFFER_HASH, "--payment-account-id=accountId"));

        assertTrue(refusal.getMessage().endsWith(", the daemon may be older than the CLI"), refusal.getMessage());
        assertEquals(List.of(categoryLookup("offerId")), categoryLookups);
        assertTrue(takesById.isEmpty());
    }

    @Test
    void theTakeofferCommandKeepsTheTextOfAnOperationWhichTheDaemonDoesNotSupport() {
        RuntimeException refusal = assertThrows(RuntimeException.class, () -> runCli("takeoffer",
                "--offer-id=unsupportedOfferId", "--offer-hash=" + OFFER_HASH, "--payment-account-id=accountId"));

        assertEquals("not supported", refusal.getMessage());
    }

    @Test
    void theTakeofferCommandTakesTheOfferOfTheIdAndThePayloadHash() {
        String output = runCli("takeoffer", "--offer-id=offerId", "--offer-hash=" + OFFER_HASH,
                "--payment-account-id=accountId", "--fee-currency=bsq", "--amount=0.001");

        assertEquals("trade offerId successfully taken", output.trim());
        assertEquals(List.of(categoryLookup("offerId")), categoryLookups);
        assertTrue(offerLookups.isEmpty());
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
        assertEquals(List.of(categoryLookup("swapOfferId")), categoryLookups);
        assertTrue(offerLookups.isEmpty());
        assertEquals(List.of(TakeOfferRequest.newBuilder()
                .setOfferId("swapOfferId")
                .setOfferPayloadHash(OFFER_HASH)
                .setAmount(200_000)
                .build()), takesByPayloadHash);
        assertTrue(takesById.isEmpty());
    }

    // takeoffer asks for the category of the offer to choose the options of the take. The lookup of the category
    // needs no price of the offer, and it does not count against the limit of getoffer calls.
    private static GetOfferCategoryRequest categoryLookup(String offerId) {
        return GetOfferCategoryRequest.newBuilder().setId(offerId).setOfferPayloadHash(OFFER_HASH).build();
    }

    // A daemon of an earlier version has the take by the ID and not the take by payload hash. Its gRPC library
    // answers a method which the daemon does not have with UNIMPLEMENTED and "Method not found".
    private void restartAsEarlierDaemon() throws IOException {
        ServerServiceDefinition offers = server.getServices().stream()
                .filter(service -> service.getServiceDescriptor().getName().equals(OffersGrpc.SERVICE_NAME))
                .findFirst()
                .orElseThrow();
        ServerServiceDefinition trades = ServerServiceDefinition.builder(TradesGrpc.SERVICE_NAME)
                .addMethod(TradesGrpc.getTakeOfferMethod(), asyncUnaryCall((request, responseObserver) -> {
                    takesById.add(request);
                    responseObserver.onNext(TakeOfferReply.newBuilder()
                            .setTrade(TradeInfo.newBuilder().setTradeId(request.getOfferId()))
                            .build());
                    responseObserver.onCompleted();
                }))
                .build();
        server.shutdownNow();
        server = NettyServerBuilder.forAddress(new InetSocketAddress(loopbackAddress, 0))
                .addService(offers)
                .addService(trades)
                .build()
                .start();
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
