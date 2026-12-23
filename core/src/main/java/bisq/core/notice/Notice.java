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

import bisq.common.encoding.canonical.Canonical;
import bisq.common.encoding.canonical.CanonicalEncoder;
import bisq.common.encoding.canonical.CanonicalSchema;

import com.google.protobuf.InvalidProtocolBufferException;

import com.google.common.annotations.VisibleForTesting;

import java.util.Arrays;
import java.util.Map;

import lombok.Value;

import javax.annotation.Nullable;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * What a signer signs. The schema version selects the fields and their encoding, see
 * docs/specifications/application/signed-notices.md.
 */
@Value
public class Notice implements Canonical {
    // The schema version of the notices which this version creates
    public static final int SCHEMA_VERSION = 1;

    int schemaVersion;
    String network;
    long date;
    NoticeContent content;

    public Notice(String network, long date, NoticeContent content) {
        this(SCHEMA_VERSION, network, date, content);
    }

    Notice(int schemaVersion, String network, long date, NoticeContent content) {
        checkArgument(SCHEMAS.containsKey(schemaVersion), "The schema version %s of the notice is unknown",
                schemaVersion);
        this.schemaVersion = schemaVersion;
        this.network = network;
        this.date = date;
        this.content = content;
    }

    public NoticeType getType() {
        return content.getType();
    }

    // The size is limited as well, so a list with long entries can have fewer than its maximum
    public boolean isValid() {
        return content.isValid() && encodeCanonical().length <= SignedNotice.MAX_NOTICE_SIZE;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Canonical
    ///////////////////////////////////////////////////////////////////////////////////////////

    // The schema version of a notice is its field 1. The version of a CanonicalSchema is another one: it selects rules
    // of the encoder and is not written.
    static final CanonicalSchema<Notice> SCHEMA_V1 = CanonicalSchema.<Notice>newBuilder()
            .int32(1, Notice::getSchemaVersion)
            .string(2, Notice::getNetwork)
            .int64(3, Notice::getDate)
            .oneof(4, notice -> as(notice.getContent(), SoftwareNotice.class), SoftwareNotice.SCHEMA_V1)
            .oneof(5, notice -> as(notice.getContent(), TradeNotice.class), TradeNotice.SCHEMA_V1)
            .oneof(6, notice -> as(notice.getContent(), NodeNotice.class), NodeNotice.SCHEMA_V1)
            .build();
    // A version which adds a field adds a schema version with it and keeps the earlier ones, so that its nodes still
    // accept the notices of the earlier versions, and the nodes of those refuse what they cannot check. It creates a
    // notice in the earliest schema version which holds it, so that the earlier versions accept it if they can.
    private static final Map<Integer, CanonicalSchema<Notice>> SCHEMAS = Map.of(1, SCHEMA_V1);

    @Override
    public byte[] encodeCanonical(CanonicalEncoder canonicalEncoder) {
        return canonicalEncoder.encode(this, SCHEMAS.get(schemaVersion));
    }

    /**
     * @throws IllegalArgumentException if the bytes are not exactly the canonical encoding of a notice of a schema
     *                                  version which this version knows
     */
    static Notice fromBytes(byte[] noticeBytes) throws InvalidProtocolBufferException {
        Notice notice = fromProto(protobuf.Notice.parseFrom(noticeBytes));
        // Protobuf reads other orders and encodings of the same values, and the model drops the fields which protobuf
        // does not know. The signature covers only the values of the schema version, so nothing else may be in the
        // bytes.
        checkArgument(Arrays.equals(notice.encodeCanonical(), noticeBytes),
                "The notice is not in the canonical encoding of its schema version");
        return notice;
    }

    @Nullable
    private static <T> T as(NoticeContent content, Class<T> type) {
        return type.isInstance(content) ? type.cast(content) : null;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // PROTO BUFFER
    ///////////////////////////////////////////////////////////////////////////////////////////

    // Notices are written with encodeCanonical
    @VisibleForTesting
    protobuf.Notice toProtoMessage() {
        protobuf.Notice.Builder builder = protobuf.Notice.newBuilder()
                .setSchemaVersion(schemaVersion)
                .setNetwork(network)
                .setDate(date);
        content.addToProto(builder);
        return builder.build();
    }

    // Received bytes are read only with fromBytes
    @VisibleForTesting
    static Notice fromProto(protobuf.Notice proto) {
        NoticeContent content = switch (proto.getContentCase()) {
            case SOFTWARE_NOTICE -> SoftwareNotice.fromProto(proto.getSoftwareNotice());
            case TRADE_NOTICE -> TradeNotice.fromProto(proto.getTradeNotice());
            case NODE_NOTICE -> NodeNotice.fromProto(proto.getNodeNotice());
            case CONTENT_NOT_SET -> throw new IllegalArgumentException("The type of the notice is unknown");
        };
        return new Notice(proto.getSchemaVersion(), proto.getNetwork(), proto.getDate(), content);
    }
}
