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
 * The PGP keys which can sign notices. Each type of notice has its own list of keys, and one signature of one of them
 * is enough.
 * See docs/specifications/application/signed-notices.md.
 */
@Singleton
public class NoticeSigners {
    // Separates the signature from others which the same key creates. The schema version follows.
    private static final String DOMAIN = "bisq-notice-v";
    // Its secret key is in core/src/test/resources/notices/developer-secret-key.asc
    private static final String DEVELOPER_KEY = "5559F1C2EB08B1B9F22CF7A4B682233DAB2E96D7";

    private final Map<NoticeType, List<NoticeSigner>> signersByType;

    @Inject
    public NoticeSigners(Config config) {
        this(getSignersByType(config.getBaseCurrencyNetwork(), config.useDevPrivilegeKeys));
    }

    @VisibleForTesting
    NoticeSigners(Map<NoticeType, List<NoticeSigner>> signersByType) {
        this.signersByType = new EnumMap<>(signersByType);
    }

    @VisibleForTesting
    static Map<NoticeType, List<NoticeSigner>> getSignersByType(BaseCurrencyNetwork network,
                                                                boolean useDevPrivilegeKeys) {
        // The secret key of the developer key is public, so a network with real bitcoin never accepts it
        boolean realBitcoin = NetworkParameters.ID_MAINNET.equals(network.getParameters().getId());
        List<NoticeSigner> devSigners = realBitcoin || !useDevPrivilegeKeys ?
                List.of() :
                pgpKeys("developer", DEVELOPER_KEY);
        Map<NoticeType, List<NoticeSigner>> signersByType = new EnumMap<>(NoticeType.class);
        for (NoticeType type : NoticeType.values()) {
            signersByType.put(type, Stream.concat(getSignersOfRelease(type).stream(), devSigners.stream()).toList());
        }
        return signersByType;
    }

    // Also for the other networks, where the signers can practise. A notice names its network.
    private static List<NoticeSigner> getSignersOfRelease(NoticeType type) {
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

    private static List<NoticeSigner> pgpKeys(String directory, String... fingerprints) {
        return Stream.of(fingerprints).map(fingerprint -> pgpKey(directory, fingerprint)).toList();
    }

    // The last 8 digits of the fingerprint name the file
    private static NoticeSigner pgpKey(String directory, String fingerprint) {
        String file = "/keys/notices/" + directory + "/" + fingerprint.substring(fingerprint.length() - 8) + ".asc";
        try (InputStream inputStream = NoticeSigners.class.getResourceAsStream(file)) {
            byte[] armoredPublicKey = checkNotNull(inputStream, "%s is missing", file).readAllBytes();
            return new NoticeSigner(new PgpPublicKey(armoredPublicKey, fingerprint));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public List<NoticeSigner> getSigners(NoticeType type) {
        return signersByType.getOrDefault(type, List.of());
    }

    /**
     * @return the key which has signed the notice, empty if none of the keys for its type has
     */
    public Optional<NoticeSigner> findSigner(SignedNotice signedNotice) {
        Notice notice;
        try {
            notice = signedNotice.getNotice();
        } catch (InvalidProtocolBufferException | IllegalArgumentException e) {
            return Optional.empty();
        }
        // Of the values which the node uses. The notice bytes are their encoding.
        String text = getTextToSign(notice);
        byte[] signature = signedNotice.getSignature();
        return getSigners(notice.getType()).stream()
                .filter(signer -> signer.hasSigned(text, signature))
                .findFirst();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Signing
    ///////////////////////////////////////////////////////////////////////////////////////////

    /**
     * @return what the owner of a PGP key signs
     */
    public static String getTextToSign(Notice notice) {
        return DOMAIN + notice.getSchemaVersion() + ":" + Hex.encode(Hash.getSha256Hash(notice.encodeCanonical()));
    }

    /**
     * @throws IllegalArgumentException if the signature cannot be read
     */
    public static SignedNotice withPgpSignature(Notice notice, String armoredSignature) {
        return new SignedNotice(notice.encodeCanonical(), PgpPublicKey.readSignature(armoredSignature));
    }
}
