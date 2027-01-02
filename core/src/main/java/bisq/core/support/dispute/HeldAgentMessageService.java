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
package bisq.core.support.dispute;

import bisq.core.support.SupportType;
import bisq.core.support.messages.SupportMessage;

import bisq.network.p2p.DecryptedMessageWithPubKey;

import bisq.common.persistence.PersistenceManager;
import bisq.common.proto.persistable.PersistedDataHost;

import com.google.common.annotations.VisibleForTesting;

import javax.inject.Inject;
import javax.inject.Singleton;

import java.util.List;

import lombok.extern.slf4j.Slf4j;

/**
 * Keeps the messages of suspended dispute agents, see docs/specifications/dispute/suspended-dispute-agents.md. A ban can
 * last longer than a mailbox message lives, and a message which has arrived directly is in no mailbox.
 */
@Slf4j
@Singleton
public class HeldAgentMessageService implements PersistedDataHost {
    // A suspended agent must not be able to fill the disk
    @VisibleForTesting
    static final int MAX_MESSAGES_PER_AGENT_OF_TRADE = 50;

    private final PersistenceManager<HeldAgentMessageList> persistenceManager;
    private final HeldAgentMessageList heldAgentMessageList = new HeldAgentMessageList();

    @Inject
    public HeldAgentMessageService(PersistenceManager<HeldAgentMessageList> persistenceManager) {
        this.persistenceManager = persistenceManager;
        persistenceManager.initialize(heldAgentMessageList, PersistenceManager.Source.PRIVATE);
    }

    @Override
    public void readPersisted(Runnable completeHandler) {
        persistenceManager.readPersisted(persisted -> {
                    heldAgentMessageList.setAll(persisted.getMessages());
                    completeHandler.run();
                },
                completeHandler);
    }

    public List<DecryptedMessageWithPubKey> getMessages(SupportType supportType) {
        return heldAgentMessageList.getMessages().stream()
                .filter(message -> toSupportMessage(message).getSupportType() == supportType)
                .toList();
    }

    public void add(DecryptedMessageWithPubKey message) {
        SupportMessage supportMessage = toSupportMessage(message);
        List<SupportMessage> messagesOfAgent = heldAgentMessageList.getMessages().stream()
                .map(HeldAgentMessageService::toSupportMessage)
                .filter(held -> held.getTradeId().equals(supportMessage.getTradeId()) &&
                        held.getSupportType() == supportMessage.getSupportType())
                .toList();
        // A mailbox message can arrive again
        if (messagesOfAgent.stream().anyMatch(held -> held.getUid().equals(supportMessage.getUid()))) {
            return;
        }
        if (messagesOfAgent.size() >= MAX_MESSAGES_PER_AGENT_OF_TRADE) {
            log.warn("We drop a message of a suspended dispute agent, as too many wait. tradeId={}",
                    supportMessage.getTradeId());
            return;
        }
        heldAgentMessageList.getMessages().add(message);
        persistenceManager.requestPersistence();
    }

    public void remove(DecryptedMessageWithPubKey message) {
        if (heldAgentMessageList.getMessages().removeIf(held -> held == message)) {
            persistenceManager.requestPersistence();
        }
    }

    static SupportMessage toSupportMessage(DecryptedMessageWithPubKey message) {
        return (SupportMessage) message.getNetworkEnvelope();
    }
}
