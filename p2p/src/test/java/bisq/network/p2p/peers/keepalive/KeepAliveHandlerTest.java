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

import bisq.common.Timer;
import bisq.common.UserThread;

import com.google.common.util.concurrent.SettableFuture;

import javafx.beans.property.SimpleIntegerProperty;

import java.net.SocketException;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KeepAliveHandlerTest {
    // A send on a connection that is closing fails before its disconnect is reported. PeerManager
    // counts the fault of that connection when the disconnect arrives.
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedPingCountsAFaultOnlyForAnOpenConnection(boolean connectionStopped) {
        try (MockedStatic<UserThread> userThread = mockStatic(UserThread.class)) {
            userThread.when(() -> UserThread.runAfterRandomDelay(any(Runnable.class), anyLong(), anyLong(),
                    eq(TimeUnit.MILLISECONDS))).thenAnswer(invocation -> {
                invocation.<Runnable>getArgument(0).run();
                return mock(Timer.class);
            });
            NetworkNode networkNode = mock(NetworkNode.class);
            PeerManager peerManager = mock(PeerManager.class);
            Connection connection = mock(OutboundConnection.class);
            Statistic statistic = mock(Statistic.class);
            when(statistic.roundTripTimeProperty()).thenReturn(new SimpleIntegerProperty());
            when(connection.getStatistic()).thenReturn(statistic);
            when(connection.isStopped()).thenReturn(connectionStopped);
            NodeAddress address = new NodeAddress("peer.onion", 8000);
            when(connection.getPeersNodeAddressOptional()).thenReturn(Optional.of(address));
            doCallRealMethod().when(peerManager).handleConnectionFault(connection);
            SettableFuture<Connection> send = SettableFuture.create();
            send.setException(new SocketException("Connection closed before sending"));
            when(networkNode.sendMessage(eq(connection), any(Ping.class))).thenReturn(send);
            KeepAliveHandler.Listener listener = mock(KeepAliveHandler.Listener.class);

            new KeepAliveHandler(networkNode, peerManager, listener).sendPingAfterRandomDelay(connection);

            verify(peerManager, times(connectionStopped ? 0 : 1)).handleConnectionFault(address, connection);
            verify(listener).onFault(anyString());
        }
    }
}
