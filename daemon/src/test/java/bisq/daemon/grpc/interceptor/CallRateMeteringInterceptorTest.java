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

package bisq.daemon.grpc.interceptor;

import bisq.proto.grpc.DaoGrpc;
import bisq.proto.grpc.GetCycleInfoReply;
import bisq.proto.grpc.GetCycleInfoRequest;
import bisq.proto.grpc.GetVersionGrpc;
import bisq.proto.grpc.GetVersionReply;
import bisq.proto.grpc.GetVersionRequest;

import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.Status;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

public class CallRateMeteringInterceptorTest {
    private static final String METHOD = GetVersionGrpc.getGetVersionMethod().getFullMethodName();

    private final ServerCall.Listener<GetVersionRequest> listenerOfTheHandler = new ServerCall.Listener<>() {
    };

    // A call which the interceptor has closed can still receive its request. The handler of the call would run
    // the method for it, although the client was told that the call was refused.
    @Test
    public void theHandlerOfACallAboveTheRateLimitIsNotStarted() {
        CallRateMeteringInterceptor interceptor = interceptor(Map.of(METHOD, new GrpcCallRateMeter(1, TimeUnit.HOURS)));
        ServerCallHandler<GetVersionRequest, GetVersionReply> handler = handler();
        ServerCall<GetVersionRequest, GetVersionReply> callWithinTheLimit = call();
        ServerCall<GetVersionRequest, GetVersionReply> callAboveTheLimit = call();

        assertSame(listenerOfTheHandler, interceptor.interceptCall(callWithinTheLimit, new Metadata(), handler));
        ServerCall.Listener<GetVersionRequest> listener =
                interceptor.interceptCall(callAboveTheLimit, new Metadata(), handler);
        // What the transport still delivers for the closed call must not start the handler later either
        listener.onReady();
        listener.onMessage(GetVersionRequest.getDefaultInstance());
        listener.onHalfClose();
        listener.onCancel();
        listener.onComplete();

        verify(callWithinTheLimit, never()).close(any(), any());
        ArgumentCaptor<Status> status = ArgumentCaptor.forClass(Status.class);
        verify(callAboveTheLimit).close(status.capture(), any());
        assertEquals(Status.Code.PERMISSION_DENIED, status.getValue().getCode());
        assertEquals("the maximum allowed number of getversion calls (1/hour) has been exceeded",
                status.getValue().getDescription());
        verify(handler, never()).startCall(same(callAboveTheLimit), any());
        assertNotSame(listenerOfTheHandler, listener);
        verify(callAboveTheLimit, atLeastOnce()).getMethodDescriptor();
        verifyNoMoreInteractions(callAboveTheLimit);
    }

    // A client reads the text of a refusal. With an Arabic default locale the number of the limit was written with
    // other digits. With a Turkish one the i of the time unit and of the method name was a dotless i.
    @Test
    @SuppressWarnings("unchecked")
    public void theTextOfARefusalIsTheSameInEveryDefaultLocale() {
        String method = DaoGrpc.getGetCycleInfoMethod().getFullMethodName();
        Locale defaultLocale = Locale.getDefault();
        try {
            for (String languageTag : List.of("ar-EG", "tr-TR")) {
                Locale.setDefault(Locale.forLanguageTag(languageTag));
                CallRateMeteringInterceptor interceptor =
                        interceptor(Map.of(method, new GrpcCallRateMeter(1, TimeUnit.MINUTES)));
                ServerCallHandler<GetCycleInfoRequest, GetCycleInfoReply> handler = mock(ServerCallHandler.class);
                ServerCall<GetCycleInfoRequest, GetCycleInfoReply> callWithinTheLimit = mock(ServerCall.class);
                when(callWithinTheLimit.getMethodDescriptor()).thenReturn(DaoGrpc.getGetCycleInfoMethod());
                ServerCall<GetCycleInfoRequest, GetCycleInfoReply> callAboveTheLimit = mock(ServerCall.class);
                when(callAboveTheLimit.getMethodDescriptor()).thenReturn(DaoGrpc.getGetCycleInfoMethod());

                interceptor.interceptCall(callWithinTheLimit, new Metadata(), handler);
                interceptor.interceptCall(callAboveTheLimit, new Metadata(), handler);

                ArgumentCaptor<Status> status = ArgumentCaptor.forClass(Status.class);
                verify(callAboveTheLimit).close(status.capture(), any());
                assertEquals("the maximum allowed number of getcycleinfo calls (1/minute) has been exceeded",
                        status.getValue().getDescription(), languageTag);
            }
        } finally {
            Locale.setDefault(defaultLocale);
        }
    }

    @Test
    public void theHandlerOfACallOfAMethodWithoutARateLimitIsStarted() {
        CallRateMeteringInterceptor interceptor = interceptor(Map.of());
        ServerCallHandler<GetVersionRequest, GetVersionReply> handler = handler();

        for (int i = 0; i < 3; i++) {
            ServerCall<GetVersionRequest, GetVersionReply> call = call();

            assertSame(listenerOfTheHandler, interceptor.interceptCall(call, new Metadata(), handler));

            verify(call, never()).close(any(), any());
        }
    }

    private static CallRateMeteringInterceptor interceptor(Map<String, GrpcCallRateMeter> rateMeters) {
        return new CallRateMeteringInterceptor(rateMeters);
    }

    @SuppressWarnings("unchecked")
    private ServerCallHandler<GetVersionRequest, GetVersionReply> handler() {
        ServerCallHandler<GetVersionRequest, GetVersionReply> handler = mock(ServerCallHandler.class);
        when(handler.startCall(any(), any())).thenReturn(listenerOfTheHandler);
        return handler;
    }

    @SuppressWarnings("unchecked")
    private static ServerCall<GetVersionRequest, GetVersionReply> call() {
        ServerCall<GetVersionRequest, GetVersionReply> call = mock(ServerCall.class);
        when(call.getMethodDescriptor()).thenReturn(GetVersionGrpc.getGetVersionMethod());
        return call;
    }
}
