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

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;

import lombok.EqualsAndHashCode;
import lombok.Getter;

import static com.google.common.base.Preconditions.checkArgument;

@Getter
@EqualsAndHashCode
public final class SignedNotice implements Canonical {
    // A P2P message has at most 200 kB
    static final int MAX_NOTICE_SIZE = 150 * 1024;
    // A PGP signature of a 4096-bit RSA key has about 600 bytes. The rest is for other kinds of keys, as a node refuses
    // all data of a response which contains a larger signature.
    static final int MAX_SIGNATURE_SIZE = 10_000;

    private final byte[] noticeBytes;
    private final byte[] signature;

    SignedNotice(byte[] noticeBytes, byte[] signature) {
        checkArgument(noticeBytes.length <= MAX_NOTICE_SIZE, "The notice is too large");
        checkArgument(signature.length <= MAX_SIGNATURE_SIZE, "The signature of the notice is too large");
        this.noticeBytes = noticeBytes.clone();
        this.signature = signature.clone();
    }

    public byte[] getNoticeBytes() {
        return noticeBytes.clone();
    }

    public byte[] getSignature() {
        return signature.clone();
    }

    /**
     * @throws IllegalArgumentException if the bytes are not exactly the canonical encoding of a notice of a schema
     *                                  version which this version knows
     */
    public Notice getNotice() throws InvalidProtocolBufferException {
        return Notice.fromBytes(noticeBytes);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // PROTO BUFFER
    ///////////////////////////////////////////////////////////////////////////////////////////

    public protobuf.SignedNotice toProtoMessage() {
        return protobuf.SignedNotice.newBuilder()
                .setNoticeBytes(ByteString.copyFrom(noticeBytes))
                .setSignature(ByteString.copyFrom(signature))
                .build();
    }

    public static SignedNotice fromProto(protobuf.SignedNotice proto) {
        return new SignedNotice(proto.getNoticeBytes().toByteArray(), proto.getSignature().toByteArray());
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Canonical
    ///////////////////////////////////////////////////////////////////////////////////////////

    public static final CanonicalSchema<SignedNotice> SCHEMA = CanonicalSchema.<SignedNotice>newBuilder()
            .bytes(1, SignedNotice::getNoticeBytes)
            .bytes(2, SignedNotice::getSignature)
            .build();

    @Override
    public byte[] encodeCanonical(CanonicalEncoder canonicalEncoder) {
        return canonicalEncoder.encode(this, SCHEMA);
    }
}
