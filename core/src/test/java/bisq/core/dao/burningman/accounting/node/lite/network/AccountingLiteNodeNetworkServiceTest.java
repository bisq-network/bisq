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

package bisq.core.dao.burningman.accounting.node.lite.network;

import bisq.core.dao.burningman.accounting.node.messages.GetAccountingBlocksRequest;
import bisq.core.dao.burningman.accounting.node.messages.GetAccountingBlocksResponse;
import bisq.core.testutil.ManualTimer;

import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.network.CloseConnectionReason;
import bisq.network.p2p.network.Connection;
import bisq.network.p2p.network.ConnectionClosedException;
import bisq.network.p2p.network.MessageListener;
import bisq.network.p2p.network.NetworkNode;
import bisq.network.p2p.network.OutboundConnection;
import bisq.network.p2p.peers.Broadcaster;
import bisq.network.p2p.peers.PeerManager;
import bisq.network.p2p.seed.SeedNodeRepository;

import bisq.common.UserThread;

import com.google.common.util.concurrent.SettableFuture;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountingLiteNodeNetworkServiceTest {
    private final NodeAddress address = new NodeAddress("seed.onion:8000");
    private final NodeAddress nextSeed = new NodeAddress("next.onion:8000");
    private final OutboundConnection dialed = mock(OutboundConnection.class);
    private final NetworkNode node = mock(NetworkNode.class);
    private final PeerManager peers = mock(PeerManager.class);
    private final SettableFuture<Connection> send = SettableFuture.create();
    private final AccountingLiteNodeNetworkService.Listener listener = mock(AccountingLiteNodeNetworkService.Listener.class);
    private AccountingLiteNodeNetworkService service;

    @BeforeEach
    void setUp() {
        UserThread.resetForTests();
        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        when(dialed.getPeersNodeAddressOptional()).thenReturn(Optional.of(address));
        when(peers.isSeedNode(dialed)).thenReturn(true);
        when(node.getConfirmedConnections()).thenReturn(Set.of(dialed));
        when(node.getAllConnections()).thenReturn(Set.of(dialed));
        when(node.sendMessage(eq(address), any(GetAccountingBlocksRequest.class))).thenReturn(send);
        SeedNodeRepository seeds = mock(SeedNodeRepository.class);
        when(seeds.getSeedNodeAddresses()).thenReturn(Set.of(address, nextSeed));
        service = new AccountingLiteNodeNetworkService(node, peers, mock(Broadcaster.class), seeds);
        service.addListener(listener);
    }

    @AfterEach
    void tearDown() {
        service.shutDown();
        ManualTimer.clear();
        UserThread.resetForTests();
    }

    @Test
    void closingAnotherConnectionAtTheSeedAddressKeepsTheRequest() {
        service.requestBlocks(100);
        send.set(dialed);
        Connection other = mock(Connection.class);
        when(other.getPeersNodeAddressOptional()).thenReturn(Optional.of(address));

        service.onDisconnect(CloseConnectionReason.TERMINATED, other);

        ArgumentCaptor<GetAccountingBlocksRequest> request = ArgumentCaptor.forClass(GetAccountingBlocksRequest.class);
        verify(node).sendMessage(eq(address), request.capture());
        ArgumentCaptor<MessageListener> handler = ArgumentCaptor.forClass(MessageListener.class);
        verify(node).addMessageListener(handler.capture());
        GetAccountingBlocksResponse response = new GetAccountingBlocksResponse(List.of(), request.getValue().getNonce(), "", new byte[0]);
        handler.getValue().onMessage(response, dialed);
        verify(listener).onRequestedBlocksReceived(response);
    }

    @Test
    void closeBeforeSendCompletionRetriesWithAnotherSeed() {
        when(peers.isSeedNode(nextSeed)).thenReturn(true);
        when(node.sendMessage(eq(nextSeed), any(GetAccountingBlocksRequest.class))).thenReturn(SettableFuture.create());

        service.requestBlocks(100);
        when(dialed.isStopped()).thenReturn(true);
        service.onDisconnect(CloseConnectionReason.TERMINATED, dialed);
        send.set(dialed);
        ManualTimer.latest().fire();

        verify(node).sendMessage(eq(nextSeed), any(GetAccountingBlocksRequest.class));
        verify(peers, never()).handleConnectionFault(address);
    }

    @Test
    void sendFailingOnAClosedSocketRetriesWithAnotherSeedWithoutAFault() {
        when(peers.isSeedNode(nextSeed)).thenReturn(true);
        when(node.sendMessage(eq(nextSeed), any(GetAccountingBlocksRequest.class))).thenReturn(SettableFuture.create());

        service.requestBlocks(100);
        when(dialed.isStopped()).thenReturn(true);
        send.setException(new ConnectionClosedException(dialed, null));
        ManualTimer.latest().fire();

        verify(node).sendMessage(eq(nextSeed), any(GetAccountingBlocksRequest.class));
        verify(peers, never()).handleConnectionFault(address);
    }
}
