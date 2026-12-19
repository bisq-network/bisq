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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import static bisq.core.notice.NoticeFixtures.NODE_NOTICE;
import static bisq.core.notice.NoticeFixtures.SIGNERS;
import static bisq.core.notice.NoticeFixtures.SOFTWARE_NOTICE;
import static bisq.core.notice.NoticeFixtures.TRADE_NOTICE;
import static bisq.core.notice.NoticeFixtures.notice;
import static bisq.core.notice.NoticeFixtures.otherSignerKey;
import static bisq.core.notice.NoticeFixtures.signBytes;
import static bisq.core.notice.NoticeFixtures.signedNotice;
import static bisq.core.notice.NoticeFixtures.signerKey;
import static bisq.core.notice.NoticeFixtures.toSigner;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class NoticeSignersTest {
    // The private key of the developer key is in the source code
    private static final String DEV_PRIV_KEY = "6ac43ea1df2a290c1c8391736aa42e4339c5cb4f110ff0257a13b63211977b7a";
    private static final NoticeSigner DEV_SIGNER = new NoticeSigner.BitcoinKey(DevEnv.getDevPrivilegePubKeys().get(0));
    private static final List<NoticeContent> CONTENTS = List.of(SOFTWARE_NOTICE, TRADE_NOTICE, NODE_NOTICE);


    ///////////////////////////////////////////////////////////////////////////////////////////
    // The keys of the release
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Test
    void theReleaseSignersSignEachTypeOfNotice() {
        NoticeSigners signers = new NoticeSigners(new Config());

        for (NoticeType type : NoticeType.values()) {
            assertEquals(List.of("B8A5D214ADFAA387A14C8BCF02AA2BAE387C8307",
                    "B493319106CC3D1F252E19CBF806F422E222AA02"), getIds(signers, type));
        }
    }

    // A key file without an entry in the list of its type would have no effect
    @ParameterizedTest
    @CsvSource({"SOFTWARE, software", "TRADE, trade", "NODE, node"})
    void theDirectoryOfATypeContainsTheKeysOfItsList(NoticeType type, String directory) throws Exception {
        Set<String> expectedFiles = getIds(new NoticeSigners(new Config()), type).stream()
                .map(fingerprint -> fingerprint.substring(fingerprint.length() - 8) + ".asc")
                .collect(Collectors.toSet());

        Path path = Path.of(NoticeSigners.class.getResource("/keys/notices/" + directory).toURI());
        try (Stream<Path> files = Files.list(path)) {
            assertEquals(expectedFiles, files.map(file -> file.getFileName().toString()).collect(Collectors.toSet()));
        }
    }

    @Test
    void mainnetNeverAcceptsTheDeveloperKey() {
        NoticeSigners signers = new NoticeSigners(new Config("--useDevPrivilegeKeys=true"));

        for (NoticeContent content : CONTENTS) {
            assertEquals(Optional.empty(), signers.findSigner(NoticeSigners.sign(notice(content, 1), DEV_PRIV_KEY)));
        }
    }

    // The signers can practise on these networks, as a notice names its network
    @ParameterizedTest
    @EnumSource(value = BaseCurrencyNetwork.class, names = {"BTC_REGTEST", "BTC_TESTNET"})
    void otherNetworksAcceptTheDeveloperKeyForEachTypeOnlyWithTheOption(BaseCurrencyNetwork network) {
        NoticeSigners mainnetSigners = new NoticeSigners(new Config());
        NoticeSigners signers = new NoticeSigners(NoticeSigners.getSignersByType(network, false));
        NoticeSigners signersWithOption = new NoticeSigners(NoticeSigners.getSignersByType(network, true));

        for (NoticeContent content : CONTENTS) {
            NoticeType type = content.getType();
            SignedNotice signedNotice = NoticeSigners.sign(notice(content, 1), DEV_PRIV_KEY);
            assertEquals(getIds(mainnetSigners, type), getIds(signers, type));
            assertEquals(Optional.empty(), signers.findSigner(signedNotice));
            assertEquals(getIds(signers, type).size() + 1, getIds(signersWithOption, type).size());
            assertEquals(Optional.of(DEV_SIGNER), signersWithOption.findSigner(signedNotice));
        }
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Signatures
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Test
    void findsWhichKeyOfTheTypeHasSigned() {
        for (NoticeContent content : CONTENTS) {
            ECKey key = signerKey(content.getType());
            ECKey otherKey = otherSignerKey(content.getType());

            assertEquals(Optional.of(toSigner(key)), SIGNERS.findSigner(signedNotice(content, 1, key)));
            assertEquals(Optional.of(toSigner(otherKey)), SIGNERS.findSigner(signedNotice(content, 1, otherKey)));
        }
    }

    @Test
    void aKeyCannotSignNoticesOfAnotherType() {
        for (NoticeContent content : CONTENTS) {
            for (NoticeType otherType : NoticeType.values()) {
                if (otherType != content.getType()) {
                    assertEquals(Optional.empty(), SIGNERS.findSigner(signedNotice(content, 1, signerKey(otherType))));
                }
            }
        }
    }

    @Test
    void refusesWhatTheKeysDidNotSign() {
        SignedNotice signedNotice = signedNotice(TRADE_NOTICE, 1);
        byte[] noticeBytes = signedNotice.getNoticeBytes();
        byte[] signature = signedNotice.getSignature();

        assertEquals(Optional.empty(), SIGNERS.findSigner(signedNotice(TRADE_NOTICE, 1, new ECKey())));
        assertEquals(Optional.empty(), SIGNERS.findSigner(new SignedNotice(
                signedNotice(TRADE_NOTICE, 2).getNoticeBytes(), signature)));
        for (int length : List.of(0, 1, signature.length - 1, signature.length + 1)) {
            assertEquals(Optional.empty(), SIGNERS.findSigner(new SignedNotice(noticeBytes,
                    Arrays.copyOf(signature, length))));
        }
    }

    // A signature which the same key made for another purpose does not count
    @Test
    void theSignatureCoversTheDomain() {
        byte[] noticeBytes = signedNotice(TRADE_NOTICE, 1).getNoticeBytes();
        ECKey key = signerKey(NoticeType.TRADE);
        String withoutDomain = LowRSigningKey.from(key).signMessage(Hex.encode(Hash.getSha256Hash(noticeBytes)));

        assertEquals(Optional.empty(), SIGNERS.findSigner(new SignedNotice(noticeBytes, Base64.decode(withoutDomain))));
        assertEquals(Optional.of(toSigner(key)), SIGNERS.findSigner(signBytes(noticeBytes, key)));
    }

    @Test
    void signsOnlyWithAReadableKey() {
        assertThrows(IllegalArgumentException.class, () -> NoticeSigners.sign(notice(TRADE_NOTICE, 1), "not a key"));
        assertThrows(IllegalArgumentException.class, () -> NoticeSigners.sign(notice(TRADE_NOTICE, 1), ""));
    }

    // The signatures are from GnuPG 2.4.7 with a key created only for them:
    // printf '%s' 'bisq-notice-v1:...' | gpg --armor --detach-sign --local-user <fingerprint>!
    // The other one is the same without the domain, over the notice.
    @Test
    void aPgpKeySignsTheTextOfTheNotice() {
        NoticeSigner pgpKey = new NoticeSigner.PgpKey(new PgpPublicKey(readString("signer.asc")
                .getBytes(StandardCharsets.UTF_8), "D4463D5BEC46494831A7F4608C3ACB52C74C1E7B"));
        NoticeSigners signers = new NoticeSigners(Map.of(NoticeType.SOFTWARE,
                List.of(toSigner(signerKey(NoticeType.SOFTWARE)), pgpKey)));
        Notice notice = new Notice("BTC_MAINNET", 1, new SoftwareNotice("99.0.0", "", true, false, true, false));
        Notice otherNotice = new Notice("BTC_MAINNET", 2, notice.getContent());
        String signature = readString("software-notice-signature.asc");

        assertEquals("bisq-notice-v1:2bcb7db4defb100ecaf9de447041c565fd04c598d7841e462597d85181050358",
                NoticeSigners.getTextToSign(notice));
        assertEquals("D4463D5BEC46494831A7F4608C3ACB52C74C1E7B", pgpKey.getId());
        assertEquals(Optional.of(pgpKey), signers.findSigner(NoticeSigners.withPgpSignature(notice, signature)));
        assertEquals(Optional.empty(), signers.findSigner(NoticeSigners.withPgpSignature(otherNotice, signature)));
        assertEquals(Optional.empty(), signers.findSigner(NoticeSigners.withPgpSignature(notice,
                readString("signature-without-domain.asc"))));
        assertEquals(Optional.empty(), SIGNERS.findSigner(NoticeSigners.withPgpSignature(notice, signature)));
    }

    private static List<String> getIds(NoticeSigners signers, NoticeType type) {
        return signers.getSigners(type).stream().map(NoticeSigner::getId).toList();
    }

    private static String readString(String file) {
        try (InputStream inputStream = NoticeSignersTest.class.getResourceAsStream("/notices/" + file)) {
            return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
