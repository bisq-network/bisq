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
 * Carries a signed notice through the P2P network. Any node can publish a notice which a signer has signed, so the
 * owner of the storage entry has no say over it.
 */
@Getter
@EqualsAndHashCode
public final class NoticePayload implements ProtectedStoragePayload, ExpirablePayload, CapabilityRequiringPayload {
    public static final long TTL = TimeUnit.DAYS.toMillis(180);

    private final SignedNotice signedNotice;
    private final byte[] ownerPubKeyBytes;
    @EqualsAndHashCode.Exclude
    private final PublicKey ownerPubKey;

    public NoticePayload(SignedNotice signedNotice, PublicKey ownerPubKey) {
        this(signedNotice, Sig.getPublicKeyBytes(ownerPubKey));
    }

    private NoticePayload(SignedNotice signedNotice, byte[] ownerPubKeyBytes) {
        this.signedNotice = signedNotice;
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
                .setNoticePayload(protobuf.NoticePayload.newBuilder()
                        .setSignedNotice(signedNotice.toProtoMessage())
                        .setOwnerPubKeyBytes(ByteString.copyFrom(ownerPubKeyBytes)))
                .build();
    }

    public static NoticePayload fromProto(protobuf.NoticePayload proto) {
        return new NoticePayload(SignedNotice.fromProto(proto.getSignedNotice()),
                proto.getOwnerPubKeyBytes().toByteArray());
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Canonical
    ///////////////////////////////////////////////////////////////////////////////////////////

    public static final CanonicalSchema<NoticePayload> SCHEMA = CanonicalSchema.oneof("StoragePayload",
            11,
            CanonicalSchema.<NoticePayload>newBuilder()
                    .compose(1, NoticePayload::getSignedNotice, SignedNotice.SCHEMA)
                    .bytes(2, NoticePayload::getOwnerPubKeyBytes));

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
        return new Capabilities(Capability.SIGNED_NOTICE);
    }
}
