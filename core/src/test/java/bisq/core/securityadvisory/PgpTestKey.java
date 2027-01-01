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

import bisq.common.crypto.PgpPublicKey;
import bisq.common.util.Hex;

import org.bouncycastle.bcpg.ArmoredInputStream;
import org.bouncycastle.bcpg.ArmoredOutputStream;
import org.bouncycastle.bcpg.BCPGOutputStream;
import org.bouncycastle.bcpg.HashAlgorithmTags;
import org.bouncycastle.bcpg.PacketFormat;
import org.bouncycastle.bcpg.PublicKeyAlgorithmTags;
import org.bouncycastle.bcpg.PublicKeyPacket;
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator;
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters;
import org.bouncycastle.openpgp.PGPException;
import org.bouncycastle.openpgp.PGPKeyPair;
import org.bouncycastle.openpgp.PGPPrivateKey;
import org.bouncycastle.openpgp.PGPPublicKey;
import org.bouncycastle.openpgp.PGPPublicKeyRing;
import org.bouncycastle.openpgp.PGPSecretKey;
import org.bouncycastle.openpgp.PGPSecretKeyRing;
import org.bouncycastle.openpgp.PGPSignature;
import org.bouncycastle.openpgp.PGPSignatureGenerator;
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator;
import org.bouncycastle.openpgp.operator.bc.BcPGPContentSignerBuilder;
import org.bouncycastle.openpgp.operator.bc.BcPGPKeyPair;

import java.security.SecureRandom;

import java.nio.charset.StandardCharsets;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * A PGP key which signs security advisories as the command of the signer window does with GnuPG.
 */
public final class PgpTestKey {
    private final PGPPublicKey publicKey;
    private final PGPPrivateKey privateKey;
    private final SecurityAdvisorySigner signer;

    private PgpTestKey(PGPPublicKey publicKey, PGPPrivateKey privateKey) {
        this.publicKey = publicKey;
        this.privateKey = privateKey;
        signer = new SecurityAdvisorySigner(new PgpPublicKey(armor(publicKey),
                Hex.encode(publicKey.getFingerprint()).toUpperCase(Locale.ROOT)));
    }

    public static PgpTestKey generate() {
        Ed25519KeyPairGenerator generator = new Ed25519KeyPairGenerator();
        generator.init(new Ed25519KeyGenerationParameters(new SecureRandom()));
        try {
            PGPKeyPair keyPair = new BcPGPKeyPair(PublicKeyPacket.VERSION_4, PublicKeyAlgorithmTags.EDDSA_LEGACY,
                    generator.generateKeyPair(), new Date());
            return new PgpTestKey(keyPair.getPublicKey(), keyPair.getPrivateKey());
        } catch (PGPException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * @param resource what <code>gpg --armor --export-secret-keys</code> writes for a key without passphrase
     */
    public static PgpTestKey read(String resource) {
        try (InputStream inputStream = PgpTestKey.class.getResourceAsStream(resource)) {
            PGPSecretKey secretKey = new PGPSecretKeyRing(new ArmoredInputStream(
                    Objects.requireNonNull(inputStream, resource)), new BcKeyFingerprintCalculator()).getSecretKey();
            return new PgpTestKey(secretKey.getPublicKey(), secretKey.extractPrivateKey(null));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (PGPException e) {
            throw new IllegalStateException(e);
        }
    }

    // The same instance for each call, as a signer is compared by its key
    public SecurityAdvisorySigner toSigner() {
        return signer;
    }

    // One binary signature packet, as gpg --detach-sign writes it
    public byte[] sign(String text) {
        try {
            PGPSignatureGenerator generator = new PGPSignatureGenerator(
                    new BcPGPContentSignerBuilder(publicKey.getAlgorithm(), HashAlgorithmTags.SHA256), publicKey);
            generator.init(PGPSignature.BINARY_DOCUMENT, privateKey);
            generator.update(text.getBytes(StandardCharsets.UTF_8));
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            generator.generate().encode(new BCPGOutputStream(outputStream, PacketFormat.LEGACY));
            return outputStream.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (PGPException e) {
            throw new IllegalStateException(e);
        }
    }

    // As gpg --armor --detach-sign writes it, and as the signer pastes it into the window
    public String signArmored(String text) {
        return new String(armor(sign(text)), StandardCharsets.UTF_8);
    }

    private static byte[] armor(PGPPublicKey publicKey) {
        try {
            return armor(new PGPPublicKeyRing(List.of(publicKey)).getEncoded());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static byte[] armor(byte[] bytes) {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        try (ArmoredOutputStream armoredOutputStream = new ArmoredOutputStream(outputStream)) {
            armoredOutputStream.write(bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return outputStream.toByteArray();
    }
}
