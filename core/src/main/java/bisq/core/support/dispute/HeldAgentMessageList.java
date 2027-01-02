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

import bisq.network.p2p.DecryptedMessageWithPubKey;

import bisq.common.proto.ProtobufferException;
import bisq.common.proto.network.NetworkProtoResolver;
import bisq.common.proto.persistable.PersistableEnvelope;

import com.google.protobuf.Message;

import java.util.ArrayList;
import java.util.List;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * The messages of suspended dispute agents which wait for the end of the suspension, in the order of their arrival.
 */
@Slf4j
public class HeldAgentMessageList implements PersistableEnvelope {
    @Getter
    private final List<DecryptedMessageWithPubKey> messages = new ArrayList<>();

    void setAll(List<DecryptedMessageWithPubKey> messages) {
        this.messages.clear();
        this.messages.addAll(messages);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // PROTO BUFFER
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public Message toProtoMessage() {
        return protobuf.PersistableEnvelope.newBuilder()
                .setHeldAgentMessageList(protobuf.HeldAgentMessageList.newBuilder()
                        .addAllMessages(messages.stream().map(DecryptedMessageWithPubKey::toProtoMessage).toList()))
                .build();
    }

    public static HeldAgentMessageList fromProto(protobuf.HeldAgentMessageList proto,
                                                 NetworkProtoResolver networkProtoResolver) {
        List<DecryptedMessageWithPubKey> messages = new ArrayList<>();
        for (protobuf.DecryptedMessageWithPubKey messageProto : proto.getMessagesList()) {
            try {
                messages.add(DecryptedMessageWithPubKey.fromProto(messageProto, networkProtoResolver));
            } catch (ProtobufferException | RuntimeException e) {
                // One unreadable message must not cost the others
                log.warn("Discarding an unreadable message of a suspended dispute agent: {}", e.toString());
            }
        }
        HeldAgentMessageList heldAgentMessageList = new HeldAgentMessageList();
        heldAgentMessageList.setAll(messages);
        return heldAgentMessageList;
    }
}
