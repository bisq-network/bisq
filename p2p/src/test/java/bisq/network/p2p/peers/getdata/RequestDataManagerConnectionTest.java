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

package bisq.network.p2p.peers.getdata;

import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.network.CloseConnectionReason;
import bisq.network.p2p.network.Connection;
import bisq.network.p2p.network.InboundConnection;
import bisq.network.p2p.network.MessageListener;
import bisq.network.p2p.network.NetworkNode;
import bisq.network.p2p.network.OutboundConnection;
import bisq.network.p2p.peers.PeerManager;
import bisq.network.p2p.peers.getdata.messages.GetDataResponse;
import bisq.network.p2p.peers.getdata.messages.PreliminaryGetDataRequest;
import bisq.network.p2p.seed.SeedNodeRepository;
import bisq.network.p2p.storage.P2PDataStorage;

import bisq.common.Timer;
import bisq.common.UserThread;
import bisq.common.proto.network.NetworkEnvelope;

import com.google.common.util.concurrent.SettableFuture;

import javafx.beans.property.SimpleObjectProperty;

import java.time.Duration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class RequestDataManagerConnectionTest {
    private static final NodeAddress SEED_NODE_ADDRESS = new NodeAddress("seed.onion", 8000);

    private NetworkNode networkNode;
    private P2PDataStorage dataStorage;
    private RequestDataManager.Listener listener;
    private RequestDataManager requestDataManager;
    private final AtomicInteger requestNonce = new AtomicInteger();

    @BeforeEach
    public void setUp() {
        ManualTimer.clear();
        UserThread.setExecutor(Runnable::run);
        UserThread.setTimerClass(ManualTimer.class);

        networkNode = mock(NetworkNode.class);
        when(networkNode.nodeAddressProperty()).thenReturn(new SimpleObjectProperty<>());
        SettableFuture<Connection> sendFuture = SettableFuture.create();
        sendFuture.set(mock(OutboundConnection.class));
        when(networkNode.sendMessage(eq(SEED_NODE_ADDRESS), any(NetworkEnvelope.class), eq(false))).thenReturn(sendFuture);
        dataStorage = mock(P2PDataStorage.class);
        when(dataStorage.buildPreliminaryGetDataRequest(anyInt())).thenAnswer(invocation -> {
            int nonce = invocation.getArgument(0);
            requestNonce.set(nonce);
            return new PreliminaryGetDataRequest(nonce, Collections.emptySet());
        });
        SeedNodeRepository seedNodeRepository = mock(SeedNodeRepository.class);
        when(seedNodeRepository.getSeedNodeAddresses()).thenReturn(List.of(SEED_NODE_ADDRESS));
        PeerManager peerManager = mock(PeerManager.class);
        when(peerManager.isSeedNode(SEED_NODE_ADDRESS)).thenReturn(true);
        listener = mock(RequestDataManager.Listener.class);

        requestDataManager = new RequestDataManager(networkNode, seedNodeRepository, dataStorage, peerManager, 100);
        requestDataManager.setListener(listener);
    }

    @AfterEach
    public void tearDown() {
        UserThread.resetForTests();
        ManualTimer.clear();
    }

    // Any peer can open an inbound connection, claim the address of a seed node and close the connection again
    @Test
    public void closeOfAnInboundConnectionWithTheRequestedAddressLeavesTheRequestPending() {
        RequestDataHandler requestDataHandler = requestPreliminaryDataFromSeedNode();

        requestDataManager.onDisconnect(CloseConnectionReason.CLOSE_REQUESTED_BY_PEER,
                connection(InboundConnection.class));
        requestDataHandler.onMessage(getDataResponse(requestNonce.get()), connection(OutboundConnection.class));

        verify(dataStorage).processGetDataResponse(any(GetDataResponse.class), eq(SEED_NODE_ADDRESS), eq(true));
        verify(listener).onDataReceived();
    }

    @Test
    public void closeOfTheRequestConnectionEndsTheRequest() {
        RequestDataHandler requestDataHandler = requestPreliminaryDataFromSeedNode();

        requestDataManager.onDisconnect(CloseConnectionReason.CLOSE_REQUESTED_BY_PEER,
                connection(OutboundConnection.class));
        requestDataHandler.onMessage(getDataResponse(requestNonce.get()), connection(OutboundConnection.class));

        verify(dataStorage, never()).processGetDataResponse(any(GetDataResponse.class), any(NodeAddress.class),
                anyBoolean());
        verify(listener, never()).onDataReceived();
    }

    private RequestDataHandler requestPreliminaryDataFromSeedNode() {
        requestDataManager.requestPreliminaryData();
        ManualTimer.runNext();

        ArgumentCaptor<MessageListener> messageListeners = ArgumentCaptor.forClass(MessageListener.class);
        verify(networkNode, atLeastOnce()).addMessageListener(messageListeners.capture());
        return messageListeners.getAllValues().stream()
                .filter(messageListener -> messageListener instanceof RequestDataHandler)
                .map(messageListener -> (RequestDataHandler) messageListener)
                .findFirst()
                .orElseThrow();
    }

    private static Connection connection(Class<? extends Connection> type) {
        Connection connection = mock(type);
        when(connection.getPeersNodeAddressOptional()).thenReturn(Optional.of(SEED_NODE_ADDRESS));
        return connection;
    }

    private static GetDataResponse getDataResponse(int requestNonce) {
        return new GetDataResponse(Collections.emptySet(), Collections.emptySet(), requestNonce, false, false);
    }

    public static class ManualTimer implements Timer {
        private static final List<ManualTimer> timers = new ArrayList<>();

        private Duration delay;
        private Runnable runnable;
        private boolean stopped;

        @Override
        public Timer runLater(Duration delay, Runnable runnable) {
            this.delay = delay;
            this.runnable = runnable;
            timers.add(this);
            return this;
        }

        @Override
        public Timer runPeriodically(Duration interval, Runnable runnable) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void stop() {
            stopped = true;
        }

        static void runNext() {
            ManualTimer timer = timers.stream()
                    .filter(candidate -> !candidate.stopped)
                    .min(Comparator.comparing(candidate -> candidate.delay))
                    .orElseThrow();
            timer.stopped = true;
            timer.runnable.run();
        }

        static void clear() {
            timers.clear();
        }
    }
}
