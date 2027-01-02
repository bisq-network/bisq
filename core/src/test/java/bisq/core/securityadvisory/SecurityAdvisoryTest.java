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

import bisq.core.filter.PaymentAccountFilter;
import bisq.core.filter.PaymentAccountFilterMatcher;
import bisq.core.payment.PaymentAccount;
import bisq.core.payment.PaymentAccountFactory;
import bisq.core.payment.payload.PaymentMethod;

import java.lang.reflect.Method;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.NODE_SECURITY_ADVISORY;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.SIGNERS;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.SOFTWARE_SECURITY_ADVISORY;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.TRADE_SECURITY_ADVISORY;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.UNKNOWN_FIELD;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.accountFilter;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.securityAdvisory;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.signBytes;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.signedSecurityAdvisory;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.signerKey;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SecurityAdvisoryTest {
    @Test
    void readsWhatItWrites() throws Exception {
        for (SecurityAdvisoryContent content : List.of(SOFTWARE_SECURITY_ADVISORY, TRADE_SECURITY_ADVISORY, NODE_SECURITY_ADVISORY)) {
            SignedSecurityAdvisory signedSecurityAdvisory = signedSecurityAdvisory(content, 1);

            assertEquals(securityAdvisory(content, 1), signedSecurityAdvisory.getSecurityAdvisory());
            assertEquals(content.getType(), signedSecurityAdvisory.getSecurityAdvisory().getType());
        }
    }

    // A type which a later version adds is a field which schema version 1 lacks
    @Test
    void aSecurityAdvisoryOfAnUnknownTypeCannotBeRead() {
        byte[] securityAdvisoryBytes = protobuf.SecurityAdvisory.newBuilder()
                .setSchemaVersion(1)
                .setNetwork("BTC_MAINNET")
                .setDate(1)
                .setUnknownFields(UNKNOWN_FIELD)
                .build()
                .toByteArray();

        SignedSecurityAdvisory signedSecurityAdvisory = signBytes(securityAdvisoryBytes, signerKey(SecurityAdvisoryType.TRADE));

        assertThrows(IllegalArgumentException.class, signedSecurityAdvisory::getSecurityAdvisory);
        assertEquals(Optional.empty(), SIGNERS.findSigner(signedSecurityAdvisory));
    }

    @Test
    void aSoftwareSecurityAdvisoryNamesVersionsAsMajorMinorPatch() {
        assertTrue(software("1.10.14", "").isValid());
        assertTrue(software("", "1.10.14").isValid());
        assertTrue(software("", "").isValid());
        for (String version : List.of("1.10", "v1.10.14", "1.10.14 ", "1.10.14.1", "1.1000.1", "1.a.1")) {
            assertFalse(software(version, "").isValid(), version);
            assertFalse(software("", version).isValid(), version);
        }
    }

    @Test
    void aTradeSecurityAdvisoryNamesTradersByAddressAndAccountsByHash() {
        assertTrue(TRADE_SECURITY_ADVISORY.isValid());
        assertTrue(new TradeSecurityAdvisory(List.of("trader.onion:1", "trader.onion:65535"), List.of()).isValid());
        for (String trader : List.of("Trader.onion:9999", "trader.onion", "trader.onion:0", "trader.onion:65536",
                "trader.onion:99999", "trader.onion:123456",
                " trader.onion:9999", "trader.onion:9999,other.onion:9999", "")) {
            assertFalse(new TradeSecurityAdvisory(List.of(trader), List.of()).isValid(), trader);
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
            assertFalse(new TradeSecurityAdvisory(List.of(), List.of(account)).isValid(), account.toString());
        }
        assertTrue(new TradeSecurityAdvisory(List.of(), List.of(new PaymentAccountFilter("A".repeat(100), "getIban", hash)))
                .isValid());
    }

    // A security advisory with one payment method ID in another form is refused as a whole, also by the earlier versions which
    // lack the payment method. So the ID of a new payment method must have the form of the existing ones.
    @Test
    void aTradeSecurityAdvisoryCanNameAnAccountOfEveryPaymentMethod() {
        String hash = accountFilter("DE123").getValue();
        for (PaymentMethod paymentMethod : PaymentMethod.getPaymentMethods()) {
            PaymentAccountFilter account = new PaymentAccountFilter(paymentMethod.getId(), "getAccountNr", hash);
            assertTrue(TradeSecurityAdvisory.isValidPaymentAccount(account), paymentMethod.getId());
        }
    }

    // Nodes still accept the security advisory, as a later version can know more fields which identify an account
    @Test
    void anAccountWhichItsFieldDoesNotIdentifyIsNoEntry() {
        PaymentAccountFilter bank = new PaymentAccountFilter("SEPA", "getBic",
                PaymentAccountFilterMatcher.hashValue("SEPA", "getBic", "COBADEFFXXX"));
        TradeSecurityAdvisory securityAdvisory = new TradeSecurityAdvisory(List.of(), List.of(bank, accountFilter("DE123")));

        assertTrue(securityAdvisory.isValid());
        assertEquals(List.of(SecurityAdvisoryEntry.of(accountFilter("DE123"))), securityAdvisory.getEntries());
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
                .filter(name -> !TradeSecurityAdvisory.identifiesAccount(new PaymentAccountFilter("SEPA", name, "")))
                .collect(Collectors.toSet());

        assertEquals(knownOtherFields, otherFields);
    }

    @Test
    void aNodeSecurityAdvisoryNamesNodesInTheFormInWhichTheyAreCompared() {
        assertTrue(NODE_SECURITY_ADVISORY.isValid());
        assertTrue(nodes(List.of("seed.onion:1", "seed.onion:65535"), List.of("172.86.75.7:8080", "pricenode:80"))
                .isValid());
        assertFalse(nodes(List.of("seed.onion"), List.of()).isValid());
        assertFalse(nodes(List.of("Seed.onion:8000"), List.of()).isValid());
        assertFalse(nodes(List.of("seed.onion:65536"), List.of()).isValid());
        assertFalse(nodes(List.of("seed.onion:99999"), List.of()).isValid());
        for (String priceRelayNode : List.of("http://pricenode.onion/", "pricenode.onion", "pricenode.onion:80",
                "pricenode/", "")) {
            assertFalse(nodes(List.of(), List.of(priceRelayNode)).isValid(), priceRelayNode);
        }
        for (int list = 0; list < 4; list++) {
            List<List<String>> lists = new ArrayList<>(Collections.nCopies(4, List.<String>of()));
            lists.set(list, List.of("node"));
            assertFalse(new NodeSecurityAdvisory(lists.get(0), lists.get(1), lists.get(2), lists.get(3), List.of()).isValid());
        }
    }

    @Test
    void aListHasAtMostMaxEntries() {
        List<String> maxTraders = Collections.nCopies(SecurityAdvisoryContent.MAX_ENTRIES, "trader.onion:9999");
        assertTrue(new TradeSecurityAdvisory(maxTraders, List.of()).isValid());
        assertFalse(new TradeSecurityAdvisory(Collections.nCopies(SecurityAdvisoryContent.MAX_ENTRIES + 1, "trader.onion:9999"),
                List.of()).isValid());
        assertTrue(new TradeSecurityAdvisory(List.of(),
                Collections.nCopies(SecurityAdvisoryContent.MAX_ENTRIES, accountFilter("DE123"))).isValid());
        assertFalse(new TradeSecurityAdvisory(List.of(),
                Collections.nCopies(SecurityAdvisoryContent.MAX_ENTRIES + 1, accountFilter("DE123"))).isValid());

        List<String> maxNodes = Collections.nCopies(SecurityAdvisoryContent.MAX_ENTRIES, "node.onion:9999");
        List<String> maxPriceRelayNodes = Collections.nCopies(SecurityAdvisoryContent.MAX_ENTRIES, "pricenode");
        assertTrue(new NodeSecurityAdvisory(maxNodes, maxNodes, maxNodes, maxNodes, maxPriceRelayNodes).isValid());
        for (int list = 0; list < 5; list++) {
            List<List<String>> lists = new ArrayList<>(Collections.nCopies(5, List.<String>of()));
            lists.set(list, Collections.nCopies(SecurityAdvisoryContent.MAX_ENTRIES + 1,
                    list < 4 ? "node.onion:9999" : "pricenode"));
            assertFalse(new NodeSecurityAdvisory(lists.get(0), lists.get(1), lists.get(2), lists.get(3), lists.get(4))
                    .isValid(), "list " + list);
        }
    }

    // Nodes refuse a larger security advisory, so its signer has to know before signing it
    @Test
    void aSecurityAdvisoryWhichIsTooLargeToBeSignedIsNotValid() {
        int count = 1200;
        while (securityAdvisory(accounts(count + 1), 1).isValid()) {
            count++;
        }

        assertTrue(count < SecurityAdvisoryContent.MAX_ENTRIES);
        assertTrue(accounts(count + 1).isValid());
        signedSecurityAdvisory(accounts(count), 1);
        assertThrows(IllegalArgumentException.class, () -> signedSecurityAdvisory(accounts(SecurityAdvisoryContent.MAX_ENTRIES), 1));
    }

    private static TradeSecurityAdvisory accounts(int count) {
        return new TradeSecurityAdvisory(List.of(), Collections.nCopies(count, accountFilter("DE1")));
    }

    // The problem can concern every version which there is, so the version of the node does not matter
    @Test
    void aStopOfTradingWithoutAVersionConcernsEveryNode() {
        SecurityAdvisoryEntry trading = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADING, "");

        assertEquals(List.of(trading), new SoftwareSecurityAdvisory("", "", false, false, false, false, true).getEntries());
        // The signers can require the version which solves it at the same time
        assertEquals(List.of(trading, new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, "99.0.0")),
                new SoftwareSecurityAdvisory("99.0.0", "", false, false, false, false, true).getEntries());
        assertEquals(List.of(trading), new SoftwareSecurityAdvisory("0.0.1", "", false, false, false, false, true).getEntries());
    }

    private static SoftwareSecurityAdvisory software(String disableTradeBelowVersion, String disableDaoBelowVersion) {
        return new SoftwareSecurityAdvisory(disableTradeBelowVersion, disableDaoBelowVersion, false, false, false, false, false);
    }

    private static NodeSecurityAdvisory nodes(List<String> seedNodes, List<String> priceRelayNodes) {
        return new NodeSecurityAdvisory(List.of(), List.of(), seedNodes, List.of(), priceRelayNodes);
    }
}
