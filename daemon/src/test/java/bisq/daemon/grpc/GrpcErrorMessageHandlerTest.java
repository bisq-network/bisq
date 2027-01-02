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

import bisq.core.locale.Res;

import bisq.proto.grpc.TakeOfferReply;

import protobuf.AvailabilityResult;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import org.slf4j.Logger;

import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import static bisq.proto.grpc.TradesGrpc.getTakeOfferByHashMethod;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class GrpcErrorMessageHandlerTest {
    // The handler reads an AvailabilityResult from any enum name in the text of a take offer error. A refusal of
    // the trade manager must not contain one, or an API client gets it as the reason, for example AVAILABLE.
    @ParameterizedTest
    @ValueSource(strings = {
            "takeOffer.failed.tradeTxFeeTooHigh",
            "takeOffer.failed.tradeTxFeeTooLow",
            "takeOffer.failed.disputeAgentNotAccepted",
            "offerbook.warning.offerWasAlreadyUsedInTrade",
            "popup.warning.tradingStopped",
            "popup.warning.mandatoryUpdate.trading",
            "popup.warning.newTradesPaused",
            "offerbook.warning.bsqSwapsStopped"
    })
    void aRefusalOfTheTradeManagerIsNoAvailabilityResult(String key) {
        Res.setup();
        String errorMessage = Res.get(key);
        @SuppressWarnings("unchecked")
        StreamObserver<Object> responseObserver = mock(StreamObserver.class);
        GrpcExceptionHandler exceptionHandler = mock(GrpcExceptionHandler.class);
        Logger log = mock(Logger.class);

        new GrpcErrorMessageHandler(getTakeOfferByHashMethod().getFullMethodName(), responseObserver, exceptionHandler, log)
                .handleErrorMessage(errorMessage);

        verify(responseObserver, never()).onNext(any());
        verify(exceptionHandler).handleErrorMessage(log, errorMessage, responseObserver);
    }

    // The texts with which the trade manager refuses a take when the maker has answered. The exception handler passes
    // on only the last line of a text, without a line break at its end. See
    // docs/specifications/offer/take-offer-preconditions.md.
    @ParameterizedTest
    @ValueSource(strings = {
            "offerbook.warning.offerWasAlreadyUsedInTrade",
            "takeOffer.failed.disputeAgentNotAccepted",
            "popup.warning.tradingStopped",
            "popup.warning.mandatoryUpdate.trading",
            "popup.warning.newTradesPaused",
            "offerbook.warning.bsqSwapsStopped"
    })
    @SuppressWarnings("unchecked")
    void aRefusalAfterTheAnswerOfTheMakerReachesTheClientWhole(String key) {
        Res.setup();
        String text = Res.get(key);
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);

        new GrpcErrorMessageHandler(getTakeOfferByHashMethod().getFullMethodName(),
                responseObserver,
                new GrpcExceptionHandler(),
                mock(Logger.class))
                .handleErrorMessage(text);

        ArgumentCaptor<StatusRuntimeException> error = ArgumentCaptor.forClass(StatusRuntimeException.class);
        verify(responseObserver).onError(error.capture());
        verify(responseObserver, never()).onNext(any());
        assertEquals(Status.Code.UNKNOWN, error.getValue().getStatus().getCode());
        assertEquals(text.replaceAll("(\\r?\\n)+$", "").toLowerCase(Locale.ROOT),
                error.getValue().getStatus().getDescription());
    }

    // The availability protocol reports a refusal of the maker with the description of the result, and some
    // descriptions contain the word "available". The client got such a refusal as the result AVAILABLE with the
    // description "Offer is available". Now it gets the description of the refusal, as for every other refusal of
    // the maker.
    @ParameterizedTest
    @EnumSource(value = bisq.core.offer.availability.AvailabilityResult.class,
            mode = EnumSource.Mode.EXCLUDE,
            names = "AVAILABLE")
    @SuppressWarnings("unchecked")
    void aRefusalOfTheMakerIsNotAnsweredAsAvailable(bisq.core.offer.availability.AvailabilityResult refusal) {
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);

        new GrpcErrorMessageHandler(getTakeOfferByHashMethod().getFullMethodName(),
                responseObserver,
                new GrpcExceptionHandler(),
                mock(Logger.class))
                .handleErrorMessage("An error occurred at task: ProcessOfferAvailabilityResponse\n" +
                        refusal.getDescription());

        ArgumentCaptor<StatusRuntimeException> error = ArgumentCaptor.forClass(StatusRuntimeException.class);
        verify(responseObserver).onError(error.capture());
        verify(responseObserver, never()).onNext(any());
        assertEquals(Status.Code.UNKNOWN, error.getValue().getStatus().getCode());
        assertEquals(refusal.getDescription().toLowerCase(Locale.ROOT),
                error.getValue().getStatus().getDescription());
    }

    // What an API client gets for a take whose maker fee transaction fails the check: an error with the name of the
    // result of the check. The exception handler lower-cases a text which it gets from an error message handler. See
    // docs/specifications/offer/take-offer-preconditions.md.
    @Test
    @SuppressWarnings("unchecked")
    void aFailedMakerFeeTransactionCheckIsAnsweredWithTheNameOfItsResult() {
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);

        new GrpcErrorMessageHandler(getTakeOfferByHashMethod().getFullMethodName(),
                responseObserver,
                new GrpcExceptionHandler(),
                mock(Logger.class))
                .handleErrorMessage("maker fee transaction of the offer failed the check: NACK_BTC_TX_NOT_FOUND");

        ArgumentCaptor<StatusRuntimeException> error = ArgumentCaptor.forClass(StatusRuntimeException.class);
        verify(responseObserver).onError(error.capture());
        verify(responseObserver, never()).onNext(any());
        assertEquals(Status.Code.UNKNOWN, error.getValue().getStatus().getCode());
        assertEquals("maker fee transaction of the offer failed the check: nack_btc_tx_not_found",
                error.getValue().getStatus().getDescription());
    }

    // A client compares the name of the result. In Turkish, a capital I is lower-cased to a dotless i.
    @Test
    @SuppressWarnings("unchecked")
    void theTextOfAnErrorIsLowerCasedTheSameInATurkishDefaultLocale() {
        Locale defaultLocale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);

            new GrpcErrorMessageHandler(getTakeOfferByHashMethod().getFullMethodName(),
                    responseObserver,
                    new GrpcExceptionHandler(),
                    mock(Logger.class))
                    .handleErrorMessage("maker fee transaction of the offer failed the check: " +
                            "NACK_UNKNOWN_FEE_RECEIVER");

            ArgumentCaptor<StatusRuntimeException> error = ArgumentCaptor.forClass(StatusRuntimeException.class);
            verify(responseObserver).onError(error.capture());
            assertEquals("maker fee transaction of the offer failed the check: nack_unknown_fee_receiver",
                    error.getValue().getStatus().getDescription());
        } finally {
            Locale.setDefault(defaultLocale);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void theAvailabilityResultOfATakeOfferErrorIsFoundAlsoInATurkishDefaultLocale() {
        Locale defaultLocale = Locale.getDefault();
        try {
            // In Turkish, the i of price becomes a dotted capital I when it is upper-cased
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);
            GrpcExceptionHandler exceptionHandler = mock(GrpcExceptionHandler.class);
            GrpcErrorMessageHandler errorMessageHandler = new GrpcErrorMessageHandler(
                    getTakeOfferByHashMethod().getFullMethodName(),
                    responseObserver,
                    exceptionHandler,
                    mock(Logger.class));

            errorMessageHandler.handleErrorMessage("offer availability check failed: price_out_of_tolerance");

            ArgumentCaptor<TakeOfferReply> reply = ArgumentCaptor.forClass(TakeOfferReply.class);
            verify(responseObserver).onNext(reply.capture());
            assertEquals(AvailabilityResult.PRICE_OUT_OF_TOLERANCE,
                    reply.getValue().getFailureReason().getAvailabilityResult());
            verifyNoInteractions(exceptionHandler);
        } finally {
            Locale.setDefault(defaultLocale);
        }
    }

    // The handler answers a call once. A failure which arrives after the answer does not reach the client, so
    // the log is the only place which shows it.
    @Test
    @SuppressWarnings("unchecked")
    void aFailureAfterTheAnswerOfTheCallIsLogged() {
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);
        Logger log = mock(Logger.class);
        GrpcErrorMessageHandler errorMessageHandler = new GrpcErrorMessageHandler(
                getTakeOfferByHashMethod().getFullMethodName(),
                responseObserver,
                new GrpcExceptionHandler(),
                log);
        IllegalStateException failureAfterTheAnswer = new IllegalStateException("after the answer");

        errorMessageHandler.handleException(new IllegalStateException("answered"));
        verify(responseObserver).onError(any());
        verify(log, never()).warn(anyString(), any(), any());
        errorMessageHandler.handleException(failureAfterTheAnswer);

        verify(responseObserver).onError(any());
        verify(log).warn(anyString(), eq(getTakeOfferByHashMethod().getFullMethodName()), same(failureAfterTheAnswer));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aFailureAfterTheCallWasAnsweredWithATradeDoesNotTouchTheObserver() {
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);
        Logger log = mock(Logger.class);
        GrpcErrorMessageHandler errorMessageHandler = new GrpcErrorMessageHandler(
                getTakeOfferByHashMethod().getFullMethodName(),
                responseObserver,
                new GrpcExceptionHandler(),
                log);
        IllegalStateException failureAfterTrade = new IllegalStateException("after trade reply");

        assertTrue(errorMessageHandler.markCallAnswered());
        errorMessageHandler.handleErrorMessage("offer availability check failed: OFFER_TAKEN");
        errorMessageHandler.handleException(failureAfterTrade);

        verifyNoInteractions(responseObserver);
        verify(log).warn(anyString(), eq(getTakeOfferByHashMethod().getFullMethodName()),
                eq("offer availability check failed: OFFER_TAKEN"));
        verify(log).warn(anyString(), eq(getTakeOfferByHashMethod().getFullMethodName()), same(failureAfterTrade));
    }

    // A trade which comes after the call was answered with an error gets no second answer
    @Test
    @SuppressWarnings("unchecked")
    void aTradeAfterTheCallWasAnsweredWithAnErrorMayNotAnswerAgain() {
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);
        GrpcErrorMessageHandler errorMessageHandler = new GrpcErrorMessageHandler(
                getTakeOfferByHashMethod().getFullMethodName(),
                responseObserver,
                new GrpcExceptionHandler(),
                mock(Logger.class));

        errorMessageHandler.handleErrorMessage("Timeout reached: Peer has not responded.");

        assertTrue(errorMessageHandler.isCallAnswered());
        assertFalse(errorMessageHandler.markCallAnswered());
    }
}
