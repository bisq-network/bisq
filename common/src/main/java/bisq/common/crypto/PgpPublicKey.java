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
    // With a weaker hash, one signature could fit two documents
    private static final Set<Integer> HASH_ALGORITHMS = Set.of(HashAlgorithmTags.SHA256,
            HashAlgorithmTags.SHA384,
            HashAlgorithmTags.SHA512);
    private static final int END_OF_PACKETS = -1;

    private final PGPPublicKey publicKey;

    /**
     * @param armoredPublicKey what <code>gpg --armor --export</code> writes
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
    }

    public String getFingerprint() {
        return Hex.encode(publicKey.getFingerprint()).toUpperCase(Locale.ROOT);
    }

    /**
     * @param signature can come from anyone and contain anything
     * @return whether it is one signature of exactly this document by this key
     */
    public boolean hasSigned(byte[] document, byte[] signature) {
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
