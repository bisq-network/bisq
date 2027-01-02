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

package bisq.core.support;

import bisq.core.btc.setup.WalletsSetup;
import bisq.core.locale.Res;
import bisq.core.support.messages.ChatMessage;
import bisq.core.support.messages.SupportMessage;

import bisq.network.p2p.AckMessage;
import bisq.network.p2p.AckMessageSourceType;
import bisq.network.p2p.DecryptedMessageWithPubKey;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.SendMailboxMessageListener;
import bisq.network.p2p.mailbox.MailboxMessage;
import bisq.network.p2p.mailbox.MailboxMessageService;

import bisq.common.Timer;
import bisq.common.UserThread;
import bisq.common.crypto.PubKeyRing;
import bisq.common.proto.network.NetworkEnvelope;

import java.security.PublicKey;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

@Slf4j
public abstract class SupportManager {
    protected final P2PService p2PService;
    protected final WalletsSetup walletsSetup;
    protected final Map<String, Timer> delayMsgMap = new HashMap<>();
    private final List<DecryptedMessageWithPubKey> decryptedMailboxMessageWithPubKeys = new ArrayList<>();
    private final List<DecryptedMessageWithPubKey> decryptedDirectMessageWithPubKeys = new ArrayList<>();
    protected final MailboxMessageService mailboxMessageService;
    private boolean allServicesInitialized;


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor
    ///////////////////////////////////////////////////////////////////////////////////////////

    public SupportManager(P2PService p2PService, WalletsSetup walletsSetup) {
        this.p2PService = p2PService;
        mailboxMessageService = p2PService.getMailboxMessageService();

        this.walletsSetup = walletsSetup;

        // We get first the message handler called then the onBootstrapped
        p2PService.addDecryptedDirectMessageListener((message, sender) ->
                queueMessage(message, decryptedDirectMessageWithPubKeys));
        mailboxMessageService.addDecryptedMailboxListener((message, sender) ->
                queueMessage(message, decryptedMailboxMessageWithPubKeys));
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Abstract methods
    ///////////////////////////////////////////////////////////////////////////////////////////

    protected abstract void onSupportMessage(SupportMessage networkEnvelope, PublicKey senderSignaturePubKey);

    public abstract NodeAddress getPeerNodeAddress(ChatMessage message);

    public abstract PubKeyRing getPeerPubKeyRing(ChatMessage message);

    public abstract SupportType getSupportType();

    public abstract boolean channelOpen(ChatMessage message);

    public abstract List<ChatMessage> getAllChatMessages(String tradeId);

    public abstract void addAndPersistChatMessage(ChatMessage message);

    public abstract void requestPersistence();


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Delegates p2pService
    ///////////////////////////////////////////////////////////////////////////////////////////

    public boolean isBootstrapped() {
        return p2PService.isBootstrapped();
    }

    public NodeAddress getMyAddress() {
        return p2PService.getAddress();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // API
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void onAllServicesInitialized() {
        allServicesInitialized = true;
    }

    public void tryApplyMessages() {
        if (isReady()) {
            applyHeldMessages();
            applyMessages(decryptedDirectMessageWithPubKeys, false);
            applyMessages(decryptedMailboxMessageWithPubKeys, true);
        }
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Message handler
    ///////////////////////////////////////////////////////////////////////////////////////////

    protected void onChatMessage(ChatMessage chatMessage, PublicKey senderSignaturePubKey) {
        final String tradeId = chatMessage.getTradeId();
        final String uid = chatMessage.getUid();
        boolean channelOpen = channelOpen(chatMessage);
        if (!channelOpen) {
            log.debug("We got a chatMessage but we don't have a matching chat. TradeId = " + tradeId);
            if (!delayMsgMap.containsKey(uid)) {
                applyLater(chatMessage, senderSignaturePubKey, 1);
            } else {
                String msg = "We got a chatMessage after we already repeated to apply the message after a delay. That should never happen. TradeId = " + tradeId;
                log.warn(msg);
            }
            return;
        }

        cleanupRetryMap(uid);
        PubKeyRing senderPubKeyRing = getPeerPubKeyRing(chatMessage);
        if (!isSenderSignaturePubKeyExpected(senderSignaturePubKey,
                senderPubKeyRing,
                chatMessage.getClass().getSimpleName(),
                tradeId)) {
            return;
        }

        addAndPersistChatMessage(chatMessage);

        // We never get a errorMessage in that method (only if we cannot resolve the receiverPubKeyRing but then we
        // cannot send it anyway)
        sendAckMessage(chatMessage, senderPubKeyRing, true, null);
    }

    private void onAckMessage(AckMessage ackMessage, PublicKey senderSignaturePubKey) {
        if (canProcessAckMessage(ackMessage)) {
            List<ChatMessage> allChatMessages = getAllChatMessages(ackMessage.getSourceId());
            Optional<ChatMessage> sourceMessage = allChatMessages.stream()
                    .filter(msg -> msg.getUid().equals(ackMessage.getSourceUid()))
                    .findFirst();
            if (sourceMessage.isEmpty()) {
                log.warn("Ignoring AckMessage for {} with tradeId {} and uid {} because the source message was not found",
                        ackMessage.getSourceMsgClassName(), ackMessage.getSourceId(), ackMessage.getSourceUid());
                return;
            }

            PubKeyRing expectedSenderPubKeyRing = getPeerPubKeyRing(sourceMessage.get());
            if (!isSenderSignaturePubKeyExpected(senderSignaturePubKey,
                    expectedSenderPubKeyRing,
                    ackMessage.getClass().getSimpleName(),
                    ackMessage.getSourceId())) {
                return;
            }

            if (ackMessage.isSuccess()) {
                log.info("Received AckMessage for {} with tradeId {} and uid {}",
                        ackMessage.getSourceMsgClassName(), ackMessage.getSourceId(), ackMessage.getSourceUid());
            } else {
                log.warn("Received AckMessage with error state for {} with tradeId {} and errorMessage={}",
                        ackMessage.getSourceMsgClassName(), ackMessage.getSourceId(), ackMessage.getErrorMessage());
            }

            allChatMessages.stream()
                    .filter(msg -> msg.getUid().equals(ackMessage.getSourceUid()))
                    .forEach(msg -> {
                        if (ackMessage.isSuccess())
                            msg.setAcknowledged(true);
                        else
                            msg.setAckError(ackMessage.getErrorMessage());
                    });
            requestPersistence();
        }
    }

    protected abstract AckMessageSourceType getAckMessageSourceType();

    protected boolean canProcessAckMessage(AckMessage ackMessage) {
        return ackMessage.getSourceType() == getAckMessageSourceType();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Send message
    ///////////////////////////////////////////////////////////////////////////////////////////

    public ChatMessage sendChatMessage(ChatMessage message) {
        NodeAddress peersNodeAddress = getPeerNodeAddress(message);
        PubKeyRing receiverPubKeyRing = getPeerPubKeyRing(message);
        if (peersNodeAddress == null || receiverPubKeyRing == null) {
            UserThread.runAfter(() ->
                    message.setSendMessageError(Res.get("support.receiverNotKnown")), 1);
        } else {
            log.info("Send {} to peer {}. tradeId={}, uid={}",
                    message.getClass().getSimpleName(), peersNodeAddress, message.getTradeId(), message.getUid());

            mailboxMessageService.sendEncryptedMailboxMessage(peersNodeAddress,
                    receiverPubKeyRing,
                    message,
                    new SendMailboxMessageListener() {
                        @Override
                        public void onArrived() {
                            log.info("{} arrived at peer {}. tradeId={}, uid={}",
                                    message.getClass().getSimpleName(), peersNodeAddress, message.getTradeId(), message.getUid());
                            message.setArrived(true);
                            requestPersistence();
                        }

                        @Override
                        public void onStoredInMailbox() {
                            log.info("{} stored in mailbox for peer {}. tradeId={}, uid={}",
                                    message.getClass().getSimpleName(), peersNodeAddress, message.getTradeId(), message.getUid());
                            message.setStoredInMailbox(true);
                            requestPersistence();
                        }

                        @Override
                        public void onFault(String errorMessage) {
                            log.error("{} failed: Peer {}. tradeId={}, uid={}, errorMessage={}",
                                    message.getClass().getSimpleName(), peersNodeAddress, message.getTradeId(), message.getUid(), errorMessage);
                            message.setSendMessageError(errorMessage);
                            requestPersistence();
                        }
                    }
            );
        }

        return message;
    }

    protected void sendAckMessage(SupportMessage supportMessage, PubKeyRing peersPubKeyRing,
                                  boolean result, @Nullable String errorMessage) {
        String tradeId = supportMessage.getTradeId();
        String uid = supportMessage.getUid();
        AckMessage ackMessage = new AckMessage(p2PService.getNetworkNode().getNodeAddress(),
                getAckMessageSourceType(),
                supportMessage.getClass().getSimpleName(),
                uid,
                tradeId,
                result,
                errorMessage);
        final NodeAddress peersNodeAddress = supportMessage.getSenderNodeAddress();
        log.info("Send AckMessage for {} to peer {}. tradeId={}, uid={}",
                ackMessage.getSourceMsgClassName(), peersNodeAddress, tradeId, uid);
        mailboxMessageService.sendEncryptedMailboxMessage(
                peersNodeAddress,
                peersPubKeyRing,
                ackMessage,
                new SendMailboxMessageListener() {
                    @Override
                    public void onArrived() {
                        log.info("AckMessage for {} arrived at peer {}. tradeId={}, uid={}",
                                ackMessage.getSourceMsgClassName(), peersNodeAddress, tradeId, uid);
                    }

                    @Override
                    public void onStoredInMailbox() {
                        log.info("AckMessage for {} stored in mailbox for peer {}. tradeId={}, uid={}",
                                ackMessage.getSourceMsgClassName(), peersNodeAddress, tradeId, uid);
                    }

                    @Override
                    public void onFault(String errorMessage) {
                        log.error("AckMessage for {} failed. Peer {}. tradeId={}, uid={}, errorMessage={}",
                                ackMessage.getSourceMsgClassName(), peersNodeAddress, tradeId, uid, errorMessage);
                    }
                }
        );
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Protected
    ///////////////////////////////////////////////////////////////////////////////////////////

    protected boolean canProcessMessage(SupportMessage message) {
        return message.getSupportType() == getSupportType();
    }

    protected boolean isSenderSignaturePubKeyExpected(PublicKey senderSignaturePubKey,
                                                      @Nullable PubKeyRing expectedSenderPubKeyRing,
                                                      String messageClassName,
                                                      String tradeId) {
        if (expectedSenderPubKeyRing == null) {
            log.warn("Ignoring {} for trade {} because expected sender pubKeyRing is unknown",
                    messageClassName, tradeId);
            return false;
        }

        PublicKey expectedSenderSignaturePubKey = expectedSenderPubKeyRing.getSignaturePubKey();
        if (!senderSignaturePubKey.equals(expectedSenderSignaturePubKey)) {
            log.warn("Ignoring {} for trade {} because sender signature pubKey does not match the expected peer",
                    messageClassName, tradeId);
            return false;
        }

        return true;
    }

    /**
     * @return why the user cannot write to the other party of the trade, or empty if they can
     */
    public Optional<String> findReasonNotToSend(String tradeId) {
        return Optional.empty();
    }

    /**
     * @return whether the message waits, in which case the implementation has stored it
     */
    protected boolean holdMessage(DecryptedMessageWithPubKey message) {
        return false;
    }

    /**
     * Applies the stored messages which wait no longer. They have arrived before the queued ones.
     */
    protected void applyHeldMessages() {
    }

    /**
     * For a message which arrives before its dispute. The agent can have been suspended when the delay is over.
     */
    protected void applyLater(SupportMessage message, PublicKey senderSignaturePubKey, long delayInSec) {
        Timer timer = UserThread.runAfter(() -> {
            if (!applyOrHold(new DecryptedMessageWithPubKey(message, senderSignaturePubKey))) {
                // Its dispute can still be missing when it waits no longer, then it needs another delay
                cleanupRetryMap(message.getUid());
            }
        }, delayInSec);
        delayMsgMap.put(message.getUid(), timer);
    }

    protected void cleanupRetryMap(String uid) {
        if (delayMsgMap.containsKey(uid)) {
            Timer timer = delayMsgMap.remove(uid);
            if (timer != null)
                timer.stop();
        }
    }

    private boolean isReady() {
        return allServicesInitialized &&
                p2PService.isBootstrapped() &&
                walletsSetup.isDownloadComplete() &&
                walletsSetup.hasSufficientPeersForBroadcast();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Private
    ///////////////////////////////////////////////////////////////////////////////////////////

    /**
     * @return false if the message waits
     */
    private boolean applyOrHold(DecryptedMessageWithPubKey message) {
        if (holdMessage(message)) {
            return false;
        }
        onSupportMessage((SupportMessage) message.getNetworkEnvelope(), message.getSignaturePubKey());
        return true;
    }

    private void queueMessage(DecryptedMessageWithPubKey message, List<DecryptedMessageWithPubKey> queue) {
        NetworkEnvelope envelope = message.getNetworkEnvelope();
        if ((envelope instanceof SupportMessage support && canProcessMessage(support)) ||
                (envelope instanceof AckMessage ack && ack.getSourceType() == getAckMessageSourceType())) {
            synchronized (queue) {
                if (!queue.contains(message)) {
                    queue.add(message);
                }
            }
            tryApplyMessages();
        }
    }

    private void applyMessages(List<DecryptedMessageWithPubKey> queue, boolean fromMailbox) {
        List<DecryptedMessageWithPubKey> pending;
        synchronized (queue) {
            pending = List.copyOf(queue);
            queue.clear();
        }
        for (DecryptedMessageWithPubKey message : pending) {
            NetworkEnvelope envelope = message.getNetworkEnvelope();
            try {
                if (envelope instanceof SupportMessage) {
                    applyOrHold(message);
                } else if (envelope instanceof AckMessage ack) {
                    onAckMessage(ack, message.getSignaturePubKey());
                }
                if (fromMailbox) {
                    mailboxMessageService.removeMailboxMsg((MailboxMessage) envelope);
                }
            } catch (RuntimeException e) {
                log.warn("Failed to apply {}", envelope.getClass().getSimpleName(), e);
            }
        }
    }
}
