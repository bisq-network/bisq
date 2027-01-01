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

import bisq.network.p2p.storage.payload.CapabilityRequiringPayload;
import bisq.network.p2p.storage.payload.ExpirablePayload;
import bisq.network.p2p.storage.payload.ProtectedStoragePayload;

import bisq.common.app.Capabilities;
import bisq.common.app.Capability;
import bisq.common.crypto.Sig;
import bisq.common.encoding.canonical.CanonicalEncoder;
import bisq.common.encoding.canonical.CanonicalSchema;
import bisq.common.proto.network.GetDataResponsePriority;

import com.google.protobuf.ByteString;

import java.security.PublicKey;

import java.util.concurrent.TimeUnit;

import lombok.EqualsAndHashCode;
import lombok.Getter;

/**
 * Carries a signed security advisory through the P2P network. Any node can publish a security advisory which a signer has signed, so the
 * owner of the storage entry has no say over it.
 */
@Getter
@EqualsAndHashCode
public final class SecurityAdvisoryPayload implements ProtectedStoragePayload, ExpirablePayload, CapabilityRequiringPayload {
    public static final long TTL = TimeUnit.DAYS.toMillis(180);

    private final SignedSecurityAdvisory signedSecurityAdvisory;
    private final byte[] ownerPubKeyBytes;
    @EqualsAndHashCode.Exclude
    private final PublicKey ownerPubKey;

    public SecurityAdvisoryPayload(SignedSecurityAdvisory signedSecurityAdvisory, PublicKey ownerPubKey) {
        this(signedSecurityAdvisory, Sig.getPublicKeyBytes(ownerPubKey));
    }

    private SecurityAdvisoryPayload(SignedSecurityAdvisory signedSecurityAdvisory, byte[] ownerPubKeyBytes) {
        this.signedSecurityAdvisory = signedSecurityAdvisory;
        this.ownerPubKeyBytes = ownerPubKeyBytes.clone();
        ownerPubKey = Sig.getPublicKeyFromBytes(ownerPubKeyBytes);
    }

    public byte[] getOwnerPubKeyBytes() {
        return ownerPubKeyBytes.clone();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // PROTO BUFFER
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public protobuf.StoragePayload toProtoMessage() {
        return protobuf.StoragePayload.newBuilder()
                .setSecurityAdvisoryPayload(protobuf.SecurityAdvisoryPayload.newBuilder()
                        .setSignedSecurityAdvisory(signedSecurityAdvisory.toProtoMessage())
                        .setOwnerPubKeyBytes(ByteString.copyFrom(ownerPubKeyBytes)))
                .build();
    }

    public static SecurityAdvisoryPayload fromProto(protobuf.SecurityAdvisoryPayload proto) {
        return new SecurityAdvisoryPayload(SignedSecurityAdvisory.fromProto(proto.getSignedSecurityAdvisory()),
                proto.getOwnerPubKeyBytes().toByteArray());
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Canonical
    ///////////////////////////////////////////////////////////////////////////////////////////

    public static final CanonicalSchema<SecurityAdvisoryPayload> SCHEMA = CanonicalSchema.oneof("StoragePayload",
            11,
            CanonicalSchema.<SecurityAdvisoryPayload>newBuilder()
                    .compose(1, SecurityAdvisoryPayload::getSignedSecurityAdvisory, SignedSecurityAdvisory.SCHEMA)
                    .bytes(2, SecurityAdvisoryPayload::getOwnerPubKeyBytes));

    @Override
    public byte[] encodeCanonical(CanonicalEncoder canonicalEncoder) {
        return canonicalEncoder.encode(this, SCHEMA);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // API
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public GetDataResponsePriority getGetDataResponsePriority() {
        return GetDataResponsePriority.HIGH;
    }

    @Override
    public long getTTL() {
        return TTL;
    }

    @Override
    public Capabilities getRequiredCapabilities() {
        return new Capabilities(Capability.SIGNED_SECURITY_ADVISORY);
    }
}
