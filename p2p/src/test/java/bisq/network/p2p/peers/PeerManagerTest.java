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

package bisq.network.p2p.peers;

import bisq.network.p2p.MockNode;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.network.CloseConnectionReason;
import bisq.network.p2p.network.Connection;
import bisq.network.p2p.network.ConnectionState;
import bisq.network.p2p.network.InboundConnection;
import bisq.network.p2p.network.OutboundConnection;
import bisq.network.p2p.network.PeerType;
import bisq.network.p2p.network.RuleViolation;
import bisq.network.p2p.peers.peerexchange.Peer;
import bisq.network.p2p.seed.SeedNodeRepository;

import bisq.common.app.Capabilities;
import bisq.common.app.Capability;

import java.io.IOException;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class PeerManagerTest {
    private MockNode node;
    private int maxConnectionsPeer;
    private int maxConnectionsNonDirect;

    @BeforeEach
    public void setUp() throws IOException {
        node = new MockNode(2);
        maxConnectionsPeer = Math.max(4, (int) Math.round(node.getMaxConnections() * 1.3));
        maxConnectionsNonDirect = Math.max(8, (int) Math.round(node.getMaxConnections() * 1.7));
    }

    @AfterEach
    public void tearDown() {
        node.getPersistenceManager().shutdown();
    }

    @Test
    public void signedInboundAddressIsADialHintWithoutCapabilities() {
        Connection inbound = node.addInboundConnection(PeerType.PEER);
        when(inbound.getCapabilities()).thenReturn(new Capabilities());

        NodeAddress recipient = new NodeAddress("recipient.onion", 9999);
        NodeAddress address = inbound.getPeersNodeAddressOptional().orElseThrow();
        PeerManager manager = node.getPeerManager();
        assertTrue(manager.getPeersForExchange(recipient).isEmpty());

        when(inbound.hasVerifiedOnionAddressProof()).thenReturn(true);
        when(inbound.getCapabilities()).thenReturn(new Capabilities(Capability.BSQ_SWAP_OFFER));
        Set<Peer> advertised = manager.getPeersForExchange(recipient);
        assertEquals(Set.of(new Peer(address, new Capabilities())), advertised);
        assertTrue(advertised.iterator().next().getCapabilities().isEmpty());
        assertTrue(manager.getLivePeers().isEmpty());
        assertFalse(manager.peerHasCapability(address, Capability.BSQ_SWAP_OFFER));
        assertTrue(manager.getPeersForExchange(address).isEmpty());
        assertTrue(manager.getAllPeers().isEmpty());

        when(inbound.isStopped()).thenReturn(true);
        assertTrue(manager.getPeersForExchange(recipient).isEmpty());
    }

    @Test
    public void signedInboundSeedAddressIsNotADialHint() throws IOException {
        SeedNodeRepository seedNodeRepository = mock(SeedNodeRepository.class);
        NodeAddress seed = new NodeAddress("peer1.onion", 9999);
        when(seedNodeRepository.getSeedNodeAddresses()).thenReturn(Set.of(seed));
        node.getPersistenceManager().shutdown();
        node = new MockNode(2, seedNodeRepository);
        Connection seedInbound = node.addInboundConnection(PeerType.PEER);
        Connection peerInbound = node.addInboundConnection(PeerType.PEER);
        assertEquals(seed, seedInbound.getPeersNodeAddressOptional().orElseThrow());
        when(seedInbound.hasVerifiedOnionAddressProof()).thenReturn(true);
        when(peerInbound.hasVerifiedOnionAddressProof()).thenReturn(true);
        NodeAddress peer = peerInbound.getPeersNodeAddressOptional().orElseThrow();

        assertEquals(Set.of(new Peer(peer, new Capabilities())),
                node.getPeerManager().getPeersForExchange(new NodeAddress("recipient.onion", 9999)));
    }

    // A NetworkNode lists a new connection as confirmed before it notifies its listeners, so an outbound peer
    // has a live record next to its persisted one when the connection opens.
    @Test
    public void onlyAnOutboundConnectionCountsAsAConnectionToTheClaimedPeer() {
        Peer peer = new Peer(new NodeAddress("peer.onion", 8000), new Capabilities());
        PeerManager manager = node.getPeerManager();
        manager.getPersistedPeers().add(peer);
        peer.onDisconnect();

        Connection inbound = connectionTo(InboundConnection.class, peer.getNodeAddress());
        node.getConnections().add(inbound);
        manager.onConnection(inbound);
        assertEquals(1, peer.getFailedConnectionAttempts());

        Connection outbound = connectionTo(OutboundConnection.class, peer.getNodeAddress());
        node.getConnections().add(outbound);
        manager.onConnection(outbound);
        assertEquals(0, peer.getFailedConnectionAttempts());
    }

    @Test
    public void hintBudgetCountsOnlyDistinctAdditionalAddresses() {
        OutboundConnection outbound = node.addOutboundConnection(PeerType.PEER);
        NodeAddress known = outbound.getPeersNodeAddressOptional().orElseThrow();
        when(outbound.getCapabilities()).thenReturn(new Capabilities(Capability.BSQ_SWAP_OFFER));
        NodeAddress first = new NodeAddress("first.onion", 9999);
        NodeAddress second = new NodeAddress("second.onion", 9999);
        for (NodeAddress address : List.of(known, first, first, second)) {
            InboundConnection inbound = node.addInboundConnection(PeerType.PEER);
            when(inbound.hasVerifiedOnionAddressProof()).thenReturn(true);
            when(inbound.getPeersNodeAddressOptional()).thenReturn(Optional.of(address));
        }

        PeerManager manager = node.getPeerManager();
        NodeAddress recipient = new NodeAddress("recipient.onion", 9999);
        Set<Peer> peers = manager.getPeersForExchange(recipient);
        assertEquals(Set.of(known, first, second), peers.stream().map(Peer::getNodeAddress).collect(Collectors.toSet()));
        assertTrue(peers.stream().filter(peer -> peer.getNodeAddress().equals(known)).findFirst().orElseThrow()
                .getCapabilities().contains(Capability.BSQ_SWAP_OFFER));

        InboundConnection extra = node.addInboundConnection(PeerType.PEER);
        when(extra.hasVerifiedOnionAddressProof()).thenReturn(true);
        assertEquals(1 + manager.getMaxConnections(), manager.getPeersForExchange(recipient).size());
    }

    @Test
    public void testCheckMaxConnectionsNotExceeded() {
        for (int i = 0; i < 2; i++) {
            node.addInboundConnection(PeerType.PEER);
        }
        assertEquals(2, node.getNetworkNode().getAllConnections().size());

        assertFalse(node.getPeerManager().checkMaxConnections());

        node.getNetworkNode().getAllConnections().forEach(connection ->
                verify(connection, never()).shutDown(eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN), isA(Runnable.class)));
    }

    @Test
    public void testCheckMaxConnectionsExceededWithInboundPeers() throws InterruptedException {
        for (int i = 0; i < 3; i++) {
            node.addInboundConnection(PeerType.PEER);
        }
        assertEquals(3, node.getNetworkNode().getAllConnections().size());
        List<Connection> inboundSortedPeerConnections = node.getNetworkNode().getAllConnections().stream()
                .filter(e -> e instanceof InboundConnection)
                .filter(e -> e.getConnectionState().getPeerType() == PeerType.PEER)
                .sorted(Comparator.comparingLong(o -> o.getStatistic().getLastActivityTimestamp()))
                .collect(Collectors.toList());
        Connection oldestConnection = inboundSortedPeerConnections.remove(0);

        assertTrue(node.getPeerManager().checkMaxConnections());
        // Need to wait because the shutDownCompleteHandler calls
        // checkMaxConnections on the user thread after a delay
        Thread.sleep(500);

        verify(oldestConnection, times(1)).shutDown(
                eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN),
                isA(Runnable.class));
        inboundSortedPeerConnections.forEach(connection ->
                verify(connection, never()).shutDown(
                        eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN),
                        isA(Runnable.class)));
    }

    @Test
    void stoppedResponseWritesLeavePeerAccountingToTheDisconnect() {
        NodeAddress address = new NodeAddress("peer.onion", 8000);
        Peer peer = new Peer(address, new Capabilities());
        PeerManager manager = node.getPeerManager();
        manager.getPersistedPeers().add(peer);
        Connection socket = mock(OutboundConnection.class);
        when(socket.getPeersNodeAddressOptional()).thenReturn(Optional.of(address));
        when(socket.isStopped()).thenReturn(true);

        manager.handleConnectionFault(socket);
        assertEquals(0, peer.getFailedConnectionAttempts());
        manager.onDisconnect(CloseConnectionReason.SOCKET_CLOSED, socket);
        manager.handleConnectionFault(socket);
        assertEquals(1, peer.getFailedConnectionAttempts());
    }

    // A NetworkNode lists a new outbound connection as confirmed before it notifies its listeners, so the peer
    // has a live record next to its persisted one when the connection opens.
    @Test
    void outboundSessionsWithAPersistedPeerKeepItsRecord() {
        NodeAddress address = new NodeAddress("peer.onion", 8000);
        Peer peer = new Peer(address, new Capabilities());
        PeerManager manager = node.getPeerManager();
        manager.getPersistedPeers().add(peer);
        OutboundConnection socket = mock(OutboundConnection.class);
        when(socket.getPeersNodeAddressOptional()).thenReturn(Optional.of(address));
        when(socket.getCapabilities()).thenReturn(new Capabilities());
        when(socket.getConnectionState()).thenReturn(mock(ConnectionState.class));
        when(node.getNetworkNode().getConfirmedConnections()).thenReturn(Set.of(socket));

        for (int i = 0; i < 5; i++) {
            manager.onConnection(socket);
            manager.onDisconnect(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN, socket);
        }

        assertEquals(0, peer.getFailedConnectionAttempts());
        assertTrue(manager.getPersistedPeers().contains(peer));
    }

    @Test
    public void testCheckMaxConnectionsPeerLimitNotExceeded() {
        for (int i = 0; i < maxConnectionsPeer; i++) {
            node.addOutboundConnection(PeerType.PEER);
        }
        assertEquals(maxConnectionsPeer, node.getNetworkNode().getAllConnections().size());

        assertFalse(node.getPeerManager().checkMaxConnections());

        node.getNetworkNode().getAllConnections().forEach(connection ->
                verify(connection, never()).shutDown(eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN), isA(Runnable.class)));
    }

    @Test
    public void testCheckMaxConnectionsPeerLimitExceeded() throws InterruptedException {
        for (int i = 0; i < maxConnectionsPeer + 1; i++) {
            node.addOutboundConnection(PeerType.PEER);
        }
        assertEquals(maxConnectionsPeer + 1, node.getNetworkNode().getAllConnections().size());
        List<Connection> sortedPeerConnections = node.getNetworkNode().getAllConnections().stream()
                .filter(e -> e.getConnectionState().getPeerType() == PeerType.PEER)
                .sorted(Comparator.comparingLong(o -> o.getStatistic().getLastActivityTimestamp()))
                .collect(Collectors.toList());
        Connection oldestConnection = sortedPeerConnections.remove(0);

        assertTrue(node.getPeerManager().checkMaxConnections());
        // Need to wait because the shutDownCompleteHandler calls
        // checkMaxConnections on the user thread after a delay
        Thread.sleep(500);

        verify(oldestConnection, times(1)).shutDown(
                eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN),
                isA(Runnable.class));
        sortedPeerConnections.forEach(connection ->
                verify(connection, never()).shutDown(
                        eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN),
                        isA(Runnable.class)));
    }

    @Test
    public void testCheckMaxConnectionsNonDirectLimitNotExceeded() {
        for (int i = 0; i < maxConnectionsNonDirect; i++) {
            node.addOutboundConnection(PeerType.INITIAL_DATA_EXCHANGE);
        }
        assertEquals(maxConnectionsNonDirect, node.getNetworkNode().getAllConnections().size());

        assertFalse(node.getPeerManager().checkMaxConnections());

        node.getNetworkNode().getAllConnections().forEach(connection ->
                verify(connection, never()).shutDown(eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN), isA(Runnable.class)));
    }

    @Test
    public void testCheckMaxConnectionsNonDirectLimitExceeded() {
        OutboundConnection oldest = node.addOutboundConnection(PeerType.INITIAL_DATA_EXCHANGE);
        when(oldest.getConnectionState().getLastInitialDataMsgTimeStamp()).thenReturn(1L);
        for (int i = 0; i < maxConnectionsNonDirect; i++) {
            OutboundConnection peer = node.addOutboundConnection(PeerType.INITIAL_DATA_EXCHANGE);
            when(peer.getConnectionState().getLastInitialDataMsgTimeStamp()).thenReturn(2L);
        }
        assertEquals(maxConnectionsNonDirect + 1, node.getConnections().size());

        assertTrue(node.getPeerManager().checkMaxConnections());

        verify(oldest).shutDown(eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN), isA(Runnable.class));
        node.getConnections().stream().filter(connection -> connection != oldest).forEach(connection ->
                verify(connection, never()).shutDown(eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN), isA(Runnable.class)));
    }

    @Test
    public void inboundDirectMessageDoesNotDisplaceAnInboundBootstrapExchange() {
        InboundConnection direct = node.addInboundConnection(PeerType.DIRECT_MSG_PEER);
        for (int i = 0; i < maxConnectionsNonDirect; i++) {
            node.addInboundConnection(PeerType.INITIAL_DATA_EXCHANGE);
        }

        assertTrue(node.getPeerManager().checkMaxConnections());

        verify(direct).shutDown(eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN), isA(Runnable.class));
    }

    @Test
    public void testCheckMaxConnectionsExceededWithOutboundSeeds() {
        for (int i = 0; i < 3; i++) {
            node.addOutboundConnection(PeerType.INITIAL_DATA_EXCHANGE);
        }
        assertEquals(3, node.getNetworkNode().getAllConnections().size());

        assertFalse(node.getPeerManager().checkMaxConnections());

        node.getNetworkNode().getAllConnections().forEach(connection ->
                verify(connection, never()).shutDown(eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN), isA(Runnable.class)));
    }

    @Test
    public void inboundSenderVerificationFailurePreservesClaimedPeer() {
        NodeAddress address = new NodeAddress("peer.onion", 8000);
        PeerManager peerManager = node.getPeerManager();
        Peer peer = new Peer(address, new Capabilities());
        peerManager.getReportedPeers().add(peer);
        peerManager.getPersistedPeers().add(peer);
        Connection connection = mock(InboundConnection.class);
        when(connection.getPeersNodeAddressOptional()).thenReturn(Optional.of(address));
        when(connection.getRuleViolation()).thenReturn(RuleViolation.SENDER_VERIFICATION_FAILED);

        peerManager.onDisconnect(CloseConnectionReason.RULE_VIOLATION, connection);

        assertTrue(peerManager.getReportedPeers().contains(peer));
        assertTrue(peerManager.getPersistedPeers().contains(peer));
        assertEquals(0, peer.getFailedConnectionAttempts());
    }

    // On a dialed connection the claim comes from the service we reached, so the failure counts against it.
    @Test
    public void outboundSenderVerificationFailureRemovesPersistedPeer() {
        NodeAddress address = new NodeAddress("peer.onion", 8000);
        PeerManager peerManager = node.getPeerManager();
        peerManager.getPersistedPeers().add(new Peer(address, new Capabilities()));
        Connection connection = mock(OutboundConnection.class);
        when(connection.getPeersNodeAddressOptional()).thenReturn(Optional.of(address));
        when(connection.getRuleViolation()).thenReturn(RuleViolation.SENDER_VERIFICATION_FAILED);

        peerManager.onDisconnect(CloseConnectionReason.RULE_VIOLATION, connection);

        assertTrue(peerManager.getPersistedPeers().isEmpty());
    }

    // Inbound traffic cannot evict an outbound peer. If the
    // outBoundPeerTrigger is exceeded, an inbound DIRECT_MSG_PEER connection is closed before an outbound
    // PEER connection.
    @Test
    public void testCheckMaxConnectionsInboundDirectMsgPeerClosedBeforeOutboundPeer() throws InterruptedException {
        node.addInboundConnection(PeerType.DIRECT_MSG_PEER);
        for (int i = 0; i < maxConnectionsPeer; i++) {
            node.addOutboundConnection(PeerType.PEER);
        }
        assertEquals(maxConnectionsPeer + 1, node.getNetworkNode().getAllConnections().size());
        Connection inboundDirectMsgPeerConnection = node.getNetworkNode().getAllConnections().stream()
                .filter(e -> e instanceof InboundConnection)
                .findAny()
                .orElseThrow();
        List<Connection> outboundPeerConnections = node.getNetworkNode().getAllConnections().stream()
                .filter(e -> e instanceof OutboundConnection)
                .collect(Collectors.toList());

        assertTrue(node.getPeerManager().checkMaxConnections());
        // Need to wait because the shutDownCompleteHandler calls
        // checkMaxConnections on the user thread after a delay
        Thread.sleep(500);

        verify(inboundDirectMsgPeerConnection, times(1)).shutDown(
                eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN),
                isA(Runnable.class));
        outboundPeerConnections.forEach(connection ->
                verify(connection, never()).shutDown(
                        eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN),
                        isA(Runnable.class)));
    }

    @Test
    public void testCheckMaxConnectionsInboundDirectMsgPeerKeptBelowOutboundPeerTrigger() {
        node.addInboundConnection(PeerType.DIRECT_MSG_PEER);
        for (int i = 0; i < maxConnectionsPeer - 1; i++) {
            node.addOutboundConnection(PeerType.PEER);
        }
        assertEquals(maxConnectionsPeer, node.getNetworkNode().getAllConnections().size());

        assertFalse(node.getPeerManager().checkMaxConnections());

        node.getNetworkNode().getAllConnections().forEach(connection ->
                verify(connection, never()).shutDown(eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN), isA(Runnable.class)));
    }

    // Inbound connections cannot satisfy the minimum of outbound connections.
    @Test
    public void inboundConnectionsDoNotReplaceTheOutboundMinimum() throws IOException {
        useNodeWithMaxConnections(12);
        for (int i = 0; i < 12; i++) {
            node.addInboundConnection(PeerType.DIRECT_MSG_PEER);
        }
        for (int i = 0; i < 2; i++) {
            node.addOutboundConnection(PeerType.PEER);
        }
        assertEquals(3, node.getPeerManager().getMinOutboundConnections());
        assertFalse(node.getPeerManager().hasSufficientConnections());

        node.addOutboundConnection(PeerType.PEER);
        assertTrue(node.getPeerManager().hasSufficientConnections());
    }

    @Test
    public void inboundConnectionsCountTowardTheMinimumOfAllConnections() throws IOException {
        useNodeWithMaxConnections(12);
        for (int i = 0; i < 3; i++) {
            node.addOutboundConnection(PeerType.PEER);
        }
        for (int i = 0; i < 4; i++) {
            node.addInboundConnection(PeerType.PEER);
        }
        assertEquals(8, node.getPeerManager().getMinConnections());
        assertFalse(node.getPeerManager().hasSufficientConnections());

        InboundConnection closing = node.addInboundConnection(PeerType.PEER);
        when(closing.isStopped()).thenReturn(true);
        assertFalse(node.getPeerManager().hasSufficientConnections());

        node.addInboundConnection(PeerType.PEER);
        assertTrue(node.getPeerManager().hasSufficientConnections());
    }

    @Test
    public void outboundMinimumCountsDistinctLiveOutboundPeers() throws IOException {
        useNodeWithMaxConnections(8);
        for (int i = 0; i < 4; i++) {
            node.addInboundConnection(PeerType.PEER);
        }
        OutboundConnection first = node.addOutboundConnection(PeerType.PEER);
        OutboundConnection duplicate = node.addOutboundConnection(PeerType.PEER);
        Optional<NodeAddress> address = first.getPeersNodeAddressOptional();
        when(duplicate.getPeersNodeAddressOptional()).thenReturn(address);
        OutboundConnection closing = node.addOutboundConnection(PeerType.PEER);
        when(closing.isStopped()).thenReturn(true);

        assertEquals(2, node.getPeerManager().getMinOutboundConnections());
        assertEquals(6, node.getPeerManager().getMinConnections());
        assertFalse(node.getPeerManager().hasSufficientConnections());
        node.addOutboundConnection(PeerType.PEER);
        assertTrue(node.getPeerManager().hasSufficientConnections());
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 5, 10, 12, 20, 50})
    public void theOutboundMinimumNeverExceedsHalfOfALimitOfTwoOrMore(int maxConnections) throws IOException {
        useNodeWithMaxConnections(maxConnections);

        assertTrue(2 * node.getPeerManager().getMinOutboundConnections() <= maxConnections);
    }

    // No positive minimum is at most half of a limit of one connection. A minimum of 0 would let a single
    // inbound connection stop the node from dialing, so the minimum stays 1.
    @Test
    public void aSingleInboundConnectionDoesNotSatisfyANodeWithALimitOfOne() throws IOException {
        useNodeWithMaxConnections(1);
        node.addInboundConnection(PeerType.PEER);
        assertFalse(node.getPeerManager().hasSufficientConnections());

        node.addOutboundConnection(PeerType.PEER);
        assertTrue(node.getPeerManager().hasSufficientConnections());
    }

    // Each outbound connection is an inbound connection of its peer, and housekeeping closes inbound
    // connections above maxConnections. A network can only keep its connections if a node with as many
    // inbound as outbound connections at its limit stops dialing.
    @ParameterizedTest
    @ValueSource(ints = {2, 4, 12, 20})
    public void aNodeAtItsLimitWithAsManyInboundAsOutboundConnectionsStopsDialing(int maxConnections)
            throws IOException {
        useNodeWithMaxConnections(maxConnections);
        for (int i = 0; i < maxConnections / 2; i++) {
            node.addOutboundConnection(PeerType.PEER);
            node.addInboundConnection(PeerType.PEER);
        }

        assertTrue(node.getPeerManager().hasSufficientConnections());
        assertFalse(node.getPeerManager().checkMaxConnections());
    }

    @Test
    public void inboundBootstrapConnectionsCannotDisplaceAnOrdinaryOutboundPeer() {
        OutboundConnection outbound = node.addOutboundConnection(PeerType.PEER);
        for (int i = 0; i < maxConnectionsPeer; i++) {
            node.addInboundConnection(PeerType.INITIAL_DATA_EXCHANGE);
        }

        node.getPeerManager().checkMaxConnections();

        verify(outbound, never()).shutDown(eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN), isA(Runnable.class));
    }

    @Test
    public void inboundBootstrapConnectionsAreTrimmedBeforeAnOutboundSeedExchange() {
        OutboundConnection seed = node.addOutboundConnection(PeerType.INITIAL_DATA_EXCHANGE);
        when(seed.getConnectionState().isSeedNode()).thenReturn(true);
        InboundConnection oldestInbound = node.addInboundConnection(PeerType.INITIAL_DATA_EXCHANGE);
        when(seed.getConnectionState().getLastInitialDataMsgTimeStamp()).thenReturn(1L);
        when(oldestInbound.getConnectionState().getLastInitialDataMsgTimeStamp()).thenReturn(2L);
        for (int i = 1; i < maxConnectionsNonDirect; i++) {
            InboundConnection inbound = node.addInboundConnection(PeerType.INITIAL_DATA_EXCHANGE);
            when(inbound.getConnectionState().getLastInitialDataMsgTimeStamp()).thenReturn(3L);
        }

        assertTrue(node.getPeerManager().checkMaxConnections());

        verify(oldestInbound).shutDown(eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN), isA(Runnable.class));
        verify(seed, never()).shutDown(eq(CloseConnectionReason.TOO_MANY_CONNECTIONS_OPEN), isA(Runnable.class));
    }

    @Test
    public void inboundDisconnectKeepsTheClaimedAddressInPeerLists() {
        Peer peer = new Peer(new NodeAddress("peer.onion", 8000), new Capabilities());
        PeerManager manager = node.getPeerManager();
        manager.getPersistedPeers().add(peer);
        manager.getReportedPeers().add(peer);
        Connection connection = mock(InboundConnection.class);
        when(connection.getPeersNodeAddressOptional()).thenReturn(Optional.of(peer.getNodeAddress()));
        when(connection.getRuleViolation()).thenReturn(RuleViolation.DECRYPTION_FAILED);

        manager.onDisconnect(CloseConnectionReason.RULE_VIOLATION, connection);

        assertTrue(manager.getPersistedPeers().contains(peer));
        assertTrue(manager.getReportedPeers().contains(peer));
    }

    // The first message above 10 MB closes the connection for the rule violation MAX_MSG_SIZE_EXCEEDED (see
    // ConnectionTest). The peer is then removed from the persisted peers, also an honest peer of an earlier version.
    @Test
    public void testRuleViolationRemovesPersistedPeer() {
        NodeAddress peersNodeAddress = new NodeAddress("peer.onion", 8000);
        PeerManager peerManager = node.getPeerManager();
        peerManager.getPersistedPeers().add(new Peer(peersNodeAddress, new Capabilities()));
        Connection connection = mock(OutboundConnection.class);
        when(connection.getPeersNodeAddressOptional()).thenReturn(Optional.of(peersNodeAddress));
        when(connection.getRuleViolation()).thenReturn(RuleViolation.MAX_MSG_SIZE_EXCEEDED);

        peerManager.onDisconnect(CloseConnectionReason.RULE_VIOLATION, connection);

        assertTrue(peerManager.getPersistedPeers().isEmpty());
    }

    // A connection which ends without a rule violation, for example at the end of the stream, keeps the persisted peer
    @Test
    public void testTerminatedConnectionKeepsPersistedPeer() {
        NodeAddress peersNodeAddress = new NodeAddress("peer.onion", 8000);
        PeerManager peerManager = node.getPeerManager();
        Peer persistedPeer = new Peer(peersNodeAddress, new Capabilities());
        peerManager.getPersistedPeers().add(persistedPeer);
        Connection connection = mock(OutboundConnection.class);
        when(connection.getPeersNodeAddressOptional()).thenReturn(Optional.of(peersNodeAddress));

        peerManager.onDisconnect(CloseConnectionReason.TERMINATED, connection);

        assertTrue(peerManager.getPersistedPeers().contains(persistedPeer));
    }

    private static Connection connectionTo(Class<? extends Connection> connectionClass, NodeAddress address) {
        Connection connection = mock(connectionClass);
        when(connection.getPeersNodeAddressOptional()).thenReturn(Optional.of(address));
        when(connection.getConnectionState()).thenReturn(mock(ConnectionState.class));
        when(connection.getCapabilities()).thenReturn(new Capabilities());
        return connection;
    }

    private void useNodeWithMaxConnections(int maxConnections) throws IOException {
        node.getPersistenceManager().shutdown();
        node = new MockNode(maxConnections);
    }
}
