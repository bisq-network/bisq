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
import bisq.core.api.exception.FailedPreconditionException;
import bisq.core.api.exception.NotAvailableException;
import bisq.core.locale.Res;
import bisq.core.offer.Offer;
import bisq.core.trade.bisq_v1.TradeResultHandler;
import bisq.core.trade.model.TradeModel;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;

import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.handlers.ExceptionHandler;

import bisq.proto.grpc.TakeOfferReply;
import bisq.proto.grpc.TakeOfferRequest;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;

import org.bitcoinj.core.Coin;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import org.slf4j.LoggerFactory;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GrpcTradesServiceTest {
    // At a fee rate of 1 sat/vbyte the trade tx fee of an API taker is below 424 sat, and the core api refuses it
    // before it returns. The call gets one answer, with the reason, and the service does not throw.
    @Test
    void refusalBeforeTheCoreApiReturnsAnswersTheCallOnce() {
        Res.setup();
        String refusal = Res.get("takeOffer.failed.tradeTxFeeTooLow");
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn("offerId");
        when(offer.getAmount()).thenReturn(Coin.valueOf(100_000));
        CoreApi coreApi = mock(CoreApi.class);
        when(coreApi.getOffer("offerId")).thenReturn(offer);
        doAnswer(invocation -> {
            invocation.<ErrorMessageHandler>getArgument(6).handleErrorMessage(refusal);
            return null;
        }).when(coreApi).takeOffer(anyString(), anyString(), anyString(), anyLong(), any(), any(), any(), any());
        @SuppressWarnings("unchecked")
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);
        GrpcTradesService service = new GrpcTradesService(coreApi, new GrpcExceptionHandler());

        assertDoesNotThrow(() -> service.takeOffer(TakeOfferRequest.newBuilder().setOfferId("offerId").build(),
                responseObserver));

        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(responseObserver).onError(error.capture());
        verify(responseObserver, never()).onNext(any());
        verify(responseObserver, never()).onCompleted();
        String description = ((StatusRuntimeException) error.getValue()).getStatus().getDescription();
        assertTrue(description.contains("below the range that makers accept"), description);
    }

    // The core api reports most refusals after the gRPC method has returned, for example when the maker does not
    // answer. Its callers continue after the report, as with the handler of the desktop: the handler answers the
    // call once and does not throw.
    @Test
    void refusalAfterTheCoreApiHasReturnedAnswersTheCallOnceAndDoesNotThrow() {
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn("offerId");
        when(offer.getAmount()).thenReturn(Coin.valueOf(100_000));
        CoreApi coreApi = mock(CoreApi.class);
        when(coreApi.getOffer("offerId")).thenReturn(offer);
        @SuppressWarnings("unchecked")
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);
        GrpcTradesService service = new GrpcTradesService(coreApi, new GrpcExceptionHandler());
        service.takeOffer(TakeOfferRequest.newBuilder().setOfferId("offerId").build(), responseObserver);
        ArgumentCaptor<ErrorMessageHandler> errorMessageHandler = ArgumentCaptor.forClass(ErrorMessageHandler.class);
        verify(coreApi).takeOffer(anyString(), anyString(), anyString(), anyLong(), any(), any(),
                errorMessageHandler.capture(), any());
        verify(responseObserver, never()).onError(any());

        ErrorMessageHandler handler = errorMessageHandler.getValue();
        assertDoesNotThrow(() -> handler.handleErrorMessage("Timeout reached: Peer has not responded."));
        assertDoesNotThrow(() -> handler.handleErrorMessage("A second report"));

        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(responseObserver, times(1)).onError(error.capture());
        verify(responseObserver, never()).onNext(any());
        verify(responseObserver, never()).onCompleted();
        assertEquals("timeout reached: peer has not responded.",
                ((StatusRuntimeException) error.getValue()).getStatus().getDescription());
    }

    // The core api verifies a take again when the maker fee transaction of the offer was checked, which is after
    // the gRPC method has returned. A refusal at that time is answered as the same refusal of the gRPC method:
    // with the status and the description of its exception. The call is answered once.
    @Test
    void refusalWithAnExceptionAfterTheCoreApiHasReturnedIsAnsweredWithTheStatusOfTheException() {
        @SuppressWarnings("unchecked")
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);
        TakeCall call = takeCall(responseObserver);
        verify(responseObserver, never()).onError(any());

        assertDoesNotThrow(() -> call.exceptionHandler.handleException(
                new FailedPreconditionException("wallet is locked")));
        assertDoesNotThrow(() -> call.exceptionHandler.handleException(new NotAvailableException("a second report")));
        assertDoesNotThrow(() -> call.errorMessageHandler.handleErrorMessage("A third report"));

        Status status = statusOfTheOnlyAnswer(responseObserver);
        assertEquals(Status.Code.FAILED_PRECONDITION, status.getCode());
        assertEquals("wallet is locked", status.getDescription());
        assertFalse(call.isClientWaiting.getAsBoolean());
    }

    // The message of an exception which the core api does not raise as an answer for the client stays on the server
    @Test
    void anUnexpectedExceptionAfterTheCoreApiHasReturnedIsAnsweredWithoutItsMessage() {
        @SuppressWarnings("unchecked")
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);
        TakeCall call = takeCall(responseObserver);

        assertDoesNotThrow(() -> call.exceptionHandler.handleException(new NullPointerException("internal detail")));

        Status status = statusOfTheOnlyAnswer(responseObserver);
        assertEquals(Status.Code.UNKNOWN, status.getCode());
        assertEquals("unexpected error on server", status.getDescription());
    }

    // The same refusal while the gRPC method runs
    @Test
    void refusalWithAnExceptionBeforeTheCoreApiReturnsIsAnsweredWithTheStatusOfTheException() {
        @SuppressWarnings("unchecked")
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);
        CoreApi coreApi = coreApiWithOffer();
        doThrow(new FailedPreconditionException("wallet is locked")).when(coreApi)
                .takeOffer(anyString(), anyString(), anyString(), anyLong(), any(), any(), any(), any());
        GrpcTradesService service = new GrpcTradesService(coreApi, new GrpcExceptionHandler());

        assertDoesNotThrow(() -> service.takeOffer(TakeOfferRequest.newBuilder().setOfferId("offerId").build(),
                responseObserver));

        Status status = statusOfTheOnlyAnswer(responseObserver);
        assertEquals(Status.Code.FAILED_PRECONDITION, status.getCode());
        assertEquals("wallet is locked", status.getDescription());
    }

    // The core api can have passed its handlers on before it throws. What they report later gets no second answer,
    // and the request has no client which waits for a trade any more.
    @Test
    void aCallWhichWasAnsweredForAnExceptionOfTheCoreApiGetsNoSecondAnswer() {
        @SuppressWarnings("unchecked")
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);
        CoreApi coreApi = coreApiWithOffer();
        TakeCall call = new TakeCall();
        doAnswer(invocation -> {
            call.isClientWaiting = invocation.getArgument(4);
            call.errorMessageHandler = invocation.getArgument(6);
            call.exceptionHandler = invocation.getArgument(7);
            throw new NotAvailableException("wallet is not yet available");
        }).when(coreApi).takeOffer(anyString(), anyString(), anyString(), anyLong(), any(), any(), any(), any());
        GrpcTradesService service = new GrpcTradesService(coreApi, new GrpcExceptionHandler());
        service.takeOffer(TakeOfferRequest.newBuilder().setOfferId("offerId").build(), responseObserver);

        assertFalse(call.isClientWaiting.getAsBoolean());
        assertDoesNotThrow(() -> call.errorMessageHandler.handleErrorMessage("A second report"));
        assertDoesNotThrow(() -> call.exceptionHandler.handleException(new IllegalStateException("A third report")));

        Status status = statusOfTheOnlyAnswer(responseObserver);
        assertEquals(Status.Code.UNAVAILABLE, status.getCode());
        assertEquals("wallet is not yet available", status.getDescription());
    }

    // The core api does not start a take whose client has ended the call while the maker fee transaction of the
    // offer was checked. The observer which the gRPC server passes knows whether the call is cancelled.
    @Test
    void theCoreApiLearnsWhenTheClientHasEndedTheCall() {
        @SuppressWarnings("unchecked")
        ServerCallStreamObserver<TakeOfferReply> responseObserver = mock(ServerCallStreamObserver.class);

        BooleanSupplier isClientWaiting = takeCall(responseObserver).isClientWaiting;

        assertTrue(isClientWaiting.getAsBoolean());
        when(responseObserver.isCancelled()).thenReturn(true);
        assertFalse(isClientWaiting.getAsBoolean());
    }

    @Test
    void aCallWithAnotherObserverCountsAsOpen() {
        @SuppressWarnings("unchecked")
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);

        assertTrue(takeCall(responseObserver).isClientWaiting.getAsBoolean());
    }

    // A request which was answered with an error has no client which waits for a trade
    @Test
    void aCallWhichWasAnsweredWithAnErrorHasNoWaitingClient() {
        @SuppressWarnings("unchecked")
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);
        TakeCall call = takeCall(responseObserver);
        assertTrue(call.isClientWaiting.getAsBoolean());

        call.errorMessageHandler.handleErrorMessage("Timeout reached: Peer has not responded.");

        assertFalse(call.isClientWaiting.getAsBoolean());
    }

    // The core api can report a trade after it has reported a failure, which the call was answered with. The client
    // does not get the trade, and the log shows it. For the take of a Bisq v1 offer and of a BSQ swap offer.
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aTradeAfterTheCallWasAnsweredWithAnErrorIsOnlyLogged(boolean isBsqSwapOffer) {
        @SuppressWarnings("unchecked")
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);
        TakeHandlers take = takeHandlers(isBsqSwapOffer, responseObserver);

        List<String> warnings = warningsOfTheTake(() -> {
            take.errorMessageHandler.handleErrorMessage("Timeout reached: Peer has not responded.");
            take.tradeResultHandler.accept(trade(isBsqSwapOffer));
        });

        assertEquals("timeout reached: peer has not responded.",
                statusOfTheOnlyAnswer(responseObserver).getDescription());
        assertTrue(warnings.stream().anyMatch(warning -> warning.contains("tradeId")), warnings::toString);
    }

    // A failure which the core api reports after the trade, which the call was answered with, does not reach the
    // client. The log shows it.
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aFailureAfterTheCallWasAnsweredWithATradeIsOnlyLogged(boolean isBsqSwapOffer) {
        @SuppressWarnings("unchecked")
        StreamObserver<TakeOfferReply> responseObserver = mock(StreamObserver.class);
        TakeHandlers take = takeHandlers(isBsqSwapOffer, responseObserver);

        List<String> warnings = warningsOfTheTake(() -> {
            take.tradeResultHandler.accept(trade(isBsqSwapOffer));
            take.errorMessageHandler.handleErrorMessage("A failure after the trade");
        });

        verify(responseObserver).onNext(TakeOfferReply.getDefaultInstance());
        verify(responseObserver).onCompleted();
        verify(responseObserver, never()).onError(any());
        assertTrue(warnings.stream().anyMatch(warning -> warning.contains("A failure after the trade")),
                warnings::toString);
    }

    // What the gRPC method has passed to the core api for a take
    private static final class TakeCall {
        private BooleanSupplier isClientWaiting;
        private ErrorMessageHandler errorMessageHandler;
        private ExceptionHandler exceptionHandler;
    }

    private static TakeCall takeCall(StreamObserver<TakeOfferReply> responseObserver) {
        CoreApi coreApi = coreApiWithOffer();
        GrpcTradesService service = new GrpcTradesService(coreApi, new GrpcExceptionHandler());

        service.takeOffer(TakeOfferRequest.newBuilder().setOfferId("offerId").build(), responseObserver);

        ArgumentCaptor<BooleanSupplier> isClientWaiting = ArgumentCaptor.forClass(BooleanSupplier.class);
        ArgumentCaptor<ErrorMessageHandler> errorMessageHandler = ArgumentCaptor.forClass(ErrorMessageHandler.class);
        ArgumentCaptor<ExceptionHandler> exceptionHandler = ArgumentCaptor.forClass(ExceptionHandler.class);
        verify(coreApi).takeOffer(anyString(), anyString(), anyString(), anyLong(), isClientWaiting.capture(), any(),
                errorMessageHandler.capture(), exceptionHandler.capture());
        TakeCall call = new TakeCall();
        call.isClientWaiting = isClientWaiting.getValue();
        call.errorMessageHandler = errorMessageHandler.getValue();
        call.exceptionHandler = exceptionHandler.getValue();
        return call;
    }

    // The handlers of a take which the gRPC method has passed to the core api, for a Bisq v1 or a BSQ swap offer
    private static final class TakeHandlers {
        private Consumer<TradeModel> tradeResultHandler;
        private ErrorMessageHandler errorMessageHandler;
    }

    private static TakeHandlers takeHandlers(boolean isBsqSwapOffer,
                                             StreamObserver<TakeOfferReply> responseObserver) {
        CoreApi coreApi = coreApiWithOffer();
        Offer offer = coreApi.getOffer("offerId");
        when(offer.isBsqSwapOffer()).thenReturn(isBsqSwapOffer);
        TakeHandlers take = new TakeHandlers();
        doAnswer(invocation -> {
            TradeResultHandler<BsqSwapTrade> tradeResultHandler = invocation.getArgument(2);
            take.tradeResultHandler = trade -> tradeResultHandler.handleResult((BsqSwapTrade) trade);
            take.errorMessageHandler = invocation.getArgument(3);
            return null;
        }).when(coreApi).takeBsqSwapOffer(anyString(), anyLong(), any(), any());
        doAnswer(invocation -> {
            Consumer<Trade> tradeResultHandler = invocation.getArgument(5);
            take.tradeResultHandler = trade -> tradeResultHandler.accept((Trade) trade);
            take.errorMessageHandler = invocation.getArgument(6);
            return null;
        }).when(coreApi).takeOffer(anyString(), anyString(), anyString(), anyLong(), any(), any(), any(), any());
        GrpcTradesService service = spy(new GrpcTradesService(coreApi, new GrpcExceptionHandler()));
        // The reply is built from the details of the trade, which a mock of a trade does not have
        doReturn(TakeOfferReply.getDefaultInstance()).when(service).buildTakeOfferReply(any());

        service.takeOffer(TakeOfferRequest.newBuilder().setOfferId("offerId").build(), responseObserver);

        assertTrue(take.tradeResultHandler != null && take.errorMessageHandler != null);
        verify(responseObserver, never()).onError(any());
        return take;
    }

    private static TradeModel trade(boolean isBsqSwapOffer) {
        TradeModel trade = isBsqSwapOffer ? mock(BsqSwapTrade.class) : mock(Trade.class);
        when(trade.getId()).thenReturn("tradeId");
        return trade;
    }

    // The warnings which the service logs while the action runs
    private static List<String> warningsOfTheTake(Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(GrpcTradesService.class);
        Level level = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.WARN);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(level);
        }
        return appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.toList());
    }

    private static CoreApi coreApiWithOffer() {
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn("offerId");
        when(offer.getAmount()).thenReturn(Coin.valueOf(100_000));
        CoreApi coreApi = mock(CoreApi.class);
        when(coreApi.getOffer("offerId")).thenReturn(offer);
        return coreApi;
    }

    private static Status statusOfTheOnlyAnswer(StreamObserver<TakeOfferReply> responseObserver) {
        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(responseObserver, times(1)).onError(error.capture());
        verify(responseObserver, never()).onNext(any());
        verify(responseObserver, never()).onCompleted();
        return ((StatusRuntimeException) error.getValue()).getStatus();
    }
}
