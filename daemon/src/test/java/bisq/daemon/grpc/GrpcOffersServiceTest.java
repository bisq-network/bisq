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

package bisq.daemon.grpc;

import bisq.core.api.CoreApi;
import bisq.core.api.exception.CannotTakeOfferException;
import bisq.core.api.exception.FailedPreconditionException;
import bisq.core.api.exception.NotFoundException;
import bisq.core.api.model.OfferInfo;
import bisq.core.offer.Offer;
import bisq.core.offer.OpenOffer;

import bisq.proto.grpc.GetBsqSwapOfferReply;
import bisq.proto.grpc.GetMyBsqSwapOfferReply;
import bisq.proto.grpc.GetMyOfferRequest;
import bisq.proto.grpc.GetOfferCategoryReply;
import bisq.proto.grpc.GetOfferCategoryReply.OfferCategory;
import bisq.proto.grpc.GetOfferCategoryRequest;
import bisq.proto.grpc.GetOfferReply;
import bisq.proto.grpc.GetOfferRequest;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import java.util.Optional;

import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import org.junit.jupiter.api.Test;

import static bisq.proto.grpc.GetOfferCategoryReply.OfferCategory.ALTCOIN;
import static bisq.proto.grpc.GetOfferCategoryReply.OfferCategory.BSQ_SWAP;
import static bisq.proto.grpc.GetOfferCategoryReply.OfferCategory.FIAT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GrpcOffersServiceTest {
    private static final String OFFER_PAYLOAD_HASH = "ab".repeat(32);

    // The core api has one lookup for the Bisq v1 offers and one for the BSQ swap offers, and the second one
    // refuses an offer which is no BSQ swap offer. getbsqswapoffer used the first one, so it returned a Bisq v1
    // offer with the requested ID as a BSQ swap offer.
    @Test
    void theLookupOfABsqSwapOfferDoesNotReturnABisqV1Offer() {
        CoreApi coreApi = mock(CoreApi.class);
        when(coreApi.getOffer("offerId")).thenReturn(mock(Offer.class));
        when(coreApi.getBsqSwapOffer("offerId"))
                .thenThrow(new CannotTakeOfferException("You can't take a non-BSQ offer ('%s')", "offerId"));
        @SuppressWarnings("unchecked")
        StreamObserver<GetBsqSwapOfferReply> responseObserver = mock(StreamObserver.class);
        GrpcOffersService service = new GrpcOffersService(coreApi, new GrpcExceptionHandler());

        assertThrows(StatusRuntimeException.class,
                () -> service.getBsqSwapOffer(GetOfferRequest.newBuilder().setId("offerId").build(),
                        responseObserver));

        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(responseObserver).onError(error.capture());
        verify(responseObserver, never()).onNext(any());
        Status status = ((StatusRuntimeException) error.getValue()).getStatus();
        assertEquals(Status.Code.UNKNOWN, status.getCode());
        assertEquals("You can't take a non-BSQ offer ('offerId')", status.getDescription());
        verify(coreApi, never()).getOffer(any());
    }

    // getoffer answers an offer of the user from the open offers of the node and not with the lookup for a take,
    // so it also returns an own offer which is deactivated or which the API does not present.
    @Test
    void theLookupOfAnOfferAnswersAnOfferOfTheUserWithoutTheLookupForATake() {
        CoreApi coreApi = mock(CoreApi.class);
        OpenOffer myOpenOffer = mock(OpenOffer.class);
        when(myOpenOffer.getOffer()).thenReturn(mock(Offer.class));
        when(coreApi.findMyOpenOffer("offerId")).thenReturn(Optional.of(myOpenOffer));
        bisq.proto.grpc.OfferInfo answer = bisq.proto.grpc.OfferInfo.newBuilder()
                .setId("offerId")
                .setIsMyOffer(true)
                .build();
        OfferInfo myOfferInfo = mock(OfferInfo.class);
        when(myOfferInfo.toProtoMessage()).thenReturn(answer);
        @SuppressWarnings("unchecked")
        StreamObserver<GetOfferReply> responseObserver = mock(StreamObserver.class);
        GrpcOffersService service = new GrpcOffersService(coreApi, new GrpcExceptionHandler());

        try (MockedStatic<OfferInfo> offerInfo = mockStatic(OfferInfo.class)) {
            offerInfo.when(() -> OfferInfo.toMyOfferInfo(myOpenOffer)).thenReturn(myOfferInfo);

            service.getOffer(GetOfferRequest.newBuilder().setId("offerId").build(), responseObserver);
        }

        verify(responseObserver).onNext(GetOfferReply.newBuilder().setOffer(answer).build());
        verify(responseObserver).onCompleted();
        verify(coreApi, never()).getOffer(any());
    }

    // An offer which is no offer of the user gets the answer of the lookup for a take
    @Test
    void theLookupOfAnOfferOfAnotherUserGetsTheAnswerOfTheLookupForATake() {
        CoreApi coreApi = mock(CoreApi.class);
        when(coreApi.findMyOpenOffer("offerId")).thenReturn(Optional.empty());
        when(coreApi.getOffer("offerId")).thenThrow(new NotFoundException("offer with id 'offerId' not found"));
        @SuppressWarnings("unchecked")
        StreamObserver<GetOfferReply> responseObserver = mock(StreamObserver.class);
        GrpcOffersService service = new GrpcOffersService(coreApi, new GrpcExceptionHandler());

        assertThrows(StatusRuntimeException.class,
                () -> service.getOffer(GetOfferRequest.newBuilder().setId("offerId").build(), responseObserver));

        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(responseObserver).onError(error.capture());
        verify(responseObserver, never()).onNext(any());
        Status status = ((StatusRuntimeException) error.getValue()).getStatus();
        assertEquals(Status.Code.NOT_FOUND, status.getCode());
        assertEquals("offer with id 'offerId' not found", status.getDescription());
    }

    // With the payload hash of a listing, getoffer answers with the offer which a take of the listing gets, also if
    // the user has an offer with the same ID
    @Test
    void theLookupOfAnOfferWithAPayloadHashAnswersTheOfferOfThatPayload() {
        CoreApi coreApi = mock(CoreApi.class);
        Offer offer = mock(Offer.class);
        when(coreApi.getOffer("offerId", OFFER_PAYLOAD_HASH)).thenReturn(offer);
        bisq.proto.grpc.OfferInfo answer = bisq.proto.grpc.OfferInfo.newBuilder()
                .setId("offerId")
                .setOfferPayloadHash(OFFER_PAYLOAD_HASH)
                .build();
        OfferInfo offerInfo = mock(OfferInfo.class);
        when(offerInfo.toProtoMessage()).thenReturn(answer);
        @SuppressWarnings("unchecked")
        StreamObserver<GetOfferReply> responseObserver = mock(StreamObserver.class);
        GrpcOffersService service = new GrpcOffersService(coreApi, new GrpcExceptionHandler());

        try (MockedStatic<OfferInfo> offerInfos = mockStatic(OfferInfo.class)) {
            offerInfos.when(() -> OfferInfo.toOfferInfo(offer)).thenReturn(offerInfo);

            service.getOffer(GetOfferRequest.newBuilder().setId("offerId").setOfferPayloadHash(OFFER_PAYLOAD_HASH).build(),
                    responseObserver);
        }

        verify(responseObserver).onNext(GetOfferReply.newBuilder().setOffer(answer).build());
        verify(responseObserver).onCompleted();
        verify(coreApi, never()).findMyOpenOffer(any());
        verify(coreApi, never()).getOffer(anyString());
    }

    @Test
    void theLookupOfAnOfferWithThePayloadHashOfNoOfferIsNotFound() {
        CoreApi coreApi = mock(CoreApi.class);
        when(coreApi.getOffer("offerId", OFFER_PAYLOAD_HASH)).thenThrow(new NotFoundException(
                "offer with id 'offerId' and payload hash '" + OFFER_PAYLOAD_HASH + "' not found"));
        @SuppressWarnings("unchecked")
        StreamObserver<GetOfferReply> responseObserver = mock(StreamObserver.class);
        GrpcOffersService service = new GrpcOffersService(coreApi, new GrpcExceptionHandler());

        assertThrows(StatusRuntimeException.class, () -> service.getOffer(
                GetOfferRequest.newBuilder().setId("offerId").setOfferPayloadHash(OFFER_PAYLOAD_HASH).build(),
                responseObserver));

        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(responseObserver).onError(error.capture());
        verify(responseObserver, never()).onNext(any());
        Status status = ((StatusRuntimeException) error.getValue()).getStatus();
        assertEquals(Status.Code.NOT_FOUND, status.getCode());
        verify(coreApi, never()).getOffer(anyString());
    }

    // A take of such an offer is refused with the status UNAVAILABLE, so the client can try again later
    @Test
    void theLookupOfAnOfferWithoutAMarketPriceWithAPayloadHashGetsTheAnswerOfATake() {
        CoreApi coreApi = coreApiOfANodeWithoutAMarketPrice();
        Offer offer = offerWithoutAPrice();
        when(coreApi.getOffer("offerId", OFFER_PAYLOAD_HASH)).thenReturn(offer);

        assertTheAnswerIsThatTheMarketPriceIsMissing(coreApi,
                GetOfferRequest.newBuilder().setId("offerId").setOfferPayloadHash(OFFER_PAYLOAD_HASH).build());
    }

    @Test
    void theLookupOfAnOfferWithoutAMarketPriceByItsIdGetsTheAnswerOfATake() {
        CoreApi coreApi = coreApiOfANodeWithoutAMarketPrice();
        Offer offer = offerWithoutAPrice();
        when(coreApi.findMyOpenOffer("offerId")).thenReturn(Optional.empty());
        when(coreApi.getOffer("offerId")).thenReturn(offer);

        assertTheAnswerIsThatTheMarketPriceIsMissing(coreApi, GetOfferRequest.newBuilder().setId("offerId").build());
    }

    private static CoreApi coreApiOfANodeWithoutAMarketPrice() {
        CoreApi coreApi = mock(CoreApi.class);
        doCallRealMethod().when(coreApi).verifyOfferHasPrice(any());
        return coreApi;
    }

    private static Offer offerWithoutAPrice() {
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn("offerId");
        when(offer.getPrice()).thenReturn(null);
        return offer;
    }

    private static void assertTheAnswerIsThatTheMarketPriceIsMissing(CoreApi coreApi, GetOfferRequest request) {
        @SuppressWarnings("unchecked")
        StreamObserver<GetOfferReply> responseObserver = mock(StreamObserver.class);
        GrpcOffersService service = new GrpcOffersService(coreApi, new GrpcExceptionHandler());

        assertThrows(StatusRuntimeException.class, () -> service.getOffer(request, responseObserver));

        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(responseObserver).onError(error.capture());
        verify(responseObserver, never()).onNext(any());
        Status status = ((StatusRuntimeException) error.getValue()).getStatus();
        assertEquals(Status.Code.UNAVAILABLE, status.getCode());
        assertEquals("no market price is available for offer with id 'offerId'", status.getDescription());
    }

    @Test
    void theLookupOfABsqSwapOfferWithAPayloadHashAnswersTheOfferOfThatPayload() {
        CoreApi coreApi = mock(CoreApi.class);
        Offer offer = mock(Offer.class);
        when(coreApi.getBsqSwapOffer("offerId", OFFER_PAYLOAD_HASH)).thenReturn(offer);
        bisq.proto.grpc.OfferInfo answer = bisq.proto.grpc.OfferInfo.newBuilder()
                .setId("offerId")
                .setOfferPayloadHash(OFFER_PAYLOAD_HASH)
                .setIsBsqSwapOffer(true)
                .build();
        OfferInfo offerInfo = mock(OfferInfo.class);
        when(offerInfo.toProtoMessage()).thenReturn(answer);
        @SuppressWarnings("unchecked")
        StreamObserver<GetBsqSwapOfferReply> responseObserver = mock(StreamObserver.class);
        GrpcOffersService service = new GrpcOffersService(coreApi, new GrpcExceptionHandler());

        try (MockedStatic<OfferInfo> offerInfos = mockStatic(OfferInfo.class)) {
            offerInfos.when(() -> OfferInfo.toOfferInfo(offer)).thenReturn(offerInfo);

            service.getBsqSwapOffer(
                    GetOfferRequest.newBuilder().setId("offerId").setOfferPayloadHash(OFFER_PAYLOAD_HASH).build(),
                    responseObserver);
        }

        verify(responseObserver).onNext(GetBsqSwapOfferReply.newBuilder().setBsqSwapOffer(answer).build());
        verify(responseObserver).onCompleted();
        verify(coreApi, never()).getBsqSwapOffer(anyString());
    }

    // The request for an own BSQ swap offer also returns an offer which the node does not publish, so its answer has
    // to say whether the offer is activated, as the list of the own BSQ swap offers does
    @Test
    void theLookupOfAnOwnBsqSwapOfferAnswersWithTheStateOfTheOpenOffer() {
        CoreApi coreApi = mock(CoreApi.class);
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn("offerId");
        OpenOffer myOpenOffer = mock(OpenOffer.class);
        when(coreApi.getMyBsqSwapOffer("offerId")).thenReturn(offer);
        when(coreApi.getMyOpenBsqSwapOffer("offerId")).thenReturn(myOpenOffer);
        bisq.proto.grpc.OfferInfo answer = bisq.proto.grpc.OfferInfo.newBuilder()
                .setId("offerId")
                .setIsBsqSwapOffer(true)
                .setIsMyOffer(true)
                .build();
        OfferInfo myOfferInfo = mock(OfferInfo.class);
        when(myOfferInfo.toProtoMessage()).thenReturn(answer);
        @SuppressWarnings("unchecked")
        StreamObserver<GetMyBsqSwapOfferReply> responseObserver = mock(StreamObserver.class);
        GrpcOffersService service = new GrpcOffersService(coreApi, new GrpcExceptionHandler());

        try (MockedStatic<OfferInfo> offerInfo = mockStatic(OfferInfo.class)) {
            offerInfo.when(() -> OfferInfo.toMyOfferInfo(myOpenOffer)).thenReturn(myOfferInfo);

            service.getMyBsqSwapOffer(GetMyOfferRequest.newBuilder().setId("offerId").build(), responseObserver);
        }

        verify(responseObserver).onNext(GetMyBsqSwapOfferReply.newBuilder().setBsqSwapOffer(answer).build());
        verify(responseObserver).onCompleted();
    }

    // getoffercategory classifies the offer which the lookup for a take finds, or an open offer of the user
    @Test
    void theCategoryOfAnOfferToTakeIsThatOfTheOfferOfTheLookupForATake() {
        CoreApi coreApi = mock(CoreApi.class);
        Offer fiatOffer = offer("BTC", "EUR", false);
        Offer altcoinOffer = offer("XMR", "BTC", false);
        Offer bsqSwapOffer = offer("BSQ", "BTC", true);
        when(coreApi.getOffer("fiatOfferId")).thenReturn(fiatOffer);
        when(coreApi.getOffer("altcoinOfferId")).thenReturn(altcoinOffer);
        when(coreApi.getOffer("bsqSwapOfferId")).thenReturn(bsqSwapOffer);
        GrpcOffersService service = new GrpcOffersService(coreApi, new GrpcExceptionHandler());

        assertEquals(FIAT, categoryOf(service, categoryRequest("fiatOfferId")));
        assertEquals(ALTCOIN, categoryOf(service, categoryRequest("altcoinOfferId")));
        assertEquals(BSQ_SWAP, categoryOf(service, categoryRequest("bsqSwapOfferId")));
        verify(coreApi, never()).getMyOffer(any());
    }

    @Test
    void theCategoryOfAnOfferOfTheUserIsThatOfItsOpenOffer() {
        CoreApi coreApi = mock(CoreApi.class);
        OpenOffer myOpenOffer = mock(OpenOffer.class);
        Offer bsqSwapOffer = offer("BSQ", "BTC", true);
        when(myOpenOffer.getOffer()).thenReturn(bsqSwapOffer);
        when(coreApi.getMyOffer("offerId")).thenReturn(myOpenOffer);
        GrpcOffersService service = new GrpcOffersService(coreApi, new GrpcExceptionHandler());

        assertEquals(BSQ_SWAP, categoryOf(service,
                GetOfferCategoryRequest.newBuilder().setId("offerId").setIsMyOffer(true).build()));
        verify(coreApi, never()).getOffer(any());
    }

    // takeoffer of the CLI asks for the category of the offer to take with its payload hash. The answer is for the
    // offer of the payload, and it needs no price, which an offer with a price relative to the market price has not
    // while the node has no recent market price.
    @Test
    void theCategoryOfAnOfferToTakeWithAPayloadHashIsThatOfTheOfferOfThePayload() {
        CoreApi coreApi = coreApiOfANodeWithoutAMarketPrice();
        when(coreApi.getOffer("offerId"))
                .thenThrow(new FailedPreconditionException("several offers have the id 'offerId'"));
        Offer fiatOfferWithoutAPrice = offer("BTC", "EUR", false);
        Offer bsqSwapOffer = offer("BSQ", "BTC", true);
        String fiatOfferHash = "11".repeat(32);
        String bsqSwapOfferHash = "22".repeat(32);
        when(coreApi.getOffer("offerId", fiatOfferHash)).thenReturn(fiatOfferWithoutAPrice);
        when(coreApi.getOffer("offerId", bsqSwapOfferHash)).thenReturn(bsqSwapOffer);
        GrpcOffersService service = new GrpcOffersService(coreApi, new GrpcExceptionHandler());

        assertEquals(FIAT, categoryOf(service, categoryRequest("offerId").toBuilder()
                .setOfferPayloadHash(fiatOfferHash)
                .build()));
        assertEquals(BSQ_SWAP, categoryOf(service, categoryRequest("offerId").toBuilder()
                .setOfferPayloadHash(bsqSwapOfferHash)
                .build()));
        verify(coreApi, never()).getOffer(anyString());
    }

    // A payload hash names an offer to take, and an offer of the user is looked up by its ID
    @Test
    void aRequestForTheCategoryOfAnOfferOfTheUserWithAPayloadHashIsRefused() {
        CoreApi coreApi = mock(CoreApi.class);
        @SuppressWarnings("unchecked")
        StreamObserver<GetOfferCategoryReply> responseObserver = mock(StreamObserver.class);
        GrpcOffersService service = new GrpcOffersService(coreApi, new GrpcExceptionHandler());

        assertThrows(StatusRuntimeException.class, () -> service.getOfferCategory(categoryRequest("offerId").toBuilder()
                        .setIsMyOffer(true)
                        .setOfferPayloadHash(OFFER_PAYLOAD_HASH)
                        .build(),
                responseObserver));

        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(responseObserver).onError(error.capture());
        verify(responseObserver, never()).onNext(any());
        Status status = ((StatusRuntimeException) error.getValue()).getStatus();
        assertEquals(Status.Code.INVALID_ARGUMENT, status.getCode());
        assertEquals("a request for an offer of the user names the offer by its id only", status.getDescription());
        verify(coreApi, never()).getMyOffer(any());
        verify(coreApi, never()).getOffer(any(), any());
    }

    private static Offer offer(String baseCurrencyCode, String counterCurrencyCode, boolean isBsqSwapOffer) {
        Offer offer = mock(Offer.class);
        when(offer.getBaseCurrencyCode()).thenReturn(baseCurrencyCode);
        when(offer.getCounterCurrencyCode()).thenReturn(counterCurrencyCode);
        when(offer.isBsqSwapOffer()).thenReturn(isBsqSwapOffer);
        return offer;
    }

    private static GetOfferCategoryRequest categoryRequest(String offerId) {
        return GetOfferCategoryRequest.newBuilder().setId(offerId).build();
    }

    private static OfferCategory categoryOf(GrpcOffersService service, GetOfferCategoryRequest request) {
        @SuppressWarnings("unchecked")
        StreamObserver<GetOfferCategoryReply> responseObserver = mock(StreamObserver.class);
        service.getOfferCategory(request, responseObserver);
        ArgumentCaptor<GetOfferCategoryReply> reply = ArgumentCaptor.forClass(GetOfferCategoryReply.class);
        verify(responseObserver).onNext(reply.capture());
        verify(responseObserver).onCompleted();
        return reply.getValue().getOfferCategory();
    }
}
