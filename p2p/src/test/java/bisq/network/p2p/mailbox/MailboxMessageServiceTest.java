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

package bisq.network.p2p.mailbox;

import bisq.network.crypto.EncryptionService;
import bisq.network.p2p.DecryptedMessageWithPubKey;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.PrefixedSealedAndSignedMessage;
import bisq.network.p2p.SendMailboxMessageListener;
import bisq.network.p2p.TestUtils;
import bisq.network.p2p.mocks.MockMailboxPayload;
import bisq.network.p2p.mocks.MockSignaturePubKeyProvidingMailboxPayload;
import bisq.network.p2p.network.Connection;
import bisq.network.p2p.network.NetworkNode;
import bisq.network.p2p.peers.BroadcastHandler;
import bisq.network.p2p.peers.PeerManager;
import bisq.network.p2p.storage.P2PDataStorage;
import bisq.network.p2p.storage.payload.MailboxStoragePayload;
import bisq.network.p2p.storage.payload.ProtectedMailboxStorageEntry;
import bisq.network.p2p.storage.payload.ProtectedStorageEntry;

import bisq.common.crypto.KeyRing;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.SealedAndSigned;
import bisq.common.persistence.PersistenceManager;
import bisq.common.proto.network.NetworkEnvelope;

import com.google.common.util.concurrent.SettableFuture;

import java.net.SocketException;

import java.security.KeyPair;
import java.security.PublicKey;

import java.time.Clock;

import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class MailboxMessageServiceTest {
    private static final NodeAddress MY_NODE_ADDRESS = new NodeAddress("my.onion", 9999);
    private static final NodeAddress PEER_NODE_ADDRESS = new NodeAddress("peer.onion", 9999);
    private static final NodeAddress OTHER_SENDER = new NodeAddress("other.onion", 9999);

    @Test
    public void failedDirectSendAddsTheEncryptedMessageToMailboxStorage() throws Exception {
        NetworkNode networkNode = mock(NetworkNode.class);
        when(networkNode.getNodeAddress()).thenReturn(MY_NODE_ADDRESS);
        when(networkNode.getAllConnections()).thenReturn(Set.of(mock(Connection.class)));
        SettableFuture<Connection> send = SettableFuture.create();
        when(networkNode.sendMessage(eq(PEER_NODE_ADDRESS), any(PrefixedSealedAndSignedMessage.class))).thenReturn(send);
        KeyPair senderKey = TestUtils.generateKeyPair();
        PublicKey receiverKey = TestUtils.generateKeyPair().getPublic();
        PubKeyRing receiver = mock(PubKeyRing.class);
        when(receiver.getSignaturePubKey()).thenReturn(receiverKey);
        EncryptionService encryption = mock(EncryptionService.class);
        MockMailboxPayload payload = new MockMailboxPayload("msg", MY_NODE_ADDRESS);
        when(encryption.encryptAndSign(receiver, payload)).thenReturn(mock(SealedAndSigned.class));
        P2PDataStorage storage = mock(P2PDataStorage.class);
        ProtectedMailboxStorageEntry entry = mock(ProtectedMailboxStorageEntry.class);
        when(storage.getMailboxDataWithSignedSeqNr(any(MailboxStoragePayload.class), eq(senderKey), eq(receiverKey)))
                .thenReturn(entry);
        when(storage.addProtectedStorageEntry(eq(entry), eq(MY_NODE_ADDRESS), any(BroadcastHandler.Listener.class)))
                .thenReturn(true);
        MailboxMessageService service = newMailboxMessageService(networkNode, storage, encryption, keyRing(senderKey));
        service.onBootstrapped();
        SendMailboxMessageListener listener = mock(SendMailboxMessageListener.class);

        service.sendEncryptedMailboxMessage(PEER_NODE_ADDRESS, receiver, payload, listener);
        send.setException(new SocketException("Connection closed before sending"));

        verify(storage).addProtectedStorageEntry(eq(entry), eq(MY_NODE_ADDRESS), any(BroadcastHandler.Listener.class));
        verify(listener, never()).onArrived();
    }

    @Test
    public void sendEncryptedMailboxMessageFailsBeforeEncryptionWhenPayloadSenderDoesNotMatchLocalNode()
            throws Exception {
        NetworkNode networkNode = mock(NetworkNode.class);
        when(networkNode.getNodeAddress()).thenReturn(MY_NODE_ADDRESS);
        when(networkNode.getAllConnections()).thenReturn(Set.of(mock(Connection.class)));
        EncryptionService encryptionService = mock(EncryptionService.class);
        MailboxMessageService mailboxMessageService = newMailboxMessageService(networkNode, encryptionService);
        mailboxMessageService.onBootstrapped();
        SendMailboxMessageListener listener = mock(SendMailboxMessageListener.class);
        PubKeyRing peersPubKeyRing = mock(PubKeyRing.class);

        mailboxMessageService.sendEncryptedMailboxMessage(PEER_NODE_ADDRESS,
                peersPubKeyRing,
                new MockMailboxPayload("msg", OTHER_SENDER),
                listener);

        verify(listener).onFault("Sender node address of payload is not matching our node address");
        verify(encryptionService, never()).encryptAndSign(any(PubKeyRing.class), any(NetworkEnvelope.class));
        verify(networkNode, never()).sendMessage(any(NodeAddress.class), any(PrefixedSealedAndSignedMessage.class));
    }

    @Test
    public void sendEncryptedMailboxMessageFailsBeforeEncryptionWhenPayloadSenderSignaturePubKeyDoesNotMatchLocalKey()
            throws Exception {
        NetworkNode networkNode = mock(NetworkNode.class);
        when(networkNode.getNodeAddress()).thenReturn(MY_NODE_ADDRESS);
        when(networkNode.getAllConnections()).thenReturn(Set.of(mock(Connection.class)));
        EncryptionService encryptionService = mock(EncryptionService.class);
        KeyPair signatureKeyPair = TestUtils.generateKeyPair();
        MailboxMessageService mailboxMessageService = newMailboxMessageService(networkNode,
                encryptionService,
                keyRing(signatureKeyPair));
        mailboxMessageService.onBootstrapped();
        SendMailboxMessageListener listener = mock(SendMailboxMessageListener.class);
        PubKeyRing peersPubKeyRing = mock(PubKeyRing.class);

        mailboxMessageService.sendEncryptedMailboxMessage(PEER_NODE_ADDRESS,
                peersPubKeyRing,
                new MockSignaturePubKeyProvidingMailboxPayload("msg",
                        MY_NODE_ADDRESS,
                        TestUtils.generateKeyPair().getPublic()),
                listener);

        verify(listener).onFault("Sender signature pubkey of payload is not matching our signature pubkey");
        verify(encryptionService, never()).encryptAndSign(any(PubKeyRing.class), any(NetworkEnvelope.class));
        verify(networkNode, never()).sendMessage(any(NodeAddress.class), any(PrefixedSealedAndSignedMessage.class));
    }

    @Test
    public void onAddedRemovesInvalidDecryptedMailboxMessageFromNetwork() throws Exception {
        NetworkNode networkNode = mock(NetworkNode.class);
        when(networkNode.getNodeAddress()).thenReturn(MY_NODE_ADDRESS);
        P2PDataStorage p2PDataStorage = mock(P2PDataStorage.class);
        EncryptionService encryptionService = mock(EncryptionService.class);
        KeyRing keyRing = mock(KeyRing.class);
        KeyPair signatureKeyPair = TestUtils.generateKeyPair();
        when(keyRing.getSignatureKeyPair()).thenReturn(signatureKeyPair);
        PublicKey receiversPubKey = TestUtils.generateKeyPair().getPublic();

        ProtectedMailboxStorageEntry protectedMailboxStorageEntry = mock(ProtectedMailboxStorageEntry.class);
        ProtectedMailboxStorageEntry updatedEntry = mock(ProtectedMailboxStorageEntry.class);
        MailboxStoragePayload mailboxStoragePayload = mock(MailboxStoragePayload.class);
        PrefixedSealedAndSignedMessage prefixedSealedAndSignedMessage = mock(PrefixedSealedAndSignedMessage.class);
        SealedAndSigned sealedAndSigned = mock(SealedAndSigned.class);

        when(protectedMailboxStorageEntry.getMailboxStoragePayload()).thenReturn(mailboxStoragePayload);
        when(protectedMailboxStorageEntry.getProtectedStoragePayload()).thenReturn(mailboxStoragePayload);
        when(protectedMailboxStorageEntry.getReceiversPubKey()).thenReturn(receiversPubKey);
        when(mailboxStoragePayload.getPrefixedSealedAndSignedMessage()).thenReturn(prefixedSealedAndSignedMessage);
        when(mailboxStoragePayload.encodeCanonical()).thenReturn("mailboxPayload".getBytes(StandardCharsets.UTF_8));
        when(prefixedSealedAndSignedMessage.getUid()).thenReturn("uid");
        when(prefixedSealedAndSignedMessage.getSenderNodeAddress()).thenReturn(PEER_NODE_ADDRESS);
        when(prefixedSealedAndSignedMessage.getSealedAndSigned()).thenReturn(sealedAndSigned);
        when(encryptionService.decryptAndVerify(sealedAndSigned)).thenReturn(new DecryptedMessageWithPubKey(
                new MockMailboxPayload("msg", OTHER_SENDER),
                TestUtils.generateKeyPair().getPublic()));
        when(p2PDataStorage.getMailboxDataWithSignedSeqNr(mailboxStoragePayload,
                signatureKeyPair,
                receiversPubKey)).thenReturn(updatedEntry);
        P2PDataStorage.ByteArray hashOfPayload = P2PDataStorage.get32ByteHashAsByteArray(mailboxStoragePayload);
        Map<P2PDataStorage.ByteArray, ProtectedStorageEntry> map = new HashMap<>();
        map.put(hashOfPayload, protectedMailboxStorageEntry);
        when(p2PDataStorage.getMap()).thenReturn(map);
        when(p2PDataStorage.remove(updatedEntry, MY_NODE_ADDRESS)).thenReturn(true);
        MailboxMessageService mailboxMessageService = newMailboxMessageService(networkNode,
                p2PDataStorage,
                encryptionService,
                keyRing);
        mailboxMessageService.onBootstrapped();
        mailboxMessageService.onAllServicesInitialized();

        mailboxMessageService.onAdded(Set.of(protectedMailboxStorageEntry));

        verify(p2PDataStorage).remove(updatedEntry, MY_NODE_ADDRESS);
    }

    // The trade protocols wait for this before they act on the state from their startup mailbox messages. With more
    // than one entry, the entries are decrypted on another thread and reach the listeners later.
    @Test
    public void startupMessagesHandledRunsAfterTheStartupMessagesReachedTheListeners() throws Exception {
        NetworkNode networkNode = mock(NetworkNode.class);
        when(networkNode.getNodeAddress()).thenReturn(MY_NODE_ADDRESS);
        P2PDataStorage p2PDataStorage = mock(P2PDataStorage.class);
        EncryptionService encryptionService = mock(EncryptionService.class);
        Map<P2PDataStorage.ByteArray, ProtectedStorageEntry> map = new HashMap<>();
        for (String uid : List.of("uid-1", "uid-2")) {
            ProtectedMailboxStorageEntry entry = mailboxEntryFromPeer(uid, encryptionService);
            map.put(P2PDataStorage.get32ByteHashAsByteArray(entry.getMailboxStoragePayload()), entry);
        }
        when(p2PDataStorage.getMap()).thenReturn(map);
        MailboxMessageService mailboxMessageService = newMailboxMessageService(networkNode,
                p2PDataStorage,
                encryptionService,
                keyRing(TestUtils.generateKeyPair()));
        List<String> events = new CopyOnWriteArrayList<>();
        CountDownLatch handled = new CountDownLatch(1);
        mailboxMessageService.addDecryptedMailboxListener((message, sender) -> events.add("message"));
        mailboxMessageService.runOnceStartupMessagesHandled(() -> {
            events.add("handled");
            handled.countDown();
        });

        mailboxMessageService.onBootstrapped();
        mailboxMessageService.onAllServicesInitialized();
        mailboxMessageService.initAfterBootstrapped();

        assertTrue(handled.await(10, TimeUnit.SECONDS));
        assertEquals(List.of("message", "message", "handled"), events);
    }

    @Test
    public void startupMessagesHandledRunsAtOnceOnceTheStartupMessagesAreHandled() throws Exception {
        NetworkNode networkNode = mock(NetworkNode.class);
        when(networkNode.getNodeAddress()).thenReturn(MY_NODE_ADDRESS);
        P2PDataStorage p2PDataStorage = mock(P2PDataStorage.class);
        when(p2PDataStorage.getMap()).thenReturn(new HashMap<>());
        MailboxMessageService mailboxMessageService = newMailboxMessageService(networkNode,
                p2PDataStorage,
                mock(EncryptionService.class),
                keyRing(TestUtils.generateKeyPair()));
        List<String> events = new ArrayList<>();
        mailboxMessageService.runOnceStartupMessagesHandled(() -> events.add("before"));

        mailboxMessageService.onBootstrapped();
        mailboxMessageService.onAllServicesInitialized();
        assertTrue(events.isEmpty());
        mailboxMessageService.initAfterBootstrapped();
        mailboxMessageService.runOnceStartupMessagesHandled(() -> events.add("after"));

        assertEquals(List.of("before", "after"), events);
    }

    private static ProtectedMailboxStorageEntry mailboxEntryFromPeer(String uid, EncryptionService encryptionService)
            throws Exception {
        ProtectedMailboxStorageEntry protectedMailboxStorageEntry = mock(ProtectedMailboxStorageEntry.class);
        MailboxStoragePayload mailboxStoragePayload = mock(MailboxStoragePayload.class);
        PrefixedSealedAndSignedMessage prefixedSealedAndSignedMessage = mock(PrefixedSealedAndSignedMessage.class);
        SealedAndSigned sealedAndSigned = mock(SealedAndSigned.class);
        when(protectedMailboxStorageEntry.getMailboxStoragePayload()).thenReturn(mailboxStoragePayload);
        when(protectedMailboxStorageEntry.getProtectedStoragePayload()).thenReturn(mailboxStoragePayload);
        when(protectedMailboxStorageEntry.getReceiversPubKey()).thenReturn(TestUtils.generateKeyPair().getPublic());
        when(mailboxStoragePayload.getPrefixedSealedAndSignedMessage()).thenReturn(prefixedSealedAndSignedMessage);
        when(mailboxStoragePayload.encodeCanonical()).thenReturn(uid.getBytes(StandardCharsets.UTF_8));
        when(prefixedSealedAndSignedMessage.getUid()).thenReturn(uid);
        when(prefixedSealedAndSignedMessage.getSenderNodeAddress()).thenReturn(PEER_NODE_ADDRESS);
        when(prefixedSealedAndSignedMessage.getSealedAndSigned()).thenReturn(sealedAndSigned);
        when(encryptionService.decryptAndVerify(sealedAndSigned)).thenReturn(new DecryptedMessageWithPubKey(
                new MockMailboxPayload(uid, PEER_NODE_ADDRESS),
                TestUtils.generateKeyPair().getPublic()));
        return protectedMailboxStorageEntry;
    }

    @SuppressWarnings("unchecked")
    private static MailboxMessageService newMailboxMessageService(NetworkNode networkNode,
                                                                  EncryptionService encryptionService) {
        KeyRing keyRing = mock(KeyRing.class);
        when(keyRing.getPubKeyRing()).thenReturn(mock(PubKeyRing.class));
        return newMailboxMessageService(networkNode, encryptionService, keyRing);
    }

    private static MailboxMessageService newMailboxMessageService(NetworkNode networkNode,
                                                                  EncryptionService encryptionService,
                                                                  KeyRing keyRing) {
        return newMailboxMessageService(networkNode, mock(P2PDataStorage.class), encryptionService, keyRing);
    }

    @SuppressWarnings("unchecked")
    private static MailboxMessageService newMailboxMessageService(NetworkNode networkNode,
                                                                  P2PDataStorage p2PDataStorage,
                                                                  EncryptionService encryptionService,
                                                                  KeyRing keyRing) {
        return new MailboxMessageService(networkNode,
                mock(PeerManager.class),
                p2PDataStorage,
                encryptionService,
                mock(IgnoredMailboxService.class),
                mock(PersistenceManager.class),
                keyRing,
                Clock.systemUTC(),
                false);
    }

    private static KeyRing keyRing(KeyPair signatureKeyPair) {
        KeyRing keyRing = mock(KeyRing.class);
        when(keyRing.getPubKeyRing()).thenReturn(mock(PubKeyRing.class));
        when(keyRing.getSignatureKeyPair()).thenReturn(signatureKeyPair);
        return keyRing;
    }
}
