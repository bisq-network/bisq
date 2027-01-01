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
 * docs/specifications/application/security-advisories.md.
 */
@Value
public class SecurityAdvisory implements Canonical {
    // The schema version of the security advisories which this version creates
    public static final int SCHEMA_VERSION = 1;

    int schemaVersion;
    String network;
    long date;
    SecurityAdvisoryContent content;

    public SecurityAdvisory(String network, long date, SecurityAdvisoryContent content) {
        this(SCHEMA_VERSION, network, date, content);
    }

    SecurityAdvisory(int schemaVersion, String network, long date, SecurityAdvisoryContent content) {
        checkArgument(SCHEMAS.containsKey(schemaVersion), "The schema version %s of the notice is unknown",
                schemaVersion);
        this.schemaVersion = schemaVersion;
        this.network = network;
        this.date = date;
        this.content = content;
    }

    public SecurityAdvisoryType getType() {
        return content.getType();
    }

    // The size is limited as well, so a list with long entries can have fewer than its maximum
    public boolean isValid() {
        return content.isValid() && encodeCanonical().length <= SignedSecurityAdvisory.MAX_SECURITY_ADVISORY_SIZE;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Canonical
    ///////////////////////////////////////////////////////////////////////////////////////////

    // The schema version of a security advisory is its field 1. The version of a CanonicalSchema is another one: it selects rules
    // of the encoder and is not written.
    static final CanonicalSchema<SecurityAdvisory> SCHEMA_V1 = CanonicalSchema.<SecurityAdvisory>newBuilder()
            .int32(1, SecurityAdvisory::getSchemaVersion)
            .string(2, SecurityAdvisory::getNetwork)
            .int64(3, SecurityAdvisory::getDate)
            .oneof(4, securityAdvisory -> as(securityAdvisory.getContent(), SoftwareSecurityAdvisory.class), SoftwareSecurityAdvisory.SCHEMA_V1)
            .oneof(5, securityAdvisory -> as(securityAdvisory.getContent(), TradeSecurityAdvisory.class), TradeSecurityAdvisory.SCHEMA_V1)
            .oneof(6, securityAdvisory -> as(securityAdvisory.getContent(), NodeSecurityAdvisory.class), NodeSecurityAdvisory.SCHEMA_V1)
            .build();
    // A version which adds a field adds a schema version with it and keeps the earlier ones, so that its nodes still
    // accept the security advisories of the earlier versions, and the nodes of those refuse what they cannot check. It creates a
    // security advisory in the earliest schema version which holds it, so that the earlier versions accept it if they can.
    private static final Map<Integer, CanonicalSchema<SecurityAdvisory>> SCHEMAS = Map.of(1, SCHEMA_V1);

    @Override
    public byte[] encodeCanonical(CanonicalEncoder canonicalEncoder) {
        return canonicalEncoder.encode(this, SCHEMAS.get(schemaVersion));
    }

    /**
     * @throws IllegalArgumentException if the bytes are not exactly the canonical encoding of a security advisory of a schema
     *                                  version which this version knows
     */
    static SecurityAdvisory fromBytes(byte[] securityAdvisoryBytes) throws InvalidProtocolBufferException {
        SecurityAdvisory securityAdvisory = fromProto(protobuf.SecurityAdvisory.parseFrom(securityAdvisoryBytes));
        // Protobuf reads other orders and encodings of the same values, and the model drops the fields which protobuf
        // does not know. The signature covers only the values of the schema version, so nothing else may be in the
        // bytes.
        checkArgument(Arrays.equals(securityAdvisory.encodeCanonical(), securityAdvisoryBytes),
                "The notice is not in the canonical encoding of its schema version");
        return securityAdvisory;
    }

    @Nullable
    private static <T> T as(SecurityAdvisoryContent content, Class<T> type) {
        return type.isInstance(content) ? type.cast(content) : null;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // PROTO BUFFER
    ///////////////////////////////////////////////////////////////////////////////////////////

    // Security advisories are written with encodeCanonical
    @VisibleForTesting
    protobuf.SecurityAdvisory toProtoMessage() {
        protobuf.SecurityAdvisory.Builder builder = protobuf.SecurityAdvisory.newBuilder()
                .setSchemaVersion(schemaVersion)
                .setNetwork(network)
                .setDate(date);
        content.addToProto(builder);
        return builder.build();
    }

    // Received bytes are read only with fromBytes
    @VisibleForTesting
    static SecurityAdvisory fromProto(protobuf.SecurityAdvisory proto) {
        SecurityAdvisoryContent content = switch (proto.getContentCase()) {
            case SOFTWARE_SECURITY_ADVISORY -> SoftwareSecurityAdvisory.fromProto(proto.getSoftwareSecurityAdvisory());
            case TRADE_SECURITY_ADVISORY -> TradeSecurityAdvisory.fromProto(proto.getTradeSecurityAdvisory());
            case NODE_SECURITY_ADVISORY -> NodeSecurityAdvisory.fromProto(proto.getNodeSecurityAdvisory());
            case CONTENT_NOT_SET -> throw new IllegalArgumentException("The type of the notice is unknown");
        };
        return new SecurityAdvisory(proto.getSchemaVersion(), proto.getNetwork(), proto.getDate(), content);
    }
}
