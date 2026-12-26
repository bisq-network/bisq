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
import org.bouncycastle.bcpg.PublicKeyAlgorithmTags;
import org.bouncycastle.bcpg.PublicKeyPacket;
import org.bouncycastle.bcpg.SignaturePacket;
import org.bouncycastle.bcpg.SignatureSubpacket;
import org.bouncycastle.bcpg.SignatureSubpacketTags;
import org.bouncycastle.bcpg.sig.IssuerKeyID;
import org.bouncycastle.bcpg.sig.KeyFlags;
import org.bouncycastle.openpgp.PGPException;
import org.bouncycastle.openpgp.PGPPublicKey;
import org.bouncycastle.openpgp.PGPPublicKeyRing;
import org.bouncycastle.openpgp.PGPSignature;
import org.bouncycastle.openpgp.PGPSignatureSubpacketVector;
import org.bouncycastle.openpgp.operator.PGPDigestCalculator;
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator;
import org.bouncycastle.openpgp.operator.bc.BcPGPContentVerifierBuilderProvider;
import org.bouncycastle.openpgp.operator.bc.BcPGPDigestCalculatorProvider;

import java.nio.charset.StandardCharsets;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import java.util.Arrays;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * Verifies the signatures which a PGP key creates with <code>gpg --detach-sign</code>. An expired key still counts, as
 * an application knows only the expiry date from the time of its release.
 * <p>
 * OpenPGP allows several encodings of one signature. Only the one which GnuPG writes counts, as anyone could otherwise
 * make other valid bytes from a signature.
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
    private static final int ED25519_NUMBER_BITS = 256;
    private static final int END_OF_PACKETS = -1;

    private final PGPPublicKey publicKey;

    /**
     * @param armoredPublicKey what <code>gpg --armor --export</code> writes for an RSA or Ed25519 key
     * @param fingerprint      the full fingerprint of the key which signs, the primary key or a subkey. A reviewer can
     *                         compare it, unlike the key.
     * @throws IllegalArgumentException if there is no such key, or if it is none which signs documents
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
        checkArgument(isForSigning(publicKey), "The PGP key %s is not for signing", fingerprint);
    }

    // The signatures of a key state its use. GnuPG does not sign documents with a key which is not for that, such as
    // a primary key which only certifies its subkeys. A key counts as one for signing if one of its signatures states
    // that use. A key without a stated use counts as well, as GnuPG signs with it. The signatures are read and not
    // verified: this guards against listing a key by mistake.
    private static boolean isForSigning(PGPPublicKey publicKey) {
        boolean hasStatedUse = false;
        Iterator<PGPSignature> signatures = publicKey.getSignatures();
        while (signatures.hasNext()) {
            PGPSignatureSubpacketVector subpackets = signatures.next().getHashedSubPackets();
            if (subpackets != null && subpackets.hasSubpacket(SignatureSubpacketTags.KEY_FLAGS)) {
                if ((subpackets.getKeyFlags() & KeyFlags.SIGN_DATA) != 0) {
                    return true;
                }
                hasStatedUse = true;
            }
        }
        return !hasStatedUse;
    }

    public String getFingerprint() {
        return Hex.encode(publicKey.getFingerprint()).toUpperCase(Locale.ROOT);
    }

    /**
     * @param signature can come from anyone and contain anything
     * @return whether it is one signature of exactly this document by this key, in the only encoding which counts
     */
    public boolean hasSigned(byte[] document, byte[] signature) {
        if (!startsLikeGnuPG(signature)) {
            return false;
        }
        try {
            SignaturePacket packet = readPacket(signature);
            if (packet.getSignatureType() != PGPSignature.BINARY_DOCUMENT ||
                    !HASH_ALGORITHMS.contains(packet.getHashAlgorithm()) ||
                    !hasNumbersOfUsualLength(packet) ||
                    !Arrays.equals(signature, encode(packet, publicKey.getKeyID(), getStartOfHash(packet, document)))) {
                return false;
            }
            PGPSignature pgpSignature = new PGPSignature(new BCPGInputStream(new ByteArrayInputStream(signature)));
            pgpSignature.init(new BcPGPContentVerifierBuilderProvider(), publicKey);
            pgpSignature.update(document);
            return pgpSignature.verify();
        } catch (IOException | PGPException | RuntimeException e) {
            return false;
        }
    }

    // The old header of a signature packet with a length of one or two bytes, then version 4. It keeps other content
    // away from the parsers of the many other packets, and version 6, for which the library allocates up to 2 MiB.
    private static boolean startsLikeGnuPG(byte[] signature) {
        return signature.length > 3 &&
                (signature[0] == (byte) 0x88 && signature[2] == SignaturePacket.VERSION_4 ||
                        signature[0] == (byte) 0x89 && signature[3] == SignaturePacket.VERSION_4);
    }

    private static SignaturePacket readPacket(byte[] signature) throws IOException {
        BCPGInputStream inputStream = new BCPGInputStream(new ByteArrayInputStream(signature));
        SignaturePacket packet = (SignaturePacket) inputStream.readPacket();
        checkArgument(inputStream.nextPacketTag() == END_OF_PACKETS, "There is more than one PGP packet");
        return packet;
    }

    // The two numbers of an Ed25519 signature have 32 bytes each. The library also reads a longer second one, so other
    // numbers would count as the same signature.
    private static boolean hasNumbersOfUsualLength(SignaturePacket packet) {
        return packet.getKeyAlgorithm() != PublicKeyAlgorithmTags.EDDSA_LEGACY ||
                Arrays.stream(packet.getSignature())
                        .allMatch(number -> number.getValue().bitLength() <= ED25519_NUMBER_BITS);
    }

    // The library ignores these two bytes in a signature
    private static byte[] getStartOfHash(SignaturePacket packet, byte[] document) throws IOException, PGPException {
        PGPDigestCalculator calculator = new BcPGPDigestCalculatorProvider().get(packet.getHashAlgorithm());
        try (OutputStream outputStream = calculator.getOutputStream()) {
            outputStream.write(document);
            outputStream.write(packet.getSignatureTrailer());
        }
        return Arrays.copyOf(calculator.getDigest(), 2);
    }

    // As GnuPG writes it. The ID of the key is the only subpacket which the signature does not cover.
    private static byte[] encode(SignaturePacket packet, long keyId, byte[] startOfHash) throws IOException {
        return new SignaturePacket(packet.getSignatureType(),
                keyId,
                packet.getKeyAlgorithm(),
                packet.getHashAlgorithm(),
                packet.getHashedSubPackets(),
                new SignatureSubpacket[]{new IssuerKeyID(false, keyId)},
                startOfHash,
                packet.getSignature())
                .getEncoded();
    }

    /**
     * @param armoredSignature what <code>gpg --armor --detach-sign</code> writes. Another program can use another
     *                         encoding.
     * @return the signature in the only encoding which counts
     * @throws IllegalArgumentException if it cannot be read
     */
    public static byte[] readSignature(String armoredSignature) {
        try (InputStream inputStream = new ArmoredInputStream(
                new ByteArrayInputStream(armoredSignature.getBytes(StandardCharsets.UTF_8)))) {
            SignaturePacket packet = readPacket(inputStream.readAllBytes());
            return encode(packet, packet.getKeyID(), packet.getFingerPrint());
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("The PGP signature cannot be read", e);
        }
    }
}
