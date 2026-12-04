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

package bisq.network.p2p.peers.peerexchange;

import bisq.network.p2p.MockNode;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.network.Connection;
import bisq.network.p2p.network.InboundConnection;
import bisq.network.p2p.network.NetworkNode;
import bisq.network.p2p.network.PeerType;
import bisq.network.p2p.peers.peerexchange.messages.GetPeersRequest;
import bisq.network.p2p.seed.SeedNodeRepository;

import bisq.common.Timer;
import bisq.common.UserThread;
import bisq.common.app.Capabilities;

import com.google.common.util.concurrent.SettableFuture;

import java.io.IOException;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PeerExchangeManagerTest {
    private static final NodeAddress PEER = new NodeAddress("peer.onion", 9999);
    private final SettableFuture<Connection> send = SettableFuture.create();
    private MockedStatic<UserThread> userThread;
    private MockNode node;
    private NetworkNode networkNode;
    private PeerExchangeManager manager;

    @BeforeEach
    void setUp() throws IOException {
        userThread = mockStatic(UserThread.class);
        userThread.when(() -> UserThread.runAfterRandomDelay(any(Runnable.class), anyLong(), anyLong(),
                eq(TimeUnit.MILLISECONDS))).thenAnswer(invocation -> {
            invocation.<Runnable>getArgument(0).run();
            return mock(Timer.class);
        });

        node = new MockNode(4);
        networkNode = node.getNetworkNode();
        when(networkNode.getNodeAddress()).thenReturn(new NodeAddress("local.onion", 9999));
        when(networkNode.getNodeAddressesOfConfirmedConnections()).thenCallRealMethod();
        when(networkNode.sendMessage(eq(PEER), any(GetPeersRequest.class))).thenReturn(send);
        node.getPeerManager().getPersistedPeers().add(new Peer(PEER, new Capabilities()));
        manager = new PeerExchangeManager(networkNode, mock(SeedNodeRepository.class), node.getPeerManager());
    }

    @AfterEach
    void tearDown() {
        manager.shutDown();
        node.getPeerManager().shutDown();
        node.getPersistenceManager().shutdown();
        userThread.close();
    }

    @Test
    void dialsPersistedPeerEvenWhenAnInboundConnectionHasItsAddress() {
        InboundConnection inbound = node.addInboundConnection(PeerType.PEER);
        when(inbound.getPeersNodeAddressOptional()).thenReturn(Optional.of(PEER));
        when(inbound.hasVerifiedOnionAddressProof()).thenReturn(true);
        when(inbound.getCapabilities()).thenReturn(new Capabilities());

        manager.initialRequestPeersFromReportedOrPersistedPeers();

        verify(networkNode).sendMessage(eq(PEER), any(GetPeersRequest.class));
    }

}
