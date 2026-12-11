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

import bisq.proto.grpc.DaoGrpc;
import bisq.proto.grpc.DisputeAgentsGrpc;
import bisq.proto.grpc.GetVersionGrpc;
import bisq.proto.grpc.HelpGrpc;
import bisq.proto.grpc.OffersGrpc;
import bisq.proto.grpc.PaymentAccountsGrpc;
import bisq.proto.grpc.PriceGrpc;
import bisq.proto.grpc.ShutdownServerGrpc;
import bisq.proto.grpc.TradesGrpc;
import bisq.proto.grpc.WalletsGrpc;

import io.grpc.CallCredentials;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static java.util.concurrent.TimeUnit.SECONDS;

public final class GrpcStubs {

    public final DaoGrpc.DaoBlockingStub daoService;
    public final DisputeAgentsGrpc.DisputeAgentsBlockingStub disputeAgentsService;
    public final HelpGrpc.HelpBlockingStub helpService;
    public final GetVersionGrpc.GetVersionBlockingStub versionService;
    public final OffersGrpc.OffersBlockingStub offersService;
    public final PaymentAccountsGrpc.PaymentAccountsBlockingStub paymentAccountsService;
    public final PriceGrpc.PriceBlockingStub priceService;
    public final ShutdownServerGrpc.ShutdownServerBlockingStub shutdownService;
    public final TradesGrpc.TradesBlockingStub tradesService;
    public final WalletsGrpc.WalletsBlockingStub walletsService;

    private final ManagedChannel channel;
    private final Thread shutdownHook;
    private final Predicate<Thread> removeShutdownHook;
    private final AtomicBoolean shutdownHookReleased = new AtomicBoolean();

    public GrpcStubs(String apiHost, int apiPort, String apiPassword) {
        this(apiHost, apiPort, apiPassword,
                Runtime.getRuntime()::addShutdownHook,
                Runtime.getRuntime()::removeShutdownHook);
    }

    GrpcStubs(String apiHost,
              int apiPort,
              String apiPassword,
              Consumer<Thread> addShutdownHook,
              Predicate<Thread> removeShutdownHook) {
        CallCredentials credentials = new PasswordCallCredentials(apiPassword);

        this.channel = ManagedChannelBuilder.forAddress(apiHost, apiPort).usePlaintext().build();
        this.removeShutdownHook = removeShutdownHook;
        this.shutdownHook = new Thread(this::shutdown, "bisq-cli-grpc-shutdown");
        addShutdownHook.accept(shutdownHook);

        this.daoService = DaoGrpc.newBlockingStub(channel).withCallCredentials(credentials);
        this.disputeAgentsService = DisputeAgentsGrpc.newBlockingStub(channel).withCallCredentials(credentials);
        this.helpService = HelpGrpc.newBlockingStub(channel).withCallCredentials(credentials);
        this.versionService = GetVersionGrpc.newBlockingStub(channel).withCallCredentials(credentials);
        this.offersService = OffersGrpc.newBlockingStub(channel).withCallCredentials(credentials);
        this.paymentAccountsService = PaymentAccountsGrpc.newBlockingStub(channel).withCallCredentials(credentials);
        this.priceService = PriceGrpc.newBlockingStub(channel).withCallCredentials(credentials);
        this.shutdownService = ShutdownServerGrpc.newBlockingStub(channel).withCallCredentials(credentials);
        this.tradesService = TradesGrpc.newBlockingStub(channel).withCallCredentials(credentials);
        this.walletsService = WalletsGrpc.newBlockingStub(channel).withCallCredentials(credentials);
    }

    /**
     * Shuts the channel down and waits up to one second for pending calls.
     * Repeated calls are safe.
     */
    public void shutdown() {
        channel.shutdown();
        try {
            if (!channel.awaitTermination(1, SECONDS)) {
                channel.shutdownNow();
                channel.awaitTermination(1, SECONDS);
            }
        } catch (InterruptedException ex) {
            channel.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Shuts the channel down and releases the JVM shutdown hook.
     * Repeated calls are safe.
     */
    public void close() {
        shutdown();
        releaseShutdownHook();
    }

    private void releaseShutdownHook() {
        if (shutdownHookReleased.compareAndSet(false, true)) {
            try {
                removeShutdownHook.test(shutdownHook);
            } catch (IllegalStateException ex) {
                // JVM shutdown is already in progress; the hook cannot be deregistered.
            }
        }
    }

    /** Returns true after {@link #shutdown()} has started. */
    public boolean isShutdown() {
        return channel.isShutdown();
    }
}
