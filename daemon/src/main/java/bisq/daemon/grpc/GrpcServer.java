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

import bisq.core.api.CoreContext;

import bisq.common.UserThread;
import bisq.common.config.Config;

import io.grpc.Server;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;

import javax.inject.Inject;
import javax.inject.Singleton;

import com.google.common.net.InetAddresses;

import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.StandardProtocolFamily;

import java.nio.channels.ServerSocketChannel;

import java.io.IOException;
import java.io.UncheckedIOException;

import java.util.List;

import lombok.extern.slf4j.Slf4j;

import static com.google.common.base.Preconditions.checkArgument;
import static io.grpc.ServerInterceptors.interceptForward;



import bisq.daemon.grpc.interceptor.PasswordAuthInterceptor;

@Singleton
@Slf4j
public class GrpcServer {
    private static final InetAddress IPV4_LOOPBACK = InetAddresses.forString("127.0.0.1");
    private static final InetAddress IPV6_LOOPBACK = InetAddresses.forString("::1");

    private final Server server;

    @Inject
    public GrpcServer(CoreContext coreContext,
                      Config config,
                      PasswordAuthInterceptor passwordAuthInterceptor,
                      GrpcDaoService daoService,
                      GrpcDisputeAgentsService disputeAgentsService,
                      GrpcHelpService helpService,
                      GrpcSecurityAdvisoriesService securityAdvisoriesService,
                      GrpcOffersService offersService,
                      GrpcPaymentAccountsService paymentAccountsService,
                      GrpcPriceService priceService,
                      GrpcShutdownService shutdownService,
                      GrpcVersionService versionService,
                      GrpcTradesService tradesService,
                      GrpcWalletsService walletsService) {
        List<InetSocketAddress> listenAddresses = listenAddresses(config);
        InetSocketAddress listenAddress = listenAddresses.get(0);
        if (!listenAddress.isUnresolved() && !listenAddress.getAddress().isLoopbackAddress()) {
            log.warn("The gRPC API listens on {} without TLS. Other hosts can reach it and can read the API " +
                    "password on the network.", listenAddress);
        }
        if (isIpv4OrIpv6Loopback(listenAddress) && listenAddresses.size() == 1) {
            log.warn("The gRPC API cannot listen on the other loopback address of {}, so it listens there only. " +
                    "Clients must connect to {}, not to localhost.", listenAddress, listenAddress.getHostString());
        }
        NettyServerBuilder serverBuilder = NettyServerBuilder.forAddress(listenAddress);
        listenAddresses.stream().skip(1).forEach(serverBuilder::addListenAddress);
        this.server = serverBuilder
                .executor(UserThread.getExecutor())
                .addService(interceptForward(daoService, daoService.interceptors()))
                .addService(interceptForward(disputeAgentsService, disputeAgentsService.interceptors()))
                .addService(interceptForward(helpService, helpService.interceptors()))
                .addService(interceptForward(securityAdvisoriesService, securityAdvisoriesService.interceptors()))
                .addService(interceptForward(offersService, offersService.interceptors()))
                .addService(interceptForward(paymentAccountsService, paymentAccountsService.interceptors()))
                .addService(interceptForward(priceService, priceService.interceptors()))
                .addService(shutdownService)
                .addService(interceptForward(tradesService, tradesService.interceptors()))
                .addService(interceptForward(versionService, versionService.interceptors()))
                .addService(interceptForward(walletsService, walletsService.interceptors()))
                .intercept(passwordAuthInterceptor)
                .build();
        coreContext.setApiUser(true);
    }

    public void start() {
        try {
            server.start();
            log.info("listening on {}", server.getListenSockets());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public void shutdown() {
        log.info("Server shutdown started");
        server.shutdown();
        log.info("Server shutdown complete");
    }

    // Clients address the API by the name localhost, which resolves to 127.0.0.1 and ::1, and a client can try ::1
    // first or after 127.0.0.1 refused the connection. A client sends the password to whichever process accepts, so
    // the API listens on both addresses, and no other local process can listen on the other one on the API port.
    // Throws IllegalArgumentException if the configuration does not let the daemon hold both addresses.
    public static List<InetSocketAddress> listenAddresses(Config config) {
        return listenAddresses(new InetSocketAddress(config.apiHost, config.apiPort),
                GrpcServer::listenOnAnyPort,
                isIpv6AvailableToJvm(),
                Boolean.getBoolean("java.net.preferIPv4Stack"));
    }

    static List<InetSocketAddress> listenAddresses(InetSocketAddress listenAddress,
                                                   AddressProbe probe,
                                                   boolean isIpv6AvailableToJvm,
                                                   boolean isIpv4StackPreferred) {
        if (!isIpv4OrIpv6Loopback(listenAddress)) {
            return List.of(listenAddress);
        }
        // With port 0 each address gets another free port, and a client of the port of one address reaches any
        // process that listens on that port of the other address.
        checkArgument(listenAddress.getPort() != 0,
                "The '%s' option must not be 0 on a loopback address: the gRPC API listens on the same port of " +
                        "127.0.0.1 and ::1.", Config.API_PORT);
        InetAddress address = listenAddress.getAddress();
        InetAddress otherAddress = address.equals(IPV4_LOOPBACK) ? IPV6_LOOPBACK : IPV4_LOOPBACK;
        try {
            probe.listenOnAnyPort(otherAddress);
        } catch (BindException e) {
            // The host does not have the address, so no other process can listen on it either
            return List.of(listenAddress);
        } catch (IOException e) {
            String other = InetAddresses.toAddrString(otherAddress);
            // With this option the JVM cannot listen on ::1, although other processes of the host may
            checkArgument(!isIpv4StackPreferred,
                    "The gRPC API cannot listen on %s, because the JVM runs with -Djava.net.preferIPv4Stack=true. " +
                            "Another local process could listen there on the API port and collect the API password " +
                            "from clients. Start the daemon without this option.", other);
            // Without the option the JVM uses IPv6 whenever the host can create an IPv6 socket
            checkArgument(otherAddress.equals(IPV6_LOOPBACK) && !isIpv6AvailableToJvm,
                    "The gRPC API cannot tell whether another local process can listen on %s on the API port, " +
                            "because listening there failed: %s", other, e.getMessage());
            return List.of(listenAddress);
        }
        return List.of(listenAddress, new InetSocketAddress(otherAddress, listenAddress.getPort()));
    }

    private static boolean isIpv4OrIpv6Loopback(InetSocketAddress socketAddress) {
        return !socketAddress.isUnresolved() &&
                (socketAddress.getAddress().equals(IPV4_LOOPBACK) || socketAddress.getAddress().equals(IPV6_LOOPBACK));
    }

    private static void listenOnAnyPort(InetAddress address) throws IOException {
        new ServerSocket(0, 1, address).close();
    }

    private static boolean isIpv6AvailableToJvm() {
        try {
            ServerSocketChannel.open(StandardProtocolFamily.INET6).close();
            return true;
        } catch (UnsupportedOperationException e) {
            return false;
        } catch (IOException e) {
            // The JVM supports IPv6, the socket failed for another reason
            return true;
        }
    }

    @FunctionalInterface
    interface AddressProbe {
        void listenOnAnyPort(InetAddress address) throws IOException;
    }
}
