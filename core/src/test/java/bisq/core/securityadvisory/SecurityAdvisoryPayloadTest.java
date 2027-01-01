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

package bisq.core.securityadvisory;

import bisq.network.p2p.network.Connection;
import bisq.network.p2p.storage.messages.AddDataMessage;
import bisq.network.p2p.storage.payload.ProtectedStorageEntry;

import bisq.common.app.Capabilities;
import bisq.common.app.Capability;
import bisq.common.crypto.Sig;
import bisq.common.encoding.canonical.CanonicalEncoder;
import bisq.common.encoding.canonical.CanonicalSchema;
import bisq.common.proto.network.GetDataResponsePriority;

import java.security.KeyPair;

import java.time.Clock;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.NODE_SECURITY_ADVISORY;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.SOFTWARE_SECURITY_ADVISORY;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.TRADE_SECURITY_ADVISORY;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.signedSecurityAdvisory;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SecurityAdvisoryPayloadTest {
    @Test
    void canonicalBytesMatchProtobuf() {
        for (SecurityAdvisoryContent content : List.of(SOFTWARE_SECURITY_ADVISORY, TRADE_SECURITY_ADVISORY, NODE_SECURITY_ADVISORY)) {
            SecurityAdvisoryPayload payload = new SecurityAdvisoryPayload(signedSecurityAdvisory(content, 1), Sig.generateKeyPair().getPublic());

            assertArrayEquals(payload.toProtoMessage().toByteArray(), payload.encodeCanonical(CanonicalEncoder.DEFAULT));
            assertEquals(payload, SecurityAdvisoryPayload.fromProto(payload.toProtoMessage().getSecurityAdvisoryPayload()));
        }
    }

    @Test
    void canonicalBytesMatchProtobufWithEmptyParts() {
        SignedSecurityAdvisory empty = SignedSecurityAdvisory.fromProto(protobuf.SignedSecurityAdvisory.getDefaultInstance());
        SecurityAdvisoryPayload payload = new SecurityAdvisoryPayload(empty, Sig.generateKeyPair().getPublic());

        assertArrayEquals(payload.toProtoMessage().toByteArray(), payload.encodeCanonical(CanonicalEncoder.DEFAULT));
        assertArrayEquals(empty.toProtoMessage().toByteArray(), empty.encodeCanonical(CanonicalEncoder.DEFAULT));
    }

    @Test
    void schemaLocksFieldOrderTypesAndRules() {
        assertEquals(List.of(11), fieldNumbers(SecurityAdvisoryPayload.SCHEMA));
        assertEquals(List.of(CanonicalSchema.FieldType.ONEOF), fieldTypes(SecurityAdvisoryPayload.SCHEMA));
        CanonicalSchema<?> payloadSchema = SecurityAdvisoryPayload.SCHEMA.getFields().get(0).getSchema();
        assertNotNull(payloadSchema);
        assertEquals(List.of(1, 2), fieldNumbers(payloadSchema));
        assertEquals(List.of(CanonicalSchema.FieldType.COMPOSE, CanonicalSchema.FieldType.BYTES),
                fieldTypes(payloadSchema));

        assertEquals(CanonicalSchema.CURRENT_VERSION, SignedSecurityAdvisory.SCHEMA.getVersion());
        assertEquals(List.of(1, 2), fieldNumbers(SignedSecurityAdvisory.SCHEMA));
        assertEquals(List.of(CanonicalSchema.FieldType.BYTES, CanonicalSchema.FieldType.BYTES),
                fieldTypes(SignedSecurityAdvisory.SCHEMA));
        assertEquals(List.of(CanonicalSchema.Rule.OMIT_EMPTY, CanonicalSchema.Rule.OMIT_EMPTY),
                SignedSecurityAdvisory.SCHEMA.getFields().stream().map(CanonicalSchema.Field::getRule).collect(Collectors.toList()));
    }

    @Test
    void reachesOnlyNodesWhichKnowSecurityAdvisories() {
        SecurityAdvisoryPayload payload = new SecurityAdvisoryPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, 1), Sig.generateKeyPair().getPublic());

        assertEquals(new Capabilities(Capability.SIGNED_SECURITY_ADVISORY), payload.getRequiredCapabilities());
        assertEquals(TimeUnit.DAYS.toMillis(180), payload.getTTL());
        assertEquals(GetDataResponsePriority.HIGH, payload.getGetDataResponsePriority());
    }

    @Test
    void refusesASecurityAdvisoryWhichDoesNotFitIntoAMessage() {
        byte[] maxSecurityAdvisory = new byte[SignedSecurityAdvisory.MAX_SECURITY_ADVISORY_SIZE];
        byte[] maxSignature = new byte[SignedSecurityAdvisory.MAX_SIGNATURE_SIZE];

        new SignedSecurityAdvisory(maxSecurityAdvisory, maxSignature);

        assertThrows(IllegalArgumentException.class,
                () -> new SignedSecurityAdvisory(new byte[SignedSecurityAdvisory.MAX_SECURITY_ADVISORY_SIZE + 1], maxSignature));
        assertThrows(IllegalArgumentException.class,
                () -> new SignedSecurityAdvisory(maxSecurityAdvisory, new byte[SignedSecurityAdvisory.MAX_SIGNATURE_SIZE + 1]));
    }

    // Rule 10 of docs/specifications/application/security-advisories.md: no version can raise the two limits, as an earlier
    // version cannot read a message which carries a larger security advisory or signature. A peer refuses a larger message.
    @Test
    void theLargestSecurityAdvisoryFitsIntoAMessageAndItsLimitsStay() {
        assertEquals(150 * 1024, SignedSecurityAdvisory.MAX_SECURITY_ADVISORY_SIZE);
        assertEquals(10_000, SignedSecurityAdvisory.MAX_SIGNATURE_SIZE);

        KeyPair owner = Sig.generateKeyPair();
        SignedSecurityAdvisory largest = new SignedSecurityAdvisory(new byte[SignedSecurityAdvisory.MAX_SECURITY_ADVISORY_SIZE],
                new byte[SignedSecurityAdvisory.MAX_SIGNATURE_SIZE]);
        ProtectedStorageEntry entry = new ProtectedStorageEntry(new SecurityAdvisoryPayload(largest, owner.getPublic()),
                owner.getPublic(), Integer.MAX_VALUE, new byte[48], Clock.systemUTC());
        int size = new AddDataMessage(entry).toProtoNetworkEnvelope().getSerializedSize();

        assertTrue(size <= Connection.getPermittedMessageSize(), "size=" + size);
    }

    private static List<Integer> fieldNumbers(CanonicalSchema<?> schema) {
        return schema.getFields().stream().map(CanonicalSchema.Field::getNumber).collect(Collectors.toList());
    }

    private static List<CanonicalSchema.FieldType> fieldTypes(CanonicalSchema<?> schema) {
        return schema.getFields().stream().map(CanonicalSchema.Field::getType).collect(Collectors.toList());
    }
}
