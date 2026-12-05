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

package bisq.network.p2p.peers.keepalive;

import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.network.Connection;
import bisq.network.p2p.network.NetworkNode;
import bisq.network.p2p.network.OutboundConnection;
import bisq.network.p2p.network.Statistic;
import bisq.network.p2p.peers.PeerManager;
import bisq.network.p2p.peers.keepalive.messages.Ping;
import bisq.network.p2p.peers.keepalive.messages.Pong;

import com.google.common.util.concurrent.SettableFuture;

import java.net.SocketException;

import java.util.Optional;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KeepAliveManagerTest {
    // A send on a connection that is closing fails before its disconnect is reported. PeerManager
    // counts the fault of that connection when the disconnect arrives.
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedPongCountsAFaultOnlyForAnOpenConnection(boolean connectionStopped) {
        NetworkNode networkNode = mock(NetworkNode.class);
        PeerManager peerManager = mock(PeerManager.class);
        Connection connection = mock(OutboundConnection.class);
        when(connection.getStatistic()).thenReturn(mock(Statistic.class));
        when(connection.isStopped()).thenReturn(connectionStopped);
        NodeAddress address = new NodeAddress("peer.onion", 8000);
        when(connection.getPeersNodeAddressOptional()).thenReturn(Optional.of(address));
        doCallRealMethod().when(peerManager).handleConnectionFault(connection);
        SettableFuture<Connection> send = SettableFuture.create();
        send.setException(new SocketException("Connection closed before sending"));
        when(networkNode.sendMessage(eq(connection), any(Pong.class))).thenReturn(send);

        new KeepAliveManager(networkNode, peerManager).onMessage(new Ping(1, 0), connection);

        verify(peerManager, times(connectionStopped ? 0 : 1)).handleConnectionFault(address, connection);
    }
}
