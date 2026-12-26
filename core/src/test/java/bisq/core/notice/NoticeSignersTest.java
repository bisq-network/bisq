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
import bisq.common.util.Hex;

import org.bitcoinj.core.NetworkParameters;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import java.util.Arrays;
import java.util.List;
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
import static bisq.core.notice.NoticeFixtures.withOtherSignatureEncoding;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class NoticeSignersTest {
    // Its secret key is in the source code, so that developers can sign on the networks without real bitcoin
    private static final PgpTestKey DEVELOPER_KEY = PgpTestKey.read("/notices/developer-secret-key.asc");
    private static final String DEVELOPER_KEY_ID = "5559F1C2EB08B1B9F22CF7A4B682233DAB2E96D7";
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
            assertEquals(Optional.empty(), signers.findSigner(signedNotice(content, 1, DEVELOPER_KEY)));
        }
    }

    // Every network with the parameters of mainnet uses real bitcoin, also the DAO beta network
    @ParameterizedTest
    @EnumSource(BaseCurrencyNetwork.class)
    void onlyNetworksWithoutRealBitcoinAcceptTheDeveloperKey(BaseCurrencyNetwork network) {
        NoticeSigners signers = new NoticeSigners(NoticeSigners.getSignersByType(network, true));
        boolean realBitcoin = NetworkParameters.ID_MAINNET.equals(network.getParameters().getId());

        for (NoticeContent content : CONTENTS) {
            SignedNotice signedNotice = signedNotice(content, 1, DEVELOPER_KEY);
            assertEquals(!realBitcoin, signers.findSigner(signedNotice).isPresent());
            assertEquals(!realBitcoin, getIds(signers, content.getType()).contains(DEVELOPER_KEY_ID));
        }
    }

    // The signers can practise on these networks, as a notice names its network
    @ParameterizedTest
    @EnumSource(value = BaseCurrencyNetwork.class, names = {"BTC_REGTEST", "BTC_TESTNET", "BTC_DAO_REGTEST",
            "BTC_DAO_TESTNET"})
    void otherNetworksAcceptTheDeveloperKeyForEachTypeOnlyWithTheOption(BaseCurrencyNetwork network) {
        NoticeSigners mainnetSigners = new NoticeSigners(new Config());
        NoticeSigners signers = new NoticeSigners(NoticeSigners.getSignersByType(network, false));
        NoticeSigners signersWithOption = new NoticeSigners(NoticeSigners.getSignersByType(network, true));

        for (NoticeContent content : CONTENTS) {
            NoticeType type = content.getType();
            SignedNotice signedNotice = signedNotice(content, 1, DEVELOPER_KEY);
            List<String> idsWithOption = getIds(signersWithOption, type);
            assertEquals(getIds(mainnetSigners, type), getIds(signers, type));
            assertEquals(Optional.empty(), signers.findSigner(signedNotice));
            // The signer window preselects the last key with the option
            assertEquals(getIds(signers, type), idsWithOption.subList(0, idsWithOption.size() - 1));
            assertEquals(DEVELOPER_KEY_ID, idsWithOption.get(idsWithOption.size() - 1));
            assertEquals(Optional.of(DEVELOPER_KEY_ID), signersWithOption.findSigner(signedNotice)
                    .map(NoticeSigner::getId));
        }
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Signatures
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Test
    void findsWhichKeyOfTheTypeHasSigned() {
        for (NoticeContent content : CONTENTS) {
            PgpTestKey key = signerKey(content.getType());
            PgpTestKey otherKey = otherSignerKey(content.getType());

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

        assertEquals(Optional.empty(), SIGNERS.findSigner(signedNotice(TRADE_NOTICE, 1, PgpTestKey.generate())));
        assertEquals(Optional.empty(), SIGNERS.findSigner(new SignedNotice(
                signedNotice(TRADE_NOTICE, 2).getNoticeBytes(), signature)));
        for (int length : List.of(0, 1, signature.length - 1, signature.length + 1)) {
            assertEquals(Optional.empty(), SIGNERS.findSigner(new SignedNotice(noticeBytes,
                    Arrays.copyOf(signature, length))));
        }
    }

    // Anyone could make such a copy of a notice
    @Test
    void refusesTheSignatureInAnotherEncoding() {
        SignedNotice signedNotice = signedNotice(TRADE_NOTICE, 1);

        assertEquals(Optional.of(toSigner(signerKey(NoticeType.TRADE))), SIGNERS.findSigner(signedNotice));
        assertEquals(Optional.empty(), SIGNERS.findSigner(withOtherSignatureEncoding(signedNotice)));
    }

    // A signature which the same key made for another purpose does not count
    @Test
    void theSignatureCoversTheDomain() {
        byte[] noticeBytes = signedNotice(TRADE_NOTICE, 1).getNoticeBytes();
        PgpTestKey key = signerKey(NoticeType.TRADE);
        byte[] withoutDomain = key.sign(Hex.encode(Hash.getSha256Hash(noticeBytes)));

        assertEquals(Optional.empty(), SIGNERS.findSigner(new SignedNotice(noticeBytes, withoutDomain)));
        assertEquals(Optional.of(toSigner(key)), SIGNERS.findSigner(signBytes(noticeBytes, key)));
    }

    // The signatures are from GnuPG 2.4.7 with the developer key, in a setup without options of its own:
    // gpg --import developer-secret-key.asc
    // printf '%s' 'bisq-notice-v1:...' | gpg --digest-algo SHA256 --armor --detach-sign --local-user '<fingerprint>!'
    // The signer window adds --no-textmode to this command, which makes the same kind of signature in such a setup.
    // The other one is the same without the domain, over the hash.
    @Test
    void aPgpKeySignsTheTextOfTheNotice() {
        NoticeSigners signers = new NoticeSigners(NoticeSigners.getSignersByType(BaseCurrencyNetwork.BTC_REGTEST,
                true));
        Notice notice = new Notice("BTC_REGTEST", 1, new SoftwareNotice("99.0.0", "", true, false, true, false));
        Notice otherNotice = new Notice("BTC_REGTEST", 2, notice.getContent());
        String signature = readString("software-notice-signature.asc");

        assertEquals("bisq-notice-v1:d8dc80bd604e7ff89e93191b22a8771f6cd1d699be919a5da1c9202d9e90d48d",
                NoticeSigners.getTextToSign(notice));
        assertEquals(Optional.of(DEVELOPER_KEY_ID), signers.findSigner(NoticeSigners.withPgpSignature(notice,
                signature)).map(NoticeSigner::getId));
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
