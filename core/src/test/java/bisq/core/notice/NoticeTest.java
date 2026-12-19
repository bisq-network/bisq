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

import bisq.core.filter.PaymentAccountFilter;
import bisq.core.filter.PaymentAccountFilterMatcher;
import bisq.core.payment.PaymentAccount;
import bisq.core.payment.PaymentAccountFactory;
import bisq.core.payment.payload.PaymentMethod;

import bisq.common.crypto.Sig;

import java.lang.reflect.Method;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static bisq.core.notice.NoticeFixtures.NODE_NOTICE;
import static bisq.core.notice.NoticeFixtures.SIGNERS;
import static bisq.core.notice.NoticeFixtures.SOFTWARE_NOTICE;
import static bisq.core.notice.NoticeFixtures.TRADE_NOTICE;
import static bisq.core.notice.NoticeFixtures.UNKNOWN_FIELD;
import static bisq.core.notice.NoticeFixtures.accountFilter;
import static bisq.core.notice.NoticeFixtures.notice;
import static bisq.core.notice.NoticeFixtures.signBytes;
import static bisq.core.notice.NoticeFixtures.signedNotice;
import static bisq.core.notice.NoticeFixtures.signerKey;
import static bisq.core.notice.NoticeFixtures.toSigner;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class NoticeTest {
    @Test
    void readsWhatItWrites() throws Exception {
        for (NoticeContent content : List.of(SOFTWARE_NOTICE, TRADE_NOTICE, NODE_NOTICE)) {
            SignedNotice signedNotice = signedNotice(content, 1);

            assertEquals(notice(content, 1), signedNotice.getNotice());
            assertEquals(content.getType(), signedNotice.getNotice().getType());
        }
    }

    // A later version adds fields to the notice. This version verifies the notice, uses the fields which it knows
    // and relays the unchanged bytes.
    @Test
    void verifiesAndRelaysANoticeWithFieldsOfALaterVersion() throws Exception {
        protobuf.Notice proto = notice(TRADE_NOTICE, 1).toProtoMessage();
        byte[] noticeBytes = proto.toBuilder()
                .setUnknownFields(UNKNOWN_FIELD)
                .setTradeNotice(proto.getTradeNotice().toBuilder().setUnknownFields(UNKNOWN_FIELD))
                .build()
                .toByteArray();
        SignedNotice signedNotice = signBytes(noticeBytes, signerKey(NoticeType.TRADE));
        Optional<NoticeSigner> signer = Optional.of(toSigner(signerKey(NoticeType.TRADE)));

        assertEquals(signer, SIGNERS.findSigner(signedNotice));
        assertEquals(notice(TRADE_NOTICE, 1), signedNotice.getNotice());

        NoticePayload payload = new NoticePayload(signedNotice, Sig.generateKeyPair().getPublic());
        byte[] payloadBytes = payload.toProtoMessage().toByteArray();
        NoticePayload relayed = NoticePayload.fromProto(protobuf.StoragePayload.parseFrom(payloadBytes).getNoticePayload());
        assertArrayEquals(payloadBytes, relayed.toProtoMessage().toByteArray());
        assertArrayEquals(payloadBytes, relayed.encodeCanonical());
        assertEquals(signer, SIGNERS.findSigner(relayed.getSignedNotice()));
    }

    @Test
    void aNoticeOfAnUnknownTypeCannotBeRead() {
        byte[] noticeBytes = protobuf.Notice.newBuilder()
                .setNetwork("BTC_MAINNET")
                .setDate(1)
                .setUnknownFields(UNKNOWN_FIELD)
                .build()
                .toByteArray();

        SignedNotice signedNotice = signBytes(noticeBytes, signerKey(NoticeType.TRADE));

        assertThrows(IllegalArgumentException.class, signedNotice::getNotice);
        assertEquals(Optional.empty(), SIGNERS.findSigner(signedNotice));
    }

    @Test
    void aSoftwareNoticeNamesVersionsAsMajorMinorPatch() {
        assertTrue(software("1.10.14", "").isValid());
        assertTrue(software("", "1.10.14").isValid());
        assertTrue(software("", "").isValid());
        for (String version : List.of("1.10", "v1.10.14", "1.10.14 ", "1.10.14.1", "1.1000.1", "1.a.1")) {
            assertFalse(software(version, "").isValid(), version);
            assertFalse(software("", version).isValid(), version);
        }
    }

    @Test
    void aTradeNoticeNamesTradersByAddressAndAccountsByHash() {
        assertTrue(TRADE_NOTICE.isValid());
        for (String trader : List.of("Trader.onion:9999", "trader.onion", "trader.onion:0", "trader.onion:123456",
                " trader.onion:9999", "trader.onion:9999,other.onion:9999", "")) {
            assertFalse(new TradeNotice(List.of(trader), List.of()).isValid(), trader);
        }

        String hash = accountFilter("DE123").getValue();
        List<PaymentAccountFilter> invalidAccounts = List.of(new PaymentAccountFilter("SEPA", "getIban", "DE123"),
                new PaymentAccountFilter("SEPA", "toString", hash),
                new PaymentAccountFilter("SEPA", "getIban()", hash),
                new PaymentAccountFilter("SEPA", "getIban", "sha256-v1:" + "A".repeat(64)),
                new PaymentAccountFilter(" ", "getIban", hash),
                new PaymentAccountFilter("", "getIban", hash),
                new PaymentAccountFilter("sepa", "getIban", hash),
                new PaymentAccountFilter("SEPA ", "getIban", hash),
                new PaymentAccountFilter("SEPA|F2F", "getIban", hash),
                new PaymentAccountFilter("SEPA\nF2F", "getIban", hash),
                new PaymentAccountFilter("SEPA,F2F", "getIban", hash),
                // An uppercase letter and a digit outside of ASCII
                new PaymentAccountFilter("SEP\u00C4", "getIban", hash),
                new PaymentAccountFilter("SEPA\u0661", "getIban", hash),
                new PaymentAccountFilter("A".repeat(101), "getIban", hash));
        for (PaymentAccountFilter account : invalidAccounts) {
            assertFalse(new TradeNotice(List.of(), List.of(account)).isValid(), account.toString());
        }
        assertTrue(new TradeNotice(List.of(), List.of(new PaymentAccountFilter("A".repeat(100), "getIban", hash)))
                .isValid());
    }

    // A notice with one payment method ID in another form is refused as a whole, also by the earlier versions which
    // lack the payment method. So the ID of a new payment method must have the form of the existing ones.
    @Test
    void aTradeNoticeCanNameAnAccountOfEveryPaymentMethod() {
        String hash = accountFilter("DE123").getValue();
        for (PaymentMethod paymentMethod : PaymentMethod.getPaymentMethods()) {
            PaymentAccountFilter account = new PaymentAccountFilter(paymentMethod.getId(), "getAccountNr", hash);
            assertTrue(TradeNotice.isValidPaymentAccount(account), paymentMethod.getId());
        }
    }

    // Nodes still accept the notice, as a later version can know more fields which identify an account
    @Test
    void anAccountWhichItsFieldDoesNotIdentifyIsNoEntry() {
        PaymentAccountFilter bank = new PaymentAccountFilter("SEPA", "getBic",
                PaymentAccountFilterMatcher.hashValue("SEPA", "getBic", "COBADEFFXXX"));
        TradeNotice notice = new TradeNotice(List.of(), List.of(bank, accountFilter("DE123")));

        assertTrue(notice.isValid());
        assertEquals(List.of(NoticeEntry.of(accountFilter("DE123"))), notice.getEntries());
    }

    // A new field of a payment account needs a decision: either it identifies the account or its holder, or it
    // belongs here
    @Test
    void eachTextFieldOfThePaymentAccountsIsKnownAsIdentifyingOrNot() {
        Set<String> knownOtherFields = Set.of("getAccountType", "getAnswer", "getBankAccountType", "getBankAddress",
                "getBankBranch", "getBankBranchCode", "getBankBranchName", "getBankCode", "getBankCountryCode",
                "getBankId", "getBankName", "getBankSwiftCode", "getBeneficiaryCity", "getBic", "getBranchId",
                "getCity", "getCountryCode", "getExtraInfo", "getHolderNameOrPromptIfEmpty", "getIfsc",
                "getIntermediaryAddress", "getIntermediaryBranch", "getIntermediaryCountryCode",
                "getIntermediaryName", "getIntermediarySwiftCode", "getPaymentDetails",
                "getPaymentDetailsForTradePopup", "getPaymentMethodId", "getPaymentMethodName", "getQuestion",
                "getRequirements", "getSortCode", "getSpecialInstructions", "getState");
        Set<String> otherFields = PaymentMethod.getPaymentMethods().stream()
                .map(PaymentAccountFactory::getPaymentAccount)
                .peek(PaymentAccount::init)
                .flatMap(account -> Stream.of(account.getPaymentAccountPayload().getClass().getMethods()))
                .filter(method -> method.getName().startsWith("get") &&
                        method.getParameterCount() == 0 &&
                        method.getReturnType() == String.class)
                .map(Method::getName)
                .filter(name -> !TradeNotice.identifiesAccount(new PaymentAccountFilter("SEPA", name, "")))
                .collect(Collectors.toSet());

        assertEquals(knownOtherFields, otherFields);
    }

    @Test
    void aNodeNoticeNamesNodesInTheFormInWhichTheyAreCompared() {
        assertTrue(NODE_NOTICE.isValid());
        assertTrue(nodes(List.of(), List.of("172.86.75.7:8080", "pricenode:80")).isValid());
        assertFalse(nodes(List.of("seed.onion"), List.of()).isValid());
        assertFalse(nodes(List.of("Seed.onion:8000"), List.of()).isValid());
        for (String priceRelayNode : List.of("http://pricenode.onion/", "pricenode.onion", "pricenode.onion:80",
                "pricenode/", "")) {
            assertFalse(nodes(List.of(), List.of(priceRelayNode)).isValid(), priceRelayNode);
        }
        for (int list = 0; list < 4; list++) {
            List<List<String>> lists = new ArrayList<>(Collections.nCopies(4, List.<String>of()));
            lists.set(list, List.of("node"));
            assertFalse(new NodeNotice(lists.get(0), lists.get(1), lists.get(2), lists.get(3), List.of()).isValid());
        }
    }

    @Test
    void aListHasAtMostMaxEntries() {
        List<String> maxTraders = Collections.nCopies(NoticeContent.MAX_ENTRIES, "trader.onion:9999");
        assertTrue(new TradeNotice(maxTraders, List.of()).isValid());
        assertFalse(new TradeNotice(Collections.nCopies(NoticeContent.MAX_ENTRIES + 1, "trader.onion:9999"),
                List.of()).isValid());
        assertTrue(new TradeNotice(List.of(),
                Collections.nCopies(NoticeContent.MAX_ENTRIES, accountFilter("DE123"))).isValid());
        assertFalse(new TradeNotice(List.of(),
                Collections.nCopies(NoticeContent.MAX_ENTRIES + 1, accountFilter("DE123"))).isValid());

        List<String> maxNodes = Collections.nCopies(NoticeContent.MAX_ENTRIES, "node.onion:9999");
        List<String> maxPriceRelayNodes = Collections.nCopies(NoticeContent.MAX_ENTRIES, "pricenode");
        assertTrue(new NodeNotice(maxNodes, maxNodes, maxNodes, maxNodes, maxPriceRelayNodes).isValid());
        for (int list = 0; list < 5; list++) {
            List<List<String>> lists = new ArrayList<>(Collections.nCopies(5, List.<String>of()));
            lists.set(list, Collections.nCopies(NoticeContent.MAX_ENTRIES + 1,
                    list < 4 ? "node.onion:9999" : "pricenode"));
            assertFalse(new NodeNotice(lists.get(0), lists.get(1), lists.get(2), lists.get(3), lists.get(4))
                    .isValid(), "list " + list);
        }
    }

    // Nodes refuse a larger notice, so its signer has to know before signing it
    @Test
    void aNoticeWhichIsTooLargeToBeSignedIsNotValid() {
        int count = 1200;
        while (notice(accounts(count + 1), 1).isValid()) {
            count++;
        }

        assertTrue(count < NoticeContent.MAX_ENTRIES);
        assertTrue(accounts(count + 1).isValid());
        signedNotice(accounts(count), 1);
        assertThrows(IllegalArgumentException.class, () -> signedNotice(accounts(NoticeContent.MAX_ENTRIES), 1));
    }

    private static TradeNotice accounts(int count) {
        return new TradeNotice(List.of(), Collections.nCopies(count, accountFilter("DE1")));
    }

    private static SoftwareNotice software(String disableTradeBelowVersion, String disableDaoBelowVersion) {
        return new SoftwareNotice(disableTradeBelowVersion, disableDaoBelowVersion, false, false, false, false);
    }

    private static NodeNotice nodes(List<String> seedNodes, List<String> priceRelayNodes) {
        return new NodeNotice(List.of(), List.of(), seedNodes, List.of(), priceRelayNodes);
    }
}
