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

package bisq.core.network.p2p.inventory;

import bisq.core.network.p2p.inventory.messages.GetInventoryResponse;
import bisq.core.network.p2p.inventory.model.InventoryItem;
import bisq.core.testutil.ManualTimer;

import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.network.CloseConnectionReason;
import bisq.network.p2p.network.Connection;
import bisq.network.p2p.network.InboundConnection;
import bisq.network.p2p.network.OutboundConnection;
import bisq.network.p2p.network.NetworkNode;

import bisq.common.UserThread;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GetInventoryRequesterTest {
    private final NodeAddress peer = new NodeAddress("peer.onion:8000");
    private final Connection inbound = mock(InboundConnection.class);
    private final Connection outbound = mock(OutboundConnection.class);
    private final NetworkNode node = mock(NetworkNode.class);
    private final List<Map<InventoryItem, String>> inventories = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();
    private final GetInventoryRequester requester = new GetInventoryRequester(node, peer, inventories::add, errors::add);

    @BeforeEach
    void setUp() {
        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        when(inbound.hasVerifiedOnionAddressProof()).thenReturn(true);
        when(inbound.getPeersNodeAddressOptional()).thenReturn(Optional.of(peer));
        when(outbound.getPeersNodeAddressOptional()).thenReturn(Optional.of(peer));
        requester.request();
    }

    @AfterEach
    void tearDown() {
        requester.shutDown();
        ManualTimer.clear();
        UserThread.resetForTests();
    }

    @Test
    void inventoryIsDeliveredOnlyFromTheDialedPeer() {
        GetInventoryResponse response = new GetInventoryResponse(Map.of(InventoryItem.Filter, "1"));
        requester.onMessage(response, inbound);
        assertTrue(inventories.isEmpty());
        verify(node, never()).removeMessageListener(requester);

        requester.onMessage(response, outbound);
        assertEquals(List.of(response.getInventory()), inventories);
        verify(node).removeMessageListener(requester);
    }

    @Test
    void onlyAnOutboundDisconnectEndsTheRequest() {
        requester.onDisconnect(CloseConnectionReason.RESET, inbound);
        assertTrue(errors.isEmpty());
        verify(node, never()).removeMessageListener(requester);

        requester.onDisconnect(CloseConnectionReason.RESET, outbound);
        assertEquals(1, errors.size());
        verify(node).removeMessageListener(requester);
    }
}
