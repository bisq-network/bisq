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

package bisq.network.p2p.network;

import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.peers.keepalive.messages.Ping;

import bisq.common.Timer;
import bisq.common.UserThread;
import bisq.common.app.Capabilities;
import bisq.common.proto.network.NetworkEnvelope;
import bisq.common.proto.network.NetworkProtoResolver;

import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.SettableFuture;

import java.net.Socket;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;

import java.time.Duration;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import java.lang.reflect.Field;

import org.jetbrains.annotations.Nullable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class NetworkNodeTest {
    private static final NodeAddress PEER_NODE_ADDRESS = new NodeAddress("peer", 8080);

    @AfterEach
    void tearDown() {
        UserThread.resetForTests();
    }

    @Test
    public void sendMessageDoesNotUseInboundConnection() throws Exception {
        TestNetworkNode networkNode = new TestNetworkNode();

        try {
            InboundConnection inboundConnection = confirmedInboundConnection();
            addConnection(networkNode, "inBoundConnections", inboundConnection);
            NetworkEnvelope networkEnvelope = mock(NetworkEnvelope.class);

            SettableFuture<Connection> future = networkNode.sendMessage(PEER_NODE_ADDRESS, networkEnvelope);

            ExecutionException exception = assertThrows(ExecutionException.class,
                    () -> future.get(1, TimeUnit.SECONDS));
            assertTrue(exception.getCause() instanceof IOException);
            verify(inboundConnection, never()).sendMessage(any(NetworkEnvelope.class));
            assertEquals(1, networkNode.createSocketCalls);
        } finally {
            shutDownExecutors(networkNode);
        }
    }

    @Test
    public void peerCapabilitiesRequireAnOpenOutboundConnection() throws Exception {
        TestNetworkNode networkNode = new TestNetworkNode();
        try {
            InboundConnection inbound = confirmedInboundConnection();
            Capabilities capabilities = new Capabilities();
            when(inbound.getCapabilities()).thenReturn(capabilities);
            addConnection(networkNode, "inBoundConnections", inbound);

            assertTrue(networkNode.findPeersCapabilities(PEER_NODE_ADDRESS).isEmpty());

            when(inbound.hasVerifiedOnionAddressProof()).thenReturn(true);
            assertTrue(networkNode.findPeersCapabilities(PEER_NODE_ADDRESS).isEmpty());

            OutboundConnection outbound = confirmedOutboundConnection();
            when(outbound.getCapabilities()).thenReturn(capabilities);
            addConnection(networkNode, "outBoundConnections", outbound);
            assertSame(capabilities, networkNode.findPeersCapabilities(PEER_NODE_ADDRESS).orElseThrow());
            when(outbound.isStopped()).thenReturn(true);
            assertTrue(networkNode.findPeersCapabilities(PEER_NODE_ADDRESS).isEmpty());
        } finally {
            shutDownExecutors(networkNode);
        }
    }

    @Test
    public void sendMessageUsesExistingOutboundConnection() throws Exception {
        TestNetworkNode networkNode = new TestNetworkNode();

        try {
            OutboundConnection outboundConnection = confirmedOutboundConnection();
            addConnection(networkNode, "outBoundConnections", outboundConnection);
            NetworkEnvelope networkEnvelope = mock(NetworkEnvelope.class);

            SettableFuture<Connection> future = networkNode.sendMessage(PEER_NODE_ADDRESS, networkEnvelope);

            assertSame(outboundConnection, future.get(1, TimeUnit.SECONDS));
            verify(outboundConnection).sendMessage(networkEnvelope);
            assertEquals(0, networkNode.createSocketCalls);
        } finally {
            shutDownExecutors(networkNode);
        }
    }

    @Test
    void inboundConnectionArrivingDuringADialLeavesTheSendOnTheNewOutboundSocket() throws Exception {
        InboundConnection inbound = confirmedInboundConnection();
        Socket socket = mock(Socket.class);
        ByteArrayOutputStream written = new ByteArrayOutputStream();
        try (PipedInputStream input = new PipedInputStream();
             PipedOutputStream incoming = new PipedOutputStream(input)) {
            when(socket.getInputStream()).thenReturn(input);
            when(socket.getOutputStream()).thenReturn(written);
            TestNetworkNode networkNode = new TestNetworkNode() {
                @Override
                protected Socket createSocket(NodeAddress address) {
                    try {
                        addConnection(this, "inBoundConnections", inbound);
                    } catch (ReflectiveOperationException e) {
                        throw new AssertionError(e);
                    }
                    return socket;
                }
            };

            try {
                Ping message = new Ping(42, 0);
                Connection used = networkNode.sendMessage(PEER_NODE_ADDRESS, message).get(2, TimeUnit.SECONDS);

                assertInstanceOf(OutboundConnection.class, used);
                assertEquals(message.toProtoNetworkEnvelope(), protobuf.NetworkEnvelope.parseDelimitedFrom(
                        new ByteArrayInputStream(written.toByteArray())));
                verify(inbound, never()).sendMessage(any(NetworkEnvelope.class));
                verify(socket, never()).close();
            } finally {
                shutDownExecutors(networkNode);
            }
        }
    }

    @Test
    void connectionLifecycleNotificationsStopWhenJvmShutdownStarts() throws Exception {
        TestNetworkNode networkNode = new TestNetworkNode();
        ConnectionListener listener = mock(ConnectionListener.class);
        Connection connection = mock(Connection.class);
        networkNode.addConnectionListener(listener);

        try {
            networkNode.notifyConnectionListeners(e -> e.onConnection(connection));

            verify(listener).onConnection(connection);

            UserThread.executeAtShutdown(() -> {
            });

            networkNode.notifyConnectionListeners(e -> e.onDisconnect(
                    CloseConnectionReason.NO_PROTO_BUFFER_ENV, connection));

            verify(listener, never()).onDisconnect(CloseConnectionReason.NO_PROTO_BUFFER_ENV, connection);
        } finally {
            shutDownExecutors(networkNode);
        }
    }

    @Test
    void connectionLifecycleNotificationsStopWhenNetworkShutdownStarts() throws Exception {
        TestNetworkNode networkNode = new TestNetworkNode();
        ConnectionListener listener = mock(ConnectionListener.class);
        Connection connection = mock(Connection.class);
        networkNode.addConnectionListener(listener);

        try {
            networkNode.notifyConnectionListeners(e -> e.onConnection(connection));

            verify(listener).onConnection(connection);

            networkNode.shutDown(() -> {
            });

            networkNode.notifyConnectionListeners(e -> e.onDisconnect(
                    CloseConnectionReason.APP_SHUT_DOWN, connection));

            verify(listener, never()).onDisconnect(CloseConnectionReason.APP_SHUT_DOWN, connection);
        } finally {
            shutDownExecutors(networkNode);
        }
    }

    @Test
    void shutDownReportsCompletionOnlyOnce() throws Exception {
        UserThread.setExecutor(Runnable::run);
        UserThread.setTimerClass(CapturingTimer.class);
        CapturingTimer.clear();
        TestNetworkNode networkNode = new TestNetworkNode();
        InboundConnection connection = confirmedInboundConnection();
        addConnection(networkNode, "inBoundConnections", connection);
        AtomicInteger completions = new AtomicInteger();

        try {
            networkNode.shutDown(completions::incrementAndGet);

            ArgumentCaptor<Runnable> connectionClosed = ArgumentCaptor.forClass(Runnable.class);
            verify(connection).shutDown(eq(CloseConnectionReason.APP_SHUT_DOWN), connectionClosed.capture());
            // The timeout fires first, then the last connection reports its close.
            CapturingTimer.runAll();
            assertEquals(1, completions.get());
            connectionClosed.getValue().run();
            assertEquals(1, completions.get());
        } finally {
            shutDownExecutors(networkNode);
            CapturingTimer.clear();
        }
    }

    public static class CapturingTimer implements Timer {
        private static final List<Runnable> scheduled = new ArrayList<>();

        @Override
        public Timer runLater(Duration delay, Runnable runnable) {
            scheduled.add(runnable);
            return this;
        }

        @Override
        public Timer runPeriodically(Duration interval, Runnable runnable) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void stop() {
        }

        static void runAll() {
            new ArrayList<>(scheduled).forEach(Runnable::run);
            scheduled.clear();
        }

        static void clear() {
            scheduled.clear();
        }
    }

    private static InboundConnection confirmedInboundConnection() {
        InboundConnection connection = mock(InboundConnection.class);
        stubConfirmedConnection(connection);
        return connection;
    }

    private static OutboundConnection confirmedOutboundConnection() {
        OutboundConnection connection = mock(OutboundConnection.class);
        stubConfirmedConnection(connection);
        return connection;
    }

    private static void stubConfirmedConnection(Connection connection) {
        when(connection.hasPeersNodeAddress()).thenReturn(true);
        when(connection.getPeersNodeAddressOptional()).thenReturn(Optional.of(PEER_NODE_ADDRESS));
        when(connection.isStopped()).thenReturn(false);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Connection> void addConnection(NetworkNode networkNode,
                                                            String fieldName,
                                                            T connection) throws ReflectiveOperationException {
        Field field = NetworkNode.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        ((CopyOnWriteArraySet<T>) field.get(networkNode)).add(connection);
    }

    @Test
    void rejectedDialCompletesTheSendFutureWithFailure() throws Exception {
        TestNetworkNode networkNode = new TestNetworkNode();
        try {
            shutDownExecutor(networkNode, "connectionExecutor");
            SettableFuture<Connection> send = networkNode.sendMessage(PEER_NODE_ADDRESS, mock(NetworkEnvelope.class));

            ExecutionException failure = assertThrows(ExecutionException.class, () -> send.get(1, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof RejectedExecutionException);
        } finally {
            shutDownExecutors(networkNode);
        }
    }

    // Peer request handlers test the failure itself, not its causes, for the closed connection.
    @Test
    void sendFailingOnAClosedConnectionReportsTheConnection() throws Exception {
        TestNetworkNode networkNode = new TestNetworkNode();
        try {
            OutboundConnection connection = confirmedOutboundConnection();
            addConnection(networkNode, "outBoundConnections", connection);
            ConnectionClosedException closed = new ConnectionClosedException(connection, null);
            doThrow(closed).when(connection).sendMessage(any(NetworkEnvelope.class));

            SettableFuture<Connection> send = networkNode.sendMessage(PEER_NODE_ADDRESS, mock(NetworkEnvelope.class));

            ExecutionException failure = assertThrows(ExecutionException.class, () -> send.get(1, TimeUnit.SECONDS));
            assertSame(closed, failure.getCause());
        } finally {
            shutDownExecutors(networkNode);
        }
    }

    private static void shutDownExecutors(NetworkNode networkNode) throws Exception {
        shutDownExecutor(networkNode, "connectionExecutor");
        shutDownExecutor(networkNode, "sendMessageExecutor");
    }

    private static void shutDownExecutor(NetworkNode networkNode, String fieldName) throws Exception {
        Field field = NetworkNode.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        ((ListeningExecutorService) field.get(networkNode)).shutdownNow();
    }

    private static class TestNetworkNode extends NetworkNode {
        private int createSocketCalls;

        private TestNetworkNode() {
            super(8080, mock(NetworkProtoResolver.class), null, 2);
        }

        @Override
        public void start(@Nullable SetupListener setupListener) {
        }

        @Override
        protected Socket createSocket(NodeAddress peersNodeAddress) throws IOException {
            createSocketCalls++;
            throw new IOException("Outbound socket creation disabled in test");
        }
    }
}
