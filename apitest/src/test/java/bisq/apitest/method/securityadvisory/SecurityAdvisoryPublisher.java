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

package bisq.apitest.method.securityadvisory;

import bisq.apitest.dao.DaoTestUtils;

import bisq.core.securityadvisory.SecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryContent;
import bisq.core.securityadvisory.SecurityAdvisorySigners;

import bisq.common.util.Hex;

import org.bouncycastle.bcpg.ArmoredInputStream;
import org.bouncycastle.bcpg.ArmoredOutputStream;
import org.bouncycastle.bcpg.BCPGOutputStream;
import org.bouncycastle.bcpg.HashAlgorithmTags;
import org.bouncycastle.bcpg.PacketFormat;
import org.bouncycastle.openpgp.PGPException;
import org.bouncycastle.openpgp.PGPSecretKey;
import org.bouncycastle.openpgp.PGPSecretKeyRing;
import org.bouncycastle.openpgp.PGPSignature;
import org.bouncycastle.openpgp.PGPSignatureGenerator;
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator;
import org.bouncycastle.openpgp.operator.bc.BcPGPContentSignerBuilder;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import java.nio.charset.StandardCharsets;

import java.time.Duration;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import java.util.Locale;
import java.util.Objects;

/**
 * Signs a security advisory with the developer key, as a signer does with GnuPG, and lets the seed node of the test stack
 * publish it, as the desktop application of the signer does. The nodes accept the developer key only off mainnet.
 */
final class SecurityAdvisoryPublisher {
    // The secret part of the developer key of the core tests, see apitest/build.gradle
    private static final String SECRET_KEY_RESOURCE = "/notices/developer-secret-key.asc";
    private static final String NETWORK = "BTC_REGTEST";
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    private final PGPSecretKey secretKey;
    private long lastDate;

    SecurityAdvisoryPublisher() {
        try (InputStream inputStream = SecurityAdvisoryPublisher.class.getResourceAsStream(SECRET_KEY_RESOURCE)) {
            secretKey = new PGPSecretKeyRing(new ArmoredInputStream(
                    Objects.requireNonNull(inputStream, SECRET_KEY_RESOURCE)), new BcKeyFingerprintCalculator())
                    .getSecretKey();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (PGPException e) {
            throw new IllegalStateException(e);
        }
    }

    // As the nodes show the key of the signer
    String getFingerprint() {
        return Hex.encode(secretKey.getPublicKey().getFingerprint()).toUpperCase(Locale.ROOT);
    }

    /**
     * The security advisory replaces the one of its type which the nodes hold.
     */
    void publish(SecurityAdvisoryContent content) {
        // The nodes ignore a security advisory which is not newer than the one they hold
        lastDate = Math.max(System.currentTimeMillis(), lastDate + 1);
        SecurityAdvisory securityAdvisory = new SecurityAdvisory(NETWORK, lastDate, content);
        byte[] signedSecurityAdvisory = SecurityAdvisorySigners.withPgpSignature(securityAdvisory, sign(SecurityAdvisorySigners.getTextToSign(securityAdvisory)))
                .toProtoMessage()
                .toByteArray();
        HttpRequest request = HttpRequest.newBuilder(DaoTestUtils.seedUri("/publish-notice"))
                .timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.ofByteArray(signedSecurityAdvisory))
                .build();
        try {
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new IllegalStateException("The seed node did not publish the notice: " + response.body());
            }
        } catch (IOException e) {
            throw new UncheckedIOException("The seed node did not take the notice", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while the seed node published the notice", e);
        }
    }

    // What gpg --armor --detach-sign writes for the text
    private String sign(String text) {
        try {
            PGPSignatureGenerator generator = new PGPSignatureGenerator(new BcPGPContentSignerBuilder(
                    secretKey.getPublicKey().getAlgorithm(), HashAlgorithmTags.SHA256), secretKey.getPublicKey());
            generator.init(PGPSignature.BINARY_DOCUMENT, secretKey.extractPrivateKey(null));
            generator.update(text.getBytes(StandardCharsets.UTF_8));
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            try (ArmoredOutputStream armoredOutputStream = new ArmoredOutputStream(outputStream)) {
                generator.generate().encode(new BCPGOutputStream(armoredOutputStream, PacketFormat.LEGACY));
            }
            return outputStream.toString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (PGPException e) {
            throw new IllegalStateException(e);
        }
    }
}
