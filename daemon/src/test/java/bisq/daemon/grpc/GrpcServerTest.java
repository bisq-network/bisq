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
import bisq.core.api.CoreContext;

import bisq.common.config.Config;

import bisq.proto.grpc.GetVersionGrpc;
import bisq.proto.grpc.GetVersionRequest;

import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.stub.MetadataUtils;

import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.SocketException;

import java.io.IOException;

import java.util.List;

import org.junit.jupiter.api.Test;

import static io.grpc.Metadata.ASCII_STRING_MARSHALLER;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;



import bisq.daemon.grpc.interceptor.PasswordAuthInterceptor;

class GrpcServerTest {
    private static final String PASSWORD = "xyz";
    private static final String VERSION = "1.2.3";

    // A client of the name localhost can connect to ::1 first, or after 127.0.0.1 refused. It sends the API password
    // to whichever process accepts, so no other local process may listen on ::1 on the API port while the daemon
    // listens on 127.0.0.1, its default.
    @Test
    void defaultApiHostHoldsBothLoopbackAddressesOfTheApiPort() throws Exception {
        InetAddress ipv4Loopback = InetAddress.getByName("127.0.0.1");
        InetAddress ipv6Loopback = InetAddress.getByName("::1");
        assumeTrue(NetworkInterface.getByInetAddress(ipv6Loopback) != null, "this host has no address ::1");
        int port = freePort(ipv4Loopback);
        Config config = new Config("--apiPassword=" + PASSWORD, "--apiPort=" + port);
        GrpcServer grpcServer = grpcServer(config);
        grpcServer.start();
        try {
            assertThrows(BindException.class, () -> new ServerSocket(port, 1, ipv6Loopback).close());
            assertThrows(BindException.class, () -> new ServerSocket(port, 1, ipv4Loopback).close());
            // A client that tries ::1 first reaches the daemon
            assertEquals(VERSION, getVersion(ipv6Loopback, port));
        } finally {
            grpcServer.shutdown();
        }
    }

    @Test
    void listensOnBothLoopbackAddresses() throws Exception {
        InetAddress ipv4Loopback = InetAddress.getByName("127.0.0.1");
        InetAddress ipv6Loopback = InetAddress.getByName("::1");
        InetSocketAddress ipv4Address = new InetSocketAddress(ipv4Loopback, 9998);
        InetSocketAddress ipv6Address = new InetSocketAddress(ipv6Loopback, 9998);

        assertEquals(List.of(ipv4Address, ipv6Address),
                GrpcServer.listenAddresses(ipv4Address, address -> {
                }, true, false));
        assertEquals(List.of(ipv6Address, ipv4Address),
                GrpcServer.listenAddresses(ipv6Address, address -> {
                }, true, false));
    }

    // The daemon starts on a host without IPv6, where no process can listen on ::1
    @Test
    void listensOnTheGivenLoopbackAddressOnlyIfTheHostHasNoOtherOne() throws Exception {
        InetSocketAddress listenAddress = new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 9998);

        for (boolean isIpv4StackPreferred : new boolean[]{false, true}) {
            assertEquals(List.of(listenAddress), GrpcServer.listenAddresses(listenAddress, address -> {
                throw new BindException("Cannot assign requested address");
            }, !isIpv4StackPreferred, isIpv4StackPreferred));
        }
        // A JVM decides at its start that it cannot use IPv6 if the host cannot create an IPv6 socket
        assertEquals(List.of(listenAddress), GrpcServer.listenAddresses(listenAddress, address -> {
            throw new SocketException("IPv6 protocol family unavailable");
        }, false, false));
    }

    // With -Djava.net.preferIPv4Stack=true the JVM cannot use ::1, although other processes of the host can
    @Test
    void refusesToStartIfTheJvmCannotTellWhetherTheHostHasTheOtherLoopbackAddress() throws Exception {
        InetSocketAddress listenAddress = new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 9998);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> GrpcServer.listenAddresses(listenAddress, address -> {
                    throw new SocketException("IPv6 protocol family unavailable");
                }, false, true));
        assertTrue(exception.getMessage().contains("java.net.preferIPv4Stack"), exception.getMessage());
    }

    // Listening can fail for a reason that does not show that the host lacks the address, for example when the
    // process has no free file descriptor
    @Test
    void refusesToStartIfListeningOnTheOtherLoopbackAddressFailsForAnotherReason() throws Exception {
        for (String host : new String[]{"127.0.0.1", "::1"}) {
            InetSocketAddress listenAddress = new InetSocketAddress(InetAddress.getByName(host), 9998);

            IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                    () -> GrpcServer.listenAddresses(listenAddress, address -> {
                        throw new SocketException("Too many open files");
                    }, true, false), host);
            assertTrue(exception.getMessage().contains("Too many open files"), exception.getMessage());
        }
    }

    @Test
    void probesTheOtherLoopbackAddressOfThisHost() throws Exception {
        InetAddress ipv6Loopback = InetAddress.getByName("::1");
        assumeFalse(Boolean.getBoolean("java.net.preferIPv4Stack"), "this JVM does not use IPv6");
        assumeTrue(NetworkInterface.getByInetAddress(ipv6Loopback) != null, "this host has no address ::1");
        Config config = new Config("--apiPassword=" + PASSWORD, "--apiPort=9998");

        assertEquals(List.of(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 9998),
                        new InetSocketAddress(ipv6Loopback, 9998)),
                GrpcServer.listenAddresses(config));
    }

    // A client of the name localhost tries neither another loopback address nor a non-loopback address
    @Test
    void listensOnAnyOtherAddressOnly() {
        for (String host : new String[]{"127.0.0.2", "0.0.0.0", "::", "192.0.2.1"}) {
            InetSocketAddress listenAddress = new InetSocketAddress(host, 9998);
            assertEquals(List.of(listenAddress), GrpcServer.listenAddresses(listenAddress, address -> {
                throw new AssertionError("probed " + address);
            }, true, true), host);
        }
    }

    // With port 0 each address would get another free port
    @Test
    void refusesPortZeroOnALoopbackAddress() {
        for (String host : new String[]{"127.0.0.1", "::1"}) {
            Config config = new Config("--apiPassword=" + PASSWORD, "--apiHost=" + host, "--apiPort=0");
            IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                    () -> grpcServer(config), host);
            assertTrue(exception.getMessage().contains(Config.API_PORT), exception.getMessage());
        }
    }

    private static int freePort(InetAddress address) throws IOException {
        try (ServerSocket serverSocket = new ServerSocket(0, 1, address)) {
            return serverSocket.getLocalPort();
        }
    }

    private static GrpcServer grpcServer(Config config) {
        CoreApi coreApi = mock(CoreApi.class);
        when(coreApi.getConfig()).thenReturn(config);
        when(coreApi.getVersion()).thenReturn(VERSION);
        GrpcExceptionHandler exceptionHandler = new GrpcExceptionHandler();
        return new GrpcServer(new CoreContext(),
                config,
                new PasswordAuthInterceptor(config),
                new GrpcDaoService(coreApi, exceptionHandler),
                new GrpcDisputeAgentsService(coreApi, exceptionHandler),
                new GrpcHelpService(coreApi, exceptionHandler),
                new GrpcSecurityAdvisoriesService(coreApi, exceptionHandler),
                new GrpcOffersService(coreApi, exceptionHandler),
                new GrpcPaymentAccountsService(coreApi, exceptionHandler),
                new GrpcPriceService(coreApi, exceptionHandler),
                new GrpcShutdownService(exceptionHandler),
                new GrpcVersionService(coreApi, exceptionHandler),
                new GrpcTradesService(coreApi, exceptionHandler),
                new GrpcWalletsService(coreApi, exceptionHandler));
    }

    private static String getVersion(InetAddress address, int port) throws InterruptedException {
        ManagedChannel channel = NettyChannelBuilder.forAddress(new InetSocketAddress(address, port))
                .usePlaintext()
                .build();
        try {
            Metadata headers = new Metadata();
            headers.put(Metadata.Key.of("password", ASCII_STRING_MARSHALLER), PASSWORD);
            return GetVersionGrpc.newBlockingStub(channel)
                    .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
                    .withDeadlineAfter(10, SECONDS)
                    .getVersion(GetVersionRequest.newBuilder().build())
                    .getVersion();
        } finally {
            channel.shutdownNow().awaitTermination(5, SECONDS);
        }
    }
}
