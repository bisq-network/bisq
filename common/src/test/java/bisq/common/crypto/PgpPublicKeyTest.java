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

import org.bouncycastle.bcpg.ArmoredInputStream;
import org.bouncycastle.bcpg.ArmoredOutputStream;
import org.bouncycastle.bcpg.BCPGInputStream;
import org.bouncycastle.bcpg.MPInteger;
import org.bouncycastle.bcpg.RSAPublicBCPGKey;
import org.bouncycastle.openpgp.PGPException;
import org.bouncycastle.openpgp.PGPPublicKey;
import org.bouncycastle.openpgp.PGPPublicKeyRing;
import org.bouncycastle.openpgp.PGPSignature;
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator;
import org.bouncycastle.openpgp.operator.bc.BcPGPContentVerifierBuilderProvider;

import com.google.common.primitives.Bytes;
import com.google.common.primitives.Ints;
import com.google.common.primitives.Shorts;

import com.sun.management.ThreadMXBean;

import java.lang.management.ManagementFactory;

import java.math.BigInteger;

import java.nio.charset.StandardCharsets;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The files are from GnuPG 2.4.7. The keys were created only for them: an RSA key as a release signer has it, an
 * Ed25519 key with and one without a signing subkey, an Ed25519 key which only certifies its signing subkey, an ECDSA
 * key and an Ed448 key. The signatures were created with <code>gpg --armor --detach-sign</code>. Each file name says
 * which other key, text or option was used. The first number of the signature with the short number starts with a
 * zero byte, which GnuPG does not write.
 */
class PgpPublicKeyTest {
    private static final String FINGERPRINT = "D4463D5BEC46494831A7F4608C3ACB52C74C1E7B";
    private static final String PRIMARY_KEY_FINGERPRINT = "2E194543CD420B3F2BB95AFD136D991D3DEA924B";
    private static final String SUBKEY_FINGERPRINT = "144781D47076940DECF974AD501E79B5F1F0C99F";
    private static final String ED25519_FINGERPRINT = "1CF32F8C78DFDEA300E39628D49791EAEBB2EA1A";
    private static final String CERTIFY_ONLY_KEY_FINGERPRINT = "A11BA4E5420C73E02A3C453CE9E8D96D1B872E67";
    private static final String SUBKEY_OF_CERTIFY_ONLY_KEY_FINGERPRINT = "E4F466EC583CEB797641689BEF01B9E80EE68A4A";
    private static final BigInteger ED25519_ORDER = BigInteger.ONE.shiftLeft(252)
            .add(new BigInteger("27742317777372353535851937790883648493"));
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
        assertFalse(key.hasSigned(TEXT, dearmor(file)));
        assertFalse(isReadAsSignatureOfTheKey(readString(file)));
    }

    @ParameterizedTest
    @CsvSource({"signer.asc, " + FINGERPRINT + ", signature.asc",
            "signer-with-subkey.asc, " + PRIMARY_KEY_FINGERPRINT + ", primary-key-signature.asc",
            "signer-with-subkey.asc, " + SUBKEY_FINGERPRINT + ", subkey-signature.asc",
            "ed25519-signer.asc, " + ED25519_FINGERPRINT + ", short-number-signature.asc"})
    void acceptsAndKeepsTheEncodingOfGnuPG(String keyFile, String fingerprint, String signatureFile) {
        byte[] signature = dearmor(signatureFile);

        assertTrue(new PgpPublicKey(read(keyFile), fingerprint).hasSigned(TEXT, signature));
        assertArrayEquals(signature, readSignature(signatureFile));
    }

    // Anyone can write a signature of the key in another encoding. The program of a signer can do so as well.
    @ParameterizedTest
    @CsvSource({"signer.asc, " + FINGERPRINT + ", signature.asc",
            "ed25519-signer.asc, " + ED25519_FINGERPRINT + ", short-number-signature.asc"})
    void refusesOtherEncodingsAndConvertsThoseOfTheSigner(String keyFile, String fingerprint, String signatureFile) {
        PgpPublicKey signer = new PgpPublicKey(read(keyFile), fingerprint);
        byte[] signature = dearmor(signatureFile);

        getOtherEncodings(signature).forEach((name, otherEncoding) -> {
            assertTrue(isValidForTheLibrary(keyFile, otherEncoding), name);
            assertFalse(signer.hasSigned(TEXT, otherEncoding), name);
            assertArrayEquals(signature, PgpPublicKey.readSignature(armor(otherEncoding)), name);
        });
    }

    // Anyone can calculate the start of the hash, so it must not be enough
    @Test
    void refusesASignatureOfAnotherTextWithEveryStartOfTheHash() {
        PgpPublicKey signer = new PgpPublicKey(read("ed25519-signer.asc"), ED25519_FINGERPRINT);
        SignatureParts parts = SignatureParts.of(dearmor("short-number-signature.asc"));
        byte[] otherText = "Another text".getBytes(StandardCharsets.UTF_8);

        for (int startOfHash = 0; startOfHash < 1 << 16; startOfHash++) {
            assertFalse(signer.hasSigned(otherText, SignatureParts.toPacket(parts.signed(), parts.keyId(),
                    Shorts.toByteArray((short) startOfHash), parts.numbers())));
        }
    }

    // The library ignores the key ID and the start of the hash, and it also reads a second number which is too long
    @Test
    void refusesOtherValuesWhichAreValidForTheLibrary() {
        PgpPublicKey signer = new PgpPublicKey(read("ed25519-signer.asc"), ED25519_FINGERPRINT);
        SignatureParts parts = SignatureParts.of(dearmor("short-number-signature.asc"));
        byte[] first = parts.firstNumber();
        byte[] second = Arrays.copyOfRange(parts.numbers(), 2 + first.length + 2, parts.numbers().length);
        byte[] otherKeyId = parts.keyId().clone();
        otherKeyId[otherKeyId.length - 1]++;
        byte[] otherStartOfHash = {(byte) (parts.startOfHash()[0] + 1), parts.startOfHash()[1]};
        byte[] otherFirst = first.clone();
        otherFirst[first.length - 1]++;
        byte[] longSecond = Bytes.concat(new byte[]{first[first.length - 1]}, new byte[32 - second.length], second);

        for (byte[] signature : new byte[][]{
                SignatureParts.toPacket(parts.signed(), otherKeyId, parts.startOfHash(), parts.numbers()),
                SignatureParts.toPacket(parts.signed(), parts.keyId(), otherStartOfHash, parts.numbers()),
                SignatureParts.toPacket(parts.signed(), parts.keyId(), parts.startOfHash(),
                        Bytes.concat(encodeNumber(otherFirst), encodeNumber(longSecond)))}) {
            assertTrue(isValidForTheLibrary("ed25519-signer.asc", signature));
            assertFalse(signer.hasSigned(TEXT, signature));
            assertFalse(signer.hasSigned(TEXT, PgpPublicKey.readSignature(armor(signature))));
        }
    }

    // Their encoding is right, and without a limit of the numbers both would be valid. Only the library checks it.
    @Test
    void refusesNumbersBeyondTheirLimit() {
        PgpPublicKey ed25519Key = new PgpPublicKey(read("ed25519-signer.asc"), ED25519_FINGERPRINT);
        SignatureParts ed25519Parts = SignatureParts.of(dearmor("short-number-signature.asc"));
        byte[] first = ed25519Parts.firstNumber();
        // Little-endian, unlike the numbers of OpenPGP
        byte[] second = Arrays.copyOfRange(ed25519Parts.numbers(), 2 + first.length + 2, ed25519Parts.numbers().length);
        Bytes.reverse(second);
        byte[] secondPlusOrder = new BigInteger(1, second).add(ED25519_ORDER).toByteArray();
        Bytes.reverse(secondPlusOrder);
        SignatureParts rsaParts = SignatureParts.of(dearmor("signature.asc"));
        BigInteger modulus = ((RSAPublicBCPGKey) readKey("signer.asc").getPublicKeyPacket().getKey()).getModulus();
        byte[] numberPlusModulus = new BigInteger(1, rsaParts.firstNumber()).add(modulus).toByteArray();

        assertFalse(ed25519Key.hasSigned(TEXT, SignatureParts.toPacket(ed25519Parts.signed(), ed25519Parts.keyId(),
                ed25519Parts.startOfHash(), Bytes.concat(encodeNumber(first), encodeNumber(secondPlusOrder)))));
        assertFalse(key.hasSigned(TEXT, SignatureParts.toPacket(rsaParts.signed(), rsaParts.keyId(),
                rsaParts.startOfHash(), encodeNumber(numberPlusModulus))));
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
        // Old-format signature packet (0x88), body length 12, v6 signature, type 0, key alg 27, hash alg 8,
        // hashed subpacket length 0x7fffffff (2 GiB), 0x00200000 (2 MiB), or 0xffffffff
        byte[] v6TwoGigHashed = new byte[]{
                (byte) 0x88, 12, 6, 0, 27, 8,
                0x7f, (byte) 0xff, (byte) 0xff, (byte) 0xff,
                0, 0, 0, 0
        };
        byte[] v6TwoMegHashed = new byte[]{
                (byte) 0x88, 12, 6, 0, 27, 8,
                0x00, 0x20, 0x00, 0x00,
                0, 0, 0, 0
        };
        // The same behind a body length of two bytes (0x89)
        byte[] v6TwoMegHashedAfterLongerLength = new byte[]{
                (byte) 0x89, 0, 12, 6, 0, 27, 8,
                0x00, 0x20, 0x00, 0x00,
                0, 0, 0, 0
        };
        byte[] v6TwoMegUnhashed = new byte[]{
                (byte) 0x88, 12, 6, 0, 27, 8,
                0, 0, 0, 0,
                0x00, 0x20, 0x00, 0x00
        };
        byte[] v6UnsignedMax = new byte[]{
                (byte) 0x88, 12, 6, 0, 27, 8,
                (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff,
                0, 0, 0, 0
        };
        // v4 signature with 65535 hashed subpacket length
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
        assertFalse(key.hasSigned(TEXT, v6TwoMegHashedAfterLongerLength));
        assertFalse(key.hasSigned(TEXT, v6TwoMegUnhashed));
        assertFalse(key.hasSigned(TEXT, v6UnsignedMax));
        assertFalse(key.hasSigned(TEXT, v4InflatedHashed));
        assertFalse(key.hasSigned(TEXT, partialBodyLength));

        // The library would allocate the length before it reads the subpackets
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        for (byte[] signature : new byte[][]{v6TwoMegHashed, v6TwoMegHashedAfterLongerLength}) {
            long allocatedBefore = threads.getCurrentThreadAllocatedBytes();
            assertFalse(key.hasSigned(TEXT, signature));
            assertTrue(threads.getCurrentThreadAllocatedBytes() - allocatedBefore < 1024 * 1024);
        }
    }

    @Test
    void refusesAnotherKeyThanTheExpectedOne() {
        assertThrows(IllegalArgumentException.class,
                () -> new PgpPublicKey(read("signer.asc"), PRIMARY_KEY_FINGERPRINT));
        assertThrows(IllegalArgumentException.class, () -> new PgpPublicKey(read("signature.asc"), FINGERPRINT));
        assertThrows(IllegalArgumentException.class, () -> new PgpPublicKey(new byte[0], FINGERPRINT));
    }

    // GnuPG refuses to sign a document with a primary key which only certifies its subkeys. A signer who lists such a
    // key could sign no security advisory. The subkey for signing is the key to list.
    @Test
    void refusesAKeyWhichIsNotForSigning() {
        byte[] publicKeys = read("certify-only-signer.asc");

        assertThrows(IllegalArgumentException.class, () -> new PgpPublicKey(publicKeys, CERTIFY_ONLY_KEY_FINGERPRINT));
        PgpPublicKey subkey = new PgpPublicKey(publicKeys, SUBKEY_OF_CERTIFY_ONLY_KEY_FINGERPRINT);
        assertTrue(subkey.hasSigned(TEXT, readSignature("certify-only-signer-signature.asc")));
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
        assertFalse(isReadAsSignatureOfTheKey(text));
    }

    private boolean isReadAsSignatureOfTheKey(String text) {
        try {
            return key.hasSigned(TEXT, PgpPublicKey.readSignature(text));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    // The parts of a packet as GnuPG has written it for these tests
    private record SignatureParts(byte[] signed, byte[] keyId, byte[] startOfHash, byte[] numbers) {
        private static SignatureParts of(byte[] signature) {
            byte[] body = Arrays.copyOfRange(signature, signature[0] == (byte) 0x88 ? 2 : 3, signature.length);
            return new SignatureParts(Arrays.copyOf(body, 35),
                    Arrays.copyOfRange(body, 37, 47),
                    Arrays.copyOfRange(body, 47, 49),
                    Arrays.copyOfRange(body, 49, body.length));
        }

        private byte[] firstNumber() {
            int bits = Shorts.fromByteArray(numbers);
            return Arrays.copyOfRange(numbers, 2, 2 + (bits + 7) / 8);
        }

        private static byte[] toPacket(byte[] signed, byte[] unsignedSubpackets, byte[] startOfHash, byte[] numbers) {
            byte[] body = Bytes.concat(signed, Shorts.toByteArray((short) unsignedSubpackets.length),
                    unsignedSubpackets, startOfHash, numbers);
            return body.length < 256 ?
                    Bytes.concat(new byte[]{(byte) 0x88, (byte) body.length}, body) :
                    Bytes.concat(new byte[]{(byte) 0x89}, Shorts.toByteArray((short) body.length), body);
        }
    }

    private static Map<String, byte[]> getOtherEncodings(byte[] signature) {
        SignatureParts parts = SignatureParts.of(signature);
        byte[] signed = parts.signed();
        byte[] keyId = parts.keyId();
        byte[] startOfHash = parts.startOfHash();
        byte[] numbers = parts.numbers();
        byte[] body = Arrays.copyOfRange(signature, signature[0] == (byte) 0x88 ? 2 : 3, signature.length);
        byte[] bodyLength = Ints.toByteArray(body.length);
        byte[] criticalKeyId = keyId.clone();
        criticalKeyId[1] |= (byte) 0x80;
        byte[] longerSignedSubpacket = signed.clone();
        longerSignedSubpacket[29]++;
        byte[] firstNumber = parts.firstNumber();
        byte[] otherNumbers = Arrays.copyOfRange(numbers, 2 + firstNumber.length, numbers.length);
        byte[] otherBitCount = Bytes.concat(Shorts.toByteArray((short) (Shorts.fromByteArray(numbers) - 1)),
                firstNumber, otherNumbers);

        Map<String, byte[]> encodings = new LinkedHashMap<>();
        encodings.put("new packet format", Bytes.concat(new byte[]{(byte) 0xC2, (byte) 0xFF}, bodyLength, body));
        encodings.put("longer length of the packet", Bytes.concat(new byte[]{(byte) 0x8A}, bodyLength, body));
        encodings.put("no length of the packet", Bytes.concat(new byte[]{(byte) 0x8B}, body));
        encodings.put("no key ID", SignatureParts.toPacket(signed, new byte[0], startOfHash, numbers));
        encodings.put("two key IDs", SignatureParts.toPacket(signed, Bytes.concat(keyId, keyId), startOfHash, numbers));
        encodings.put("critical key ID", SignatureParts.toPacket(signed, criticalKeyId, startOfHash, numbers));
        encodings.put("longer length of the key ID", SignatureParts.toPacket(signed,
                Bytes.concat(new byte[]{(byte) 0xFF, 0, 0, 0}, keyId), startOfHash, numbers));
        encodings.put("other unsigned subpacket", SignatureParts.toPacket(signed,
                Bytes.concat(keyId, new byte[]{3, 100, 1, 2}), startOfHash, numbers));
        encodings.put("other length of a signed subpacket", SignatureParts.toPacket(longerSignedSubpacket, keyId,
                startOfHash, numbers));
        encodings.put("number with a leading zero byte", SignatureParts.toPacket(signed, keyId, startOfHash,
                Bytes.concat(Shorts.toByteArray((short) ((firstNumber.length + 1) * 8)), new byte[1], firstNumber,
                        otherNumbers)));
        encodings.put("other count of bits", SignatureParts.toPacket(signed, keyId, startOfHash, otherBitCount));
        encodings.put("bytes after the numbers", SignatureParts.toPacket(signed, keyId, startOfHash,
                Bytes.concat(numbers, new byte[1])));
        return encodings;
    }

    private static byte[] encodeNumber(byte[] number) {
        try {
            return new MPInteger(new BigInteger(1, number)).getEncoded();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean isValidForTheLibrary(String keyFile, byte[] signature) {
        try {
            PGPSignature pgpSignature = new PGPSignature(new BCPGInputStream(new ByteArrayInputStream(signature)));
            pgpSignature.init(new BcPGPContentVerifierBuilderProvider(), readKey(keyFile));
            pgpSignature.update(TEXT);
            return pgpSignature.verify();
        } catch (IOException | PGPException e) {
            throw new IllegalStateException(e);
        }
    }

    private static PGPPublicKey readKey(String file) {
        try {
            return new PGPPublicKeyRing(dearmor(file), new BcKeyFingerprintCalculator()).getPublicKey();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String armor(byte[] signature) {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        try (ArmoredOutputStream armoredOutputStream = new ArmoredOutputStream(outputStream)) {
            armoredOutputStream.write(signature);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return outputStream.toString(StandardCharsets.UTF_8);
    }

    private static byte[] dearmor(String file) {
        try (InputStream inputStream = new ArmoredInputStream(new ByteArrayInputStream(read(file)))) {
            return inputStream.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
