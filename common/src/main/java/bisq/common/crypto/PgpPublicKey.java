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

package bisq.common.crypto;

import bisq.common.util.Hex;

import org.bouncycastle.bcpg.ArmoredInputStream;
import org.bouncycastle.bcpg.BCPGInputStream;
import org.bouncycastle.bcpg.HashAlgorithmTags;
import org.bouncycastle.bcpg.PacketTags;
import org.bouncycastle.bcpg.PublicKeyAlgorithmTags;
import org.bouncycastle.bcpg.PublicKeyPacket;
import org.bouncycastle.openpgp.PGPException;
import org.bouncycastle.openpgp.PGPPublicKey;
import org.bouncycastle.openpgp.PGPPublicKeyRing;
import org.bouncycastle.openpgp.PGPSignature;
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator;
import org.bouncycastle.openpgp.operator.bc.BcPGPContentVerifierBuilderProvider;

import java.nio.charset.StandardCharsets;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

import java.util.Locale;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * Verifies the signatures which a PGP key creates with <code>gpg --detach-sign</code>. An expired key still counts, as
 * an application knows only the expiry date from the time of its release.
 */
public final class PgpPublicKey {
    // RSA and Ed25519. With some other kinds of keys, such as ECDSA, anyone can make a second valid signature from the
    // signature of the key.
    private static final Set<Integer> KEY_ALGORITHMS = Set.of(PublicKeyAlgorithmTags.RSA_GENERAL,
            PublicKeyAlgorithmTags.EDDSA_LEGACY);
    // With a weaker hash, one signature could fit two documents
    private static final Set<Integer> HASH_ALGORITHMS = Set.of(HashAlgorithmTags.SHA256,
            HashAlgorithmTags.SHA384,
            HashAlgorithmTags.SHA512);
    private static final int END_OF_PACKETS = -1;

    private final PGPPublicKey publicKey;

    /**
     * @param armoredPublicKey what <code>gpg --armor --export</code> writes for an RSA or Ed25519 key
     * @param fingerprint      the full fingerprint of the key which signs, the primary key or a subkey. A reviewer can
     *                         compare it, unlike the key.
     */
    public PgpPublicKey(byte[] armoredPublicKey, String fingerprint) {
        try {
            publicKey = new PGPPublicKeyRing(new ArmoredInputStream(new ByteArrayInputStream(armoredPublicKey)),
                    new BcKeyFingerprintCalculator())
                    .getPublicKey(Hex.decode(fingerprint));
        } catch (IOException e) {
            throw new IllegalArgumentException("The PGP key cannot be read", e);
        }
        checkArgument(publicKey != null, "There is no PGP key with the fingerprint %s", fingerprint);
        // GnuPG creates an Ed448 key with the algorithm of an Ed25519 key, but with version 5
        checkArgument(publicKey.getVersion() == PublicKeyPacket.VERSION_4 &&
                        KEY_ALGORITHMS.contains(publicKey.getAlgorithm()),
                "The PGP key %s is not an RSA or Ed25519 key of version 4", fingerprint);
    }

    public String getFingerprint() {
        return Hex.encode(publicKey.getFingerprint()).toUpperCase(Locale.ROOT);
    }

    /**
     * @param signature can come from anyone and contain anything
     * @return whether it is one signature of exactly this document by this key
     */
    public boolean hasSigned(byte[] document, byte[] signature) {
        if (!hasBoundedSignaturePacket(signature)) {
            return false;
        }
        try {
            BCPGInputStream inputStream = new BCPGInputStream(new ByteArrayInputStream(signature));
            // Keeps other content away from the parsers of the many other packets
            if (inputStream.nextPacketTag() != PacketTags.SIGNATURE) {
                return false;
            }
            PGPSignature pgpSignature = new PGPSignature(inputStream);
            if (inputStream.nextPacketTag() != END_OF_PACKETS ||
                    pgpSignature.getKeyID() != publicKey.getKeyID() ||
                    pgpSignature.getSignatureType() != PGPSignature.BINARY_DOCUMENT ||
                    !HASH_ALGORITHMS.contains(pgpSignature.getHashAlgorithm())) {
                return false;
            }
            pgpSignature.init(new BcPGPContentVerifierBuilderProvider(), publicKey);
            pgpSignature.update(document);
            return pgpSignature.verify();
        } catch (IOException | PGPException | RuntimeException e) {
            return false;
        }
    }

    // BouncyCastle allocates the declared subpacket buffer before reading from the stream. Checking the single
    // signature packet's framing and subpacket vector lengths against signature.length keeps crafted packets from
    // amplifying memory allocation beyond the signature bytes themselves.
    private static boolean hasBoundedSignaturePacket(byte[] signature) {
        if (signature.length < 2) {
            return false;
        }
        int header = signature[0] & 0xff;
        if ((header & 0x80) == 0) {
            return false;
        }
        int tag;
        int bodyStart;
        long bodyLen;
        if ((header & 0x40) != 0) {
            tag = header & 0x3f;
            int firstLen = signature[1] & 0xff;
            if (firstLen < 192) {
                bodyStart = 2;
                bodyLen = firstLen;
            } else if (firstLen < 224) {
                if (signature.length < 3) {
                    return false;
                }
                bodyStart = 3;
                bodyLen = ((firstLen - 192) << 8) + (signature[2] & 0xff) + 192;
            } else if (firstLen == 255) {
                if (signature.length < 6) {
                    return false;
                }
                bodyStart = 6;
                bodyLen = readUint32(signature, 2);
            } else {
                return false;
            }
        } else {
            tag = (header >> 2) & 0x0f;
            int lenType = header & 0x03;
            switch (lenType) {
                case 0 -> {
                    bodyStart = 2;
                    bodyLen = signature[1] & 0xff;
                }
                case 1 -> {
                    if (signature.length < 3) {
                        return false;
                    }
                    bodyStart = 3;
                    bodyLen = readUint16(signature, 1);
                }
                case 2 -> {
                    if (signature.length < 5) {
                        return false;
                    }
                    bodyStart = 5;
                    bodyLen = readUint32(signature, 1);
                }
                default -> {
                    bodyStart = 1;
                    bodyLen = signature.length - 1;
                }
            }
        }
        if (tag != PacketTags.SIGNATURE || bodyLen < 1 || bodyLen != signature.length - bodyStart) {
            return false;
        }
        int bodyEnd = signature.length;
        int version = signature[bodyStart] & 0xff;
        if (version == 2 || version == 3) {
            return true;
        }
        if (version != 4 && version != 5 && version != 6) {
            return false;
        }
        int lenBytes = version == 6 ? 4 : 2;
        int pos = bodyStart + 4;
        for (int vector = 0; vector < 2; vector++) {
            if (pos + lenBytes > bodyEnd) {
                return false;
            }
            long subpacketLen = lenBytes == 4 ? readUint32(signature, pos) : readUint16(signature, pos);
            pos += lenBytes;
            if (subpacketLen > bodyEnd - pos) {
                return false;
            }
            pos += (int) subpacketLen;
        }
        return true;
    }

    private static int readUint16(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 8) | (data[offset + 1] & 0xff);
    }

    private static long readUint32(byte[] data, int offset) {
        return ((long) (data[offset] & 0xff) << 24) |
                ((long) (data[offset + 1] & 0xff) << 16) |
                ((long) (data[offset + 2] & 0xff) << 8) |
                (data[offset + 3] & 0xff);
    }

    /**
     * @param armoredSignature what <code>gpg --armor --detach-sign</code> writes
     * @throws IllegalArgumentException if it cannot be read
     */
    public static byte[] readSignature(String armoredSignature) {
        try (InputStream inputStream = new ArmoredInputStream(
                new ByteArrayInputStream(armoredSignature.getBytes(StandardCharsets.UTF_8)))) {
            return inputStream.readAllBytes();
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("The PGP signature cannot be read", e);
        }
    }
}
