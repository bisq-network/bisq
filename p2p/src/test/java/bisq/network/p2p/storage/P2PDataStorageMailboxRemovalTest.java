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

package bisq.network.p2p.storage;

import bisq.network.crypto.EncryptionService;
import bisq.network.p2p.DecryptedMessageWithPubKey;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.PrefixedSealedAndSignedMessage;
import bisq.network.p2p.TestUtils;
import bisq.network.p2p.mailbox.IgnoredMailboxService;
import bisq.network.p2p.mailbox.MailboxMessageService;
import bisq.network.p2p.mocks.MockMailboxPayload;
import bisq.network.p2p.network.Connection;
import bisq.network.p2p.network.NetworkNode;
import bisq.network.p2p.peers.PeerManager;
import bisq.network.p2p.peers.getdata.messages.GetDataResponse;
import bisq.network.p2p.storage.messages.AddDataMessage;
import bisq.network.p2p.storage.messages.BroadcastMessage;
import bisq.network.p2p.storage.messages.RemoveMailboxDataMessage;
import bisq.network.p2p.storage.payload.MailboxStoragePayload;
import bisq.network.p2p.storage.payload.ProtectedMailboxStorageEntry;

import bisq.common.app.Version;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.SealedAndSigned;
import bisq.common.persistence.PersistenceManager;

import java.security.KeyPair;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The receiver of a mailbox entry removes it from the network as soon as it got it. Its removal must replace the add on
// the nodes which hold the add, also when the entry reaches the receiver while it runs.
public class P2PDataStorageMailboxRemovalTest {
    private static final NodeAddress SENDER = new NodeAddress("sender.onion", 9999);
    private static final NodeAddress RECEIVER = new NodeAddress("receiver.onion", 9999);
    private static final NodeAddress RELAY = new NodeAddress("relay.onion", 9999);

    private TestState receiver;
    private TestState relay;
    private KeyPair receiverKeys;
    private MailboxStoragePayload payload;
    private ProtectedMailboxStorageEntry addedEntry;
    private final List<String> receivedMessages = new ArrayList<>();

    @BeforeEach
    public void setUp() throws Exception {
        // The hash of the payload needs the message version
        Version.setBaseCryptoNetworkId(1);
        receiver = new TestState();
        relay = new TestState();
        receiverKeys = TestUtils.generateKeyPair();
        KeyPair senderKeys = TestUtils.generateKeyPair();

        payload = TestState.buildMailboxStoragePayload(senderKeys.getPublic(), receiverKeys.getPublic());
        PrefixedSealedAndSignedMessage prefixedSealedAndSignedMessage = mock(PrefixedSealedAndSignedMessage.class);
        SealedAndSigned sealedAndSigned = mock(SealedAndSigned.class);
        when(payload.getPrefixedSealedAndSignedMessage()).thenReturn(prefixedSealedAndSignedMessage);
        when(prefixedSealedAndSignedMessage.getUid()).thenReturn("uid");
        when(prefixedSealedAndSignedMessage.getSenderNodeAddress()).thenReturn(SENDER);
        when(prefixedSealedAndSignedMessage.getSealedAndSigned()).thenReturn(sealedAndSigned);
        EncryptionService encryptionService = mock(EncryptionService.class);
        when(encryptionService.decryptAndVerify(sealedAndSigned)).thenReturn(new DecryptedMessageWithPubKey(
                new MockMailboxPayload("trade message", SENDER),
                senderKeys.getPublic()));

        // The sender stores the entry for the receiver, which was offline, and the relay holds it
        addedEntry = relay.mockedStorage.getMailboxDataWithSignedSeqNr(payload, senderKeys, receiverKeys.getPublic());
        relay.mockedStorage.onMessage(new AddDataMessage(addedEntry), connectionFrom(SENDER));
        assertTrue(relay.mockedStorage.getMap().containsKey(hashOfPayload()));

        startMailboxMessageService(encryptionService);
    }

    @Test
    public void removalOfAnEntryReceivedLiveReplacesTheAddOnANodeWhichHoldsIt() {
        receiver.mockedStorage.onMessage(new AddDataMessage(addedEntry), connectionFrom(RELAY));

        assertEquals(List.of("trade message"), receivedMessages);
        List<BroadcastMessage> broadcasts = broadcastsOf(receiver);
        assertEquals(List.of(AddDataMessage.class, RemoveMailboxDataMessage.class),
                broadcasts.stream().map(Object::getClass).collect(Collectors.toList()));
        assertRemovalReplacesTheAddAtTheRelay(broadcasts);
    }

    @Test
    public void removalOfAnEntryFromADataResponseReplacesTheAddOnANodeWhichHoldsIt() {
        GetDataResponse getDataResponse = new GetDataResponse(Set.of(addedEntry), Collections.emptySet(), 1,
                true, false);

        receiver.mockedStorage.processGetDataResponse(getDataResponse, RELAY, false);

        assertEquals(List.of("trade message"), receivedMessages);
        List<BroadcastMessage> broadcasts = broadcastsOf(receiver);
        assertEquals(List.of(RemoveMailboxDataMessage.class),
                broadcasts.stream().map(Object::getClass).collect(Collectors.toList()));
        assertRemovalReplacesTheAddAtTheRelay(broadcasts);
    }

    private void assertRemovalReplacesTheAddAtTheRelay(List<BroadcastMessage> receiverBroadcasts) {
        ProtectedMailboxStorageEntry removal = receiverBroadcasts.stream()
                .filter(message -> message instanceof RemoveMailboxDataMessage)
                .map(message -> ((RemoveMailboxDataMessage) message).getProtectedMailboxStorageEntry())
                .findFirst()
                .orElseThrow();
        assertEquals(1, addedEntry.getSequenceNumber());
        assertEquals(2, removal.getSequenceNumber());
        assertFalse(receiver.mockedStorage.getMap().containsKey(hashOfPayload()));

        receiverBroadcasts.forEach(message -> relay.mockedStorage.onMessage(message, connectionFrom(RECEIVER)));

        assertFalse(relay.mockedStorage.getMap().containsKey(hashOfPayload()));
        verify(relay.mockBroadcaster).broadcast(any(RemoveMailboxDataMessage.class), nullable(NodeAddress.class));
    }

    @SuppressWarnings("unchecked")
    private void startMailboxMessageService(EncryptionService encryptionService) {
        NetworkNode networkNode = mock(NetworkNode.class);
        when(networkNode.getNodeAddress()).thenReturn(RECEIVER);
        KeyRing keyRing = mock(KeyRing.class);
        when(keyRing.getSignatureKeyPair()).thenReturn(receiverKeys);
        when(keyRing.getPubKeyRing()).thenReturn(mock(PubKeyRing.class));
        MailboxMessageService mailboxMessageService = new MailboxMessageService(networkNode,
                mock(PeerManager.class),
                receiver.mockedStorage,
                encryptionService,
                mock(IgnoredMailboxService.class),
                mock(PersistenceManager.class),
                keyRing,
                receiver.clockFake,
                false);
        mailboxMessageService.addDecryptedMailboxListener((decryptedMessageWithPubKey, sender) ->
                receivedMessages.add(((MockMailboxPayload) decryptedMessageWithPubKey.getNetworkEnvelope()).msg));
        // The order of P2PService once the node is bootstrapped
        mailboxMessageService.onBootstrapped();
        mailboxMessageService.onAllServicesInitialized();
        mailboxMessageService.initAfterBootstrapped();
    }

    private P2PDataStorage.ByteArray hashOfPayload() {
        return P2PDataStorage.get32ByteHashAsByteArray(payload);
    }

    private static List<BroadcastMessage> broadcastsOf(TestState node) {
        return mockingDetails(node.mockBroadcaster).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("broadcast"))
                .map(invocation -> (BroadcastMessage) invocation.getArgument(0))
                .collect(Collectors.toList());
    }

    private static Connection connectionFrom(NodeAddress peer) {
        Connection connection = mock(Connection.class);
        when(connection.getPeersNodeAddressOptional()).thenReturn(Optional.of(peer));
        return connection;
    }
}
