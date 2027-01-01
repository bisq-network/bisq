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

import bisq.common.config.BaseCurrencyNetwork;
import bisq.common.config.Config;
import bisq.common.crypto.Hash;
import bisq.common.crypto.PgpPublicKey;
import bisq.common.util.Hex;

import org.bitcoinj.core.NetworkParameters;

import com.google.protobuf.InvalidProtocolBufferException;

import javax.inject.Inject;
import javax.inject.Singleton;

import com.google.common.annotations.VisibleForTesting;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkNotNull;

/**
 * The PGP keys which can sign security advisories. Each type of security advisory has its own list of keys, and one signature of one of them
 * is enough.
 * See docs/specifications/application/security-advisories.md.
 */
@Singleton
public class SecurityAdvisorySigners {
    // Separates the signature from others which the same key creates. The schema version follows.
    private static final String DOMAIN = "bisq-notice-v";
    // Its secret key is in core/src/test/resources/notices/developer-secret-key.asc
    private static final String DEVELOPER_KEY = "5559F1C2EB08B1B9F22CF7A4B682233DAB2E96D7";

    private final Map<SecurityAdvisoryType, List<SecurityAdvisorySigner>> signersByType;

    @Inject
    public SecurityAdvisorySigners(Config config) {
        this(getSignersByType(config.getBaseCurrencyNetwork(), config.useDevPrivilegeKeys));
    }

    @VisibleForTesting
    SecurityAdvisorySigners(Map<SecurityAdvisoryType, List<SecurityAdvisorySigner>> signersByType) {
        this.signersByType = new EnumMap<>(signersByType);
    }

    @VisibleForTesting
    static Map<SecurityAdvisoryType, List<SecurityAdvisorySigner>> getSignersByType(BaseCurrencyNetwork network,
                                                                boolean useDevPrivilegeKeys) {
        // The secret key of the developer key is public, so a network with real bitcoin never accepts it
        boolean realBitcoin = NetworkParameters.ID_MAINNET.equals(network.getParameters().getId());
        List<SecurityAdvisorySigner> devSigners = realBitcoin || !useDevPrivilegeKeys ?
                List.of() :
                pgpKeys("developer", DEVELOPER_KEY);
        Map<SecurityAdvisoryType, List<SecurityAdvisorySigner>> signersByType = new EnumMap<>(SecurityAdvisoryType.class);
        for (SecurityAdvisoryType type : SecurityAdvisoryType.values()) {
            signersByType.put(type, Stream.concat(getSignersOfRelease(type).stream(), devSigners.stream()).toList());
        }
        return signersByType;
    }

    // Also for the other networks, where the signers can practise. A security advisory names its network.
    private static List<SecurityAdvisorySigner> getSignersOfRelease(SecurityAdvisoryType type) {
        return switch (type) {
            // For now the keys of the releases sign every type. The lists and directories are separate, so that each
            // type can get other keys.
            case SOFTWARE -> pgpKeys("software",
                    "B8A5D214ADFAA387A14C8BCF02AA2BAE387C8307",
                    "B493319106CC3D1F252E19CBF806F422E222AA02");
            case TRADE -> pgpKeys("trade",
                    "B8A5D214ADFAA387A14C8BCF02AA2BAE387C8307",
                    "B493319106CC3D1F252E19CBF806F422E222AA02");
            case NODE -> pgpKeys("node",
                    "B8A5D214ADFAA387A14C8BCF02AA2BAE387C8307",
                    "B493319106CC3D1F252E19CBF806F422E222AA02");
        };
    }

    private static List<SecurityAdvisorySigner> pgpKeys(String directory, String... fingerprints) {
        return Stream.of(fingerprints).map(fingerprint -> pgpKey(directory, fingerprint)).toList();
    }

    // The last 8 digits of the fingerprint name the file
    private static SecurityAdvisorySigner pgpKey(String directory, String fingerprint) {
        String file = "/keys/notices/" + directory + "/" + fingerprint.substring(fingerprint.length() - 8) + ".asc";
        try (InputStream inputStream = SecurityAdvisorySigners.class.getResourceAsStream(file)) {
            byte[] armoredPublicKey = checkNotNull(inputStream, "%s is missing", file).readAllBytes();
            return new SecurityAdvisorySigner(new PgpPublicKey(armoredPublicKey, fingerprint));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public List<SecurityAdvisorySigner> getSigners(SecurityAdvisoryType type) {
        return signersByType.getOrDefault(type, List.of());
    }

    /**
     * @return the key which has signed the security advisory, empty if none of the keys for its type has
     */
    public Optional<SecurityAdvisorySigner> findSigner(SignedSecurityAdvisory signedSecurityAdvisory) {
        SecurityAdvisory securityAdvisory;
        try {
            securityAdvisory = signedSecurityAdvisory.getSecurityAdvisory();
        } catch (InvalidProtocolBufferException | IllegalArgumentException e) {
            return Optional.empty();
        }
        // Of the values which the node uses. The security advisory bytes are their encoding.
        String text = getTextToSign(securityAdvisory);
        byte[] signature = signedSecurityAdvisory.getSignature();
        return getSigners(securityAdvisory.getType()).stream()
                .filter(signer -> signer.hasSigned(text, signature))
                .findFirst();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Signing
    ///////////////////////////////////////////////////////////////////////////////////////////

    /**
     * @return what the owner of a PGP key signs
     */
    public static String getTextToSign(SecurityAdvisory securityAdvisory) {
        return DOMAIN + securityAdvisory.getSchemaVersion() + ":" + Hex.encode(Hash.getSha256Hash(securityAdvisory.encodeCanonical()));
    }

    /**
     * @throws IllegalArgumentException if the signature cannot be read
     */
    public static SignedSecurityAdvisory withPgpSignature(SecurityAdvisory securityAdvisory, String armoredSignature) {
        return new SignedSecurityAdvisory(securityAdvisory.encodeCanonical(), PgpPublicKey.readSignature(armoredSignature));
    }
}
