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

import bisq.core.crypto.LowRSigningKey;

import bisq.common.app.DevEnv;
import bisq.common.config.BaseCurrencyNetwork;
import bisq.common.config.Config;
import bisq.common.crypto.Hash;
import bisq.common.crypto.PgpPublicKey;
import bisq.common.util.Base64;
import bisq.common.util.Hex;

import org.bitcoinj.core.ECKey;

import com.google.protobuf.InvalidProtocolBufferException;

import javax.inject.Inject;
import javax.inject.Singleton;

import com.google.common.annotations.VisibleForTesting;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import java.math.BigInteger;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkNotNull;

/**
 * The keys which can sign notices. Each type of notice has its own list of keys, and one signature of one of them is
 * enough.
 * See docs/specifications/application/signed-notices.md.
 */
@Singleton
public class NoticeSigners {
    // Separates the signature from others which the same key creates
    private static final String DOMAIN = "bisq-notice-v1:";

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
        // The private dev key is public, so mainnet never accepts it
        List<NoticeSigner> devSigners = network.isMainnet() || !useDevPrivilegeKeys ?
                List.of() :
                DevEnv.getDevPrivilegePubKeys().stream().<NoticeSigner>map(NoticeSigner.BitcoinKey::new).toList();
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
            return new NoticeSigner.PgpKey(new PgpPublicKey(armoredPublicKey, fingerprint));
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
        NoticeType type;
        try {
            type = signedNotice.getNotice().getType();
        } catch (InvalidProtocolBufferException | IllegalArgumentException e) {
            return Optional.empty();
        }
        String text = getTextToSign(signedNotice.getNoticeBytes());
        byte[] signature = signedNotice.getSignature();
        return getSigners(type).stream()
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
        return getTextToSign(toBytes(notice));
    }

    /**
     * @throws IllegalArgumentException if the signature cannot be read
     */
    public static SignedNotice withPgpSignature(Notice notice, String armoredSignature) {
        return new SignedNotice(toBytes(notice), PgpPublicKey.readSignature(armoredSignature));
    }

    /**
     * @param privKeyAsHex a Bitcoin private key
     * @throws IllegalArgumentException if the key cannot be read
     */
    public static SignedNotice sign(Notice notice, String privKeyAsHex) {
        ECKey key;
        try {
            key = ECKey.fromPrivate(new BigInteger(1, Hex.decode(privKeyAsHex)));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("The private key cannot be read", e);
        }
        byte[] noticeBytes = toBytes(notice);
        String signature = LowRSigningKey.from(key).signMessage(getTextToSign(noticeBytes));
        return new SignedNotice(noticeBytes, Base64.decode(signature));
    }

    private static String getTextToSign(byte[] noticeBytes) {
        return DOMAIN + Hex.encode(Hash.getSha256Hash(noticeBytes));
    }

    private static byte[] toBytes(Notice notice) {
        return notice.toProtoMessage().toByteArray();
    }
}
