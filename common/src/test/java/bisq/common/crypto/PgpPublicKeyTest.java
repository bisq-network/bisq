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

import java.nio.charset.StandardCharsets;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The files are from GnuPG 2.4.7. The keys were created only for them: an RSA key as a release signer has it, an
 * Ed25519 key with a signing subkey, an ECDSA key and an Ed448 key. <code>gpg --armor --detach-sign</code> created the
 * signatures. Each file name says which other key, text or option was used.
 */
class PgpPublicKeyTest {
    private static final String FINGERPRINT = "D4463D5BEC46494831A7F4608C3ACB52C74C1E7B";
    private static final String PRIMARY_KEY_FINGERPRINT = "2E194543CD420B3F2BB95AFD136D991D3DEA924B";
    private static final String SUBKEY_FINGERPRINT = "144781D47076940DECF974AD501E79B5F1F0C99F";
    private static final byte[] TEXT = "The signed text of the test".getBytes(StandardCharsets.UTF_8);

    private final PgpPublicKey key = new PgpPublicKey(read("signer.asc"), FINGERPRINT);

    @Test
    void acceptsTheSignatureOfTheKey() {
        String signature = readString("signature.asc");

        assertEquals(FINGERPRINT, key.getFingerprint());
        assertTrue(key.hasSigned(TEXT, PgpPublicKey.readSignature(signature)));
        assertTrue(key.hasSigned(TEXT, PgpPublicKey.readSignature(signature.replace("\n", "\r\n"))));
        assertTrue(key.hasSigned(TEXT, PgpPublicKey.readSignature("\n\n" + signature + "\n\n")));
    }

    // GnuPG signs with the subkey unless the signer asks for the primary key
    @Test
    void theFingerprintSaysWhichKeyOfAPersonSigns() {
        byte[] publicKeys = read("signer-with-subkey.asc");
        PgpPublicKey primaryKey = new PgpPublicKey(publicKeys, PRIMARY_KEY_FINGERPRINT);
        PgpPublicKey subkey = new PgpPublicKey(publicKeys, SUBKEY_FINGERPRINT);

        assertTrue(primaryKey.hasSigned(TEXT, readSignature("primary-key-signature.asc")));
        assertFalse(primaryKey.hasSigned(TEXT, readSignature("subkey-signature.asc")));
        assertTrue(subkey.hasSigned(TEXT, readSignature("subkey-signature.asc")));
        assertFalse(subkey.hasSigned(TEXT, readSignature("primary-key-signature.asc")));
        assertFalse(key.hasSigned(TEXT, readSignature("primary-key-signature.asc")));
    }

    @Test
    void aSignatureIsForExactlyTheSameDocument() {
        byte[] signature = readSignature("signature.asc");

        assertFalse(key.hasSigned(new byte[0], signature));
        assertFalse(key.hasSigned(Arrays.copyOf(TEXT, TEXT.length + 1), signature));
        assertFalse(key.hasSigned(TEXT, readSignature("other-text-signature.asc")));
    }

    // A signature in text mode does not cover the line endings
    @ParameterizedTest
    @ValueSource(strings = {"text-mode-signature.asc", "sha1-signature.asc", "two-signatures.asc", "clear-signed.asc",
            "signer.asc"})
    void refusesOtherSignaturesAndOtherContent(String file) {
        assertFalse(key.hasSigned(TEXT, readSignature(file)));
    }

    @Test
    void refusesAnIncompleteSignatureAndFurtherBytes() {
        byte[] signature = readSignature("signature.asc");

        for (int length = 0; length < signature.length; length++) {
            assertFalse(key.hasSigned(TEXT, Arrays.copyOf(signature, length)));
        }
        assertFalse(key.hasSigned(TEXT, Arrays.copyOf(signature, signature.length + 1)));
    }

    // The library throws a runtime exception for some of them
    @Test
    void refusesASignatureWithAnotherVersionOrKeyAlgorithm() {
        byte[] signature = readSignature("primary-key-signature.asc");
        PgpPublicKey ed25519Key = new PgpPublicKey(read("signer-with-subkey.asc"), PRIMARY_KEY_FINGERPRINT);
        assertTrue(ed25519Key.hasSigned(TEXT, signature));

        // After the tag and the length of the packet: the version, the type and the key algorithm
        for (int position : new int[]{2, 4}) {
            for (int value = 0; value < 256; value++) {
                byte[] changed = signature.clone();
                changed[position] = (byte) value;
                assertEquals(value == signature[position], ed25519Key.hasSigned(TEXT, changed));
            }
        }
    }

    @Test
    void refusesASignatureWithSubpacketLengthsBeyondItsBytes() {
        // New-format signature packet (0xC2), body length 12, v6 signature, type 0, key alg 27, hash alg 8,
        // hashed subpacket length 0x7fffffff (2 GiB), 0x00200000 (2 MiB), or 0xffffffff
        byte[] v6TwoGigHashed = new byte[]{
                (byte) 0xC2, 12, 6, 0, 27, 8,
                0x7f, (byte) 0xff, (byte) 0xff, (byte) 0xff,
                0, 0, 0, 0
        };
        byte[] v6TwoMegHashed = new byte[]{
                (byte) 0xC2, 12, 6, 0, 27, 8,
                0x00, 0x20, 0x00, 0x00,
                0, 0, 0, 0
        };
        byte[] v6TwoMegUnhashed = new byte[]{
                (byte) 0xC2, 12, 6, 0, 27, 8,
                0, 0, 0, 0,
                0x00, 0x20, 0x00, 0x00
        };
        byte[] v6UnsignedMax = new byte[]{
                (byte) 0xC2, 12, 6, 0, 27, 8,
                (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff,
                0, 0, 0, 0
        };
        // Old-format 1-byte length (0x88), v4 signature with 65535 hashed subpacket length
        byte[] v4InflatedHashed = new byte[]{
                (byte) 0x88, 8, 4, 0, 1, 8,
                (byte) 0xff, (byte) 0xff,
                0, 0
        };
        // New-format partial body length (0xE0)
        byte[] partialBodyLength = new byte[]{
                (byte) 0xC2, (byte) 0xE0, 4, 0, 1, 8, 0, 0, 0, 0
        };

        assertFalse(key.hasSigned(TEXT, v6TwoGigHashed));
        assertFalse(key.hasSigned(TEXT, v6TwoMegHashed));
        assertFalse(key.hasSigned(TEXT, v6TwoMegUnhashed));
        assertFalse(key.hasSigned(TEXT, v6UnsignedMax));
        assertFalse(key.hasSigned(TEXT, v4InflatedHashed));
        assertFalse(key.hasSigned(TEXT, partialBodyLength));
    }

    @Test
    void refusesAnotherKeyThanTheExpectedOne() {
        assertThrows(IllegalArgumentException.class,
                () -> new PgpPublicKey(read("signer.asc"), PRIMARY_KEY_FINGERPRINT));
        assertThrows(IllegalArgumentException.class, () -> new PgpPublicKey(read("signature.asc"), FINGERPRINT));
        assertThrows(IllegalArgumentException.class, () -> new PgpPublicKey(new byte[0], FINGERPRINT));
    }

    // Anyone can make a second valid signature from an ECDSA signature. Ed448 keys have the algorithm of Ed25519 keys.
    @ParameterizedTest
    @CsvSource({"ecdsa-signer.asc, C68DB913AB9A7D35B9B41B2050FC3FF1173709C4",
            "ed448-signer.asc, 5241CB80DDAD7EF10B61B7BD094A0D919990BC150357E2C3B18B69D2A0BE32DA"})
    void refusesOtherKindsOfKeysThanRsaAndEd25519(String keyFile, String fingerprint) {
        assertThrows(IllegalArgumentException.class, () -> new PgpPublicKey(read(keyFile), fingerprint));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "no signature", "-----BEGIN PGP SIGNATURE-----", "-----BEGIN PGP SIGNATURE-----\n\n\u20ac"})
    void aTextWithoutASignatureIsNone(String text) {
        boolean hasSigned;
        try {
            hasSigned = key.hasSigned(TEXT, PgpPublicKey.readSignature(text));
        } catch (IllegalArgumentException e) {
            hasSigned = false;
        }
        assertFalse(hasSigned);
    }

    private static byte[] readSignature(String file) {
        return PgpPublicKey.readSignature(readString(file));
    }

    private static String readString(String file) {
        return new String(read(file), StandardCharsets.UTF_8);
    }

    private static byte[] read(String file) {
        try (InputStream inputStream = PgpPublicKeyTest.class.getResourceAsStream("/pgp/" + file)) {
            return inputStream.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
