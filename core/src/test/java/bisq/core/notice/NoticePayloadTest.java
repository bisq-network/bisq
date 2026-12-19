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

import bisq.common.app.Capabilities;
import bisq.common.app.Capability;
import bisq.common.crypto.Sig;
import bisq.common.encoding.canonical.CanonicalEncoder;
import bisq.common.encoding.canonical.CanonicalSchema;
import bisq.common.proto.network.GetDataResponsePriority;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import static bisq.core.notice.NoticeFixtures.NODE_NOTICE;
import static bisq.core.notice.NoticeFixtures.SOFTWARE_NOTICE;
import static bisq.core.notice.NoticeFixtures.TRADE_NOTICE;
import static bisq.core.notice.NoticeFixtures.signedNotice;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class NoticePayloadTest {
    @Test
    void canonicalBytesMatchProtobuf() {
        for (NoticeContent content : List.of(SOFTWARE_NOTICE, TRADE_NOTICE, NODE_NOTICE)) {
            NoticePayload payload = new NoticePayload(signedNotice(content, 1), Sig.generateKeyPair().getPublic());

            assertArrayEquals(payload.toProtoMessage().toByteArray(), payload.encodeCanonical(CanonicalEncoder.DEFAULT));
            assertEquals(payload, NoticePayload.fromProto(payload.toProtoMessage().getNoticePayload()));
        }
    }

    @Test
    void canonicalBytesMatchProtobufWithEmptyParts() {
        SignedNotice empty = SignedNotice.fromProto(protobuf.SignedNotice.getDefaultInstance());
        NoticePayload payload = new NoticePayload(empty, Sig.generateKeyPair().getPublic());

        assertArrayEquals(payload.toProtoMessage().toByteArray(), payload.encodeCanonical(CanonicalEncoder.DEFAULT));
        assertArrayEquals(empty.toProtoMessage().toByteArray(), empty.encodeCanonical(CanonicalEncoder.DEFAULT));
    }

    @Test
    void schemaLocksFieldOrderTypesAndRules() {
        assertEquals(List.of(11), fieldNumbers(NoticePayload.SCHEMA));
        assertEquals(List.of(CanonicalSchema.FieldType.ONEOF), fieldTypes(NoticePayload.SCHEMA));
        CanonicalSchema<?> payloadSchema = NoticePayload.SCHEMA.getFields().get(0).getSchema();
        assertNotNull(payloadSchema);
        assertEquals(List.of(1, 2), fieldNumbers(payloadSchema));
        assertEquals(List.of(CanonicalSchema.FieldType.COMPOSE, CanonicalSchema.FieldType.BYTES),
                fieldTypes(payloadSchema));

        assertEquals(CanonicalSchema.CURRENT_VERSION, SignedNotice.SCHEMA.getVersion());
        assertEquals(List.of(1, 2), fieldNumbers(SignedNotice.SCHEMA));
        assertEquals(List.of(CanonicalSchema.FieldType.BYTES, CanonicalSchema.FieldType.BYTES),
                fieldTypes(SignedNotice.SCHEMA));
        assertEquals(List.of(CanonicalSchema.Rule.OMIT_EMPTY, CanonicalSchema.Rule.OMIT_EMPTY),
                SignedNotice.SCHEMA.getFields().stream().map(CanonicalSchema.Field::getRule).collect(Collectors.toList()));
    }

    @Test
    void reachesOnlyNodesWhichKnowNotices() {
        NoticePayload payload = new NoticePayload(signedNotice(TRADE_NOTICE, 1), Sig.generateKeyPair().getPublic());

        assertEquals(new Capabilities(Capability.SIGNED_NOTICE), payload.getRequiredCapabilities());
        assertEquals(TimeUnit.DAYS.toMillis(180), payload.getTTL());
        assertEquals(GetDataResponsePriority.HIGH, payload.getGetDataResponsePriority());
    }

    @Test
    void refusesANoticeWhichDoesNotFitIntoAMessage() {
        byte[] maxNotice = new byte[SignedNotice.MAX_NOTICE_SIZE];
        byte[] maxSignature = new byte[SignedNotice.MAX_SIGNATURE_SIZE];

        new SignedNotice(maxNotice, maxSignature);

        assertThrows(IllegalArgumentException.class,
                () -> new SignedNotice(new byte[SignedNotice.MAX_NOTICE_SIZE + 1], maxSignature));
        assertThrows(IllegalArgumentException.class,
                () -> new SignedNotice(maxNotice, new byte[SignedNotice.MAX_SIGNATURE_SIZE + 1]));
    }

    private static List<Integer> fieldNumbers(CanonicalSchema<?> schema) {
        return schema.getFields().stream().map(CanonicalSchema.Field::getNumber).collect(Collectors.toList());
    }

    private static List<CanonicalSchema.FieldType> fieldTypes(CanonicalSchema<?> schema) {
        return schema.getFields().stream().map(CanonicalSchema.Field::getType).collect(Collectors.toList());
    }
}
