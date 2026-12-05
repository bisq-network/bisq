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

import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.network.InboundConnection;
import bisq.network.p2p.network.NetworkNode;
import bisq.network.p2p.network.OutboundConnection;
import bisq.network.p2p.peers.PeerManager;

import bisq.common.UserThread;

import com.google.common.util.concurrent.SettableFuture;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RequestAccountingBlocksHandlerTest {
    @Test
    void onlyTheDialedAddressCanCompleteTheAccountingBlockRequest() {
        NodeAddress address = new NodeAddress("peer.onion", 9999);
        NetworkNode network = mock(NetworkNode.class);
        when(network.sendMessage(eq(address), any(GetAccountingBlocksRequest.class)))
                .thenReturn(SettableFuture.create());
        RequestAccountingBlocksHandler.Listener listener = mock(RequestAccountingBlocksHandler.Listener.class);
        RequestAccountingBlocksHandler handler = new RequestAccountingBlocksHandler(network, mock(PeerManager.class),
                address, 1, listener);
        try (var ignored = mockStatic(UserThread.class)) {
            handler.requestBlocks();
            var request = ArgumentCaptor.forClass(GetAccountingBlocksRequest.class);
            verify(network).sendMessage(eq(address), request.capture());
            var response = new GetAccountingBlocksResponse(List.of(), request.getValue().getNonce(), "", new byte[0]);

            InboundConnection inbound = mock(InboundConnection.class);
            when(inbound.getPeersNodeAddressOptional()).thenReturn(Optional.of(address));
            when(inbound.hasVerifiedOnionAddressProof()).thenReturn(true);
            handler.onMessage(response, inbound);
            verify(listener, never()).onComplete(any());

            OutboundConnection outbound = mock(OutboundConnection.class);
            when(outbound.getPeersNodeAddressOptional()).thenReturn(Optional.of(address));
            handler.onMessage(response, outbound);
            verify(listener).onComplete(response);
        }
    }
}
