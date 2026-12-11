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
import bisq.network.p2p.PrefixedSealedAndSignedMessage;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class ConnectionStateTest {
    private Connection connection;
    private ConnectionState connectionState;

    @BeforeEach
    public void setUp() {
        connection = mock(InboundConnection.class);
        when(connection.getPeersNodeAddressOptional())
                .thenReturn(Optional.of(new NodeAddress("peer.onion", 9999)));
        when(connection.hasVerifiedOnionAddressProof()).thenReturn(true);
        connectionState = new ConnectionState(connection);
    }

    // A received PrefixedSealedAndSignedMessage is not yet decrypted and verified when the connection listeners
    // are called, so it must not promote the connection. P2PService calls onDirectMessageVerified after
    // successful decryption and sender verification.
    @Test
    public void receivedPrefixedSealedAndSignedMessageDoesNotPromoteToDirectMsgPeer() {
        connectionState.onMessage(mock(PrefixedSealedAndSignedMessage.class), connection);

        assertEquals(PeerType.PEER, connectionState.getPeerType());
    }

    @Test
    public void sentPrefixedSealedAndSignedMessagePromotesToDirectMsgPeer() {
        connectionState.onMessageSent(mock(PrefixedSealedAndSignedMessage.class), connection);

        assertEquals(PeerType.DIRECT_MSG_PEER, connectionState.getPeerType());
    }

    @Test
    public void unprovenAddressDoesNotGainDirectPriorityAfterAValidDirectMessage() {
        when(connection.hasVerifiedOnionAddressProof()).thenReturn(false);

        connectionState.onDirectMessageVerified();
        assertEquals(PeerType.PEER, connectionState.getPeerType());

        connectionState.onMessageSent(mock(PrefixedSealedAndSignedMessage.class), connection);
        assertEquals(PeerType.PEER, connectionState.getPeerType());
    }

    @Test
    public void verifiedDirectMessagePromotesToDirectMsgPeer() {
        connectionState.onDirectMessageVerified();

        assertEquals(PeerType.DIRECT_MSG_PEER, connectionState.getPeerType());
    }
}
