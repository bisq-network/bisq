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

package bisq.core.notice;

import bisq.common.proto.persistable.PersistableEnvelope;

import com.google.protobuf.Message;

import java.util.ArrayList;
import java.util.List;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * The newest valid notice of each type and what the user has decided about notices. A notice stays until a newer one
 * replaces it, also if it has left the P2P network.
 */
@Slf4j
public class NoticeStore implements PersistableEnvelope {
    @Getter
    private final List<SignedNotice> signedNotices = new ArrayList<>();
    @Getter
    private final NoticeChoices choices = new NoticeChoices();

    void setAll(List<SignedNotice> signedNotices) {
        this.signedNotices.clear();
        this.signedNotices.addAll(signedNotices);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // PROTO BUFFER
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public Message toProtoMessage() {
        return protobuf.PersistableEnvelope.newBuilder()
                .setNoticeStore(protobuf.NoticeStore.newBuilder()
                        .addAllSignedNotices(signedNotices.stream().map(SignedNotice::toProtoMessage).toList())
                        .setChoices(choices.toProtoMessage()))
                .build();
    }

    public static NoticeStore fromProto(protobuf.NoticeStore proto) {
        NoticeStore noticeStore = new NoticeStore();
        List<SignedNotice> validNotices = new ArrayList<>();
        for (protobuf.SignedNotice signedNoticeProto : proto.getSignedNoticesList()) {
            try {
                validNotices.add(SignedNotice.fromProto(signedNoticeProto));
            } catch (IllegalArgumentException e) {
                log.warn("We drop a stored notice that cannot be read: {}", e.getMessage());
            }
        }
        noticeStore.setAll(validNotices);
        noticeStore.choices.setAll(NoticeChoices.fromProto(proto.getChoices()));
        return noticeStore;
    }
}
