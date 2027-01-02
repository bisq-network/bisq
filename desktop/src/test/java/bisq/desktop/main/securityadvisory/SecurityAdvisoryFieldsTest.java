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


package bisq.desktop.main.securityadvisory;

import bisq.core.filter.PaymentAccountFilter;
import bisq.core.filter.PaymentAccountFilterMatcher;
import bisq.core.locale.Res;
import bisq.core.securityadvisory.NodeSecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryContent;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.SoftwareSecurityAdvisory;
import bisq.core.securityadvisory.TradeSecurityAdvisory;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityAdvisoryFieldsTest {
    private static final String IBAN = "DE89370400440532013000";
    private static final String IBAN_HASH = PaymentAccountFilterMatcher.hashValue("SEPA", "getIban", IBAN);
    private static final TradeSecurityAdvisory EMPTY_TRADE_SECURITY_ADVISORY = new TradeSecurityAdvisory(List.of(), List.of());

    @BeforeAll
    static void setUp() {
        Res.setup();
    }

    @Test
    void theFieldsGiveBackTheContentOfEachType() {
        List<SecurityAdvisoryContent> contents = List.of(
                new SoftwareSecurityAdvisory("1.10.13", "1.10.12", true, false, true, false, false),
                new SoftwareSecurityAdvisory("", "", false, false, false, false, true),
                new TradeSecurityAdvisory(List.of("trader.onion:9999"),
                        List.of(new PaymentAccountFilter("SEPA", "getIban", IBAN_HASH))),
                new NodeSecurityAdvisory(List.of("mediator.onion:9999"),
                        List.of("refundagent.onion:9999"),
                        List.of("seed.onion:8000"),
                        List.of("btcnode.onion:8333"),
                        List.of("price.example.com")));

        contents.forEach(content ->
                assertEquals(content, SecurityAdvisoryFields.toContent(content.getType(), SecurityAdvisoryFields.toFields(content))));
    }

    @Test
    void aSecurityAdvisoryWithoutFieldsHasNoEntries() {
        Arrays.stream(SecurityAdvisoryType.values()).forEach(type -> {
            SecurityAdvisoryContent content = SecurityAdvisoryFields.toContent(type, Map.of());
            assertEquals(type, content.getType());
            assertTrue(content.getEntries().isEmpty(), type.name());
            assertTrue(SecurityAdvisoryFields.toFields(content).values().stream().allMatch(List::isEmpty), type.name());
        });
    }

    @Test
    void onlyTheHashOfTheAccountDataIsPublished() {
        TradeSecurityAdvisory securityAdvisory = (TradeSecurityAdvisory) SecurityAdvisoryFields.toContent(SecurityAdvisoryType.TRADE, Map.of(
                SecurityAdvisoryEntry.Kind.PAYMENT_ACCOUNT, List.of("SEPA|getIban|" + IBAN, " SEPA | getIban | " + IBAN_HASH)));

        assertEquals(List.of(new PaymentAccountFilter("SEPA", "getIban", IBAN_HASH),
                        new PaymentAccountFilter("SEPA", "getIban", IBAN_HASH)),
                securityAdvisory.bannedPaymentAccounts());
    }

    // It would otherwise be hashed again and match no account
    @Test
    void aHashInUpperCaseIsRefused() {
        assertFalse(SecurityAdvisoryFields.toContent(SecurityAdvisoryType.TRADE, Map.of(SecurityAdvisoryEntry.Kind.PAYMENT_ACCOUNT,
                List.of("SEPA|getIban|" + IBAN_HASH.toUpperCase(Locale.ROOT)))).isValid());
    }

    @Test
    void aSecondVersionInAFieldMakesTheSecurityAdvisoryInvalid() {
        assertFalse(SecurityAdvisoryFields.toContent(SecurityAdvisoryType.SOFTWARE,
                Map.of(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, List.of("1.10.13", "1.10.14"))).isValid());
    }

    @Test
    void aListTakesEntriesSeparatedByCommasOrLineBreaks() {
        assertEquals(List.of("a.onion:1", "b.onion:2", "c.onion:3"),
                SecurityAdvisoryFields.toValues(SecurityAdvisoryEntry.Kind.TRADER, " a.onion:1,b.onion:2\n\nc.onion:3, "));
        assertEquals(List.of("SEPA|getHolderName|Doe, John", "SEPA|getIban|DE1"),
                SecurityAdvisoryFields.toValues(SecurityAdvisoryEntry.Kind.PAYMENT_ACCOUNT,
                        "SEPA|getHolderName|Doe, John\n\n SEPA|getIban|DE1 "));
        assertEquals(List.of("1.10.13, 1.10.14"),
                SecurityAdvisoryFields.toValues(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, " 1.10.13, 1.10.14 "));
        assertEquals(List.of(), SecurityAdvisoryFields.toValues(SecurityAdvisoryEntry.Kind.DAO_BELOW_VERSION, "  "));
    }

    @Test
    void namesTheValuesWhichOtherNodesWouldRefuse() {
        assertEquals(List.of("1.10", "1.10.13, 1.10.14"), SecurityAdvisoryFields.getInvalidValues(SecurityAdvisoryType.SOFTWARE, Map.of(
                SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, List.of("1.10"),
                SecurityAdvisoryEntry.Kind.DAO_BELOW_VERSION, List.of("1.10.13, 1.10.14"),
                SecurityAdvisoryEntry.Kind.DAO, List.of(""))));
        assertEquals(List.of(), SecurityAdvisoryFields.getInvalidValues(SecurityAdvisoryType.SOFTWARE, Map.of(
                SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, List.of("1.10.13"),
                SecurityAdvisoryEntry.Kind.API, List.of(""))));

        assertEquals(List.of("Trader.onion:9999", "SEPA|getIban", "SEPA|getIban|", "SEPA|iban|" + IBAN,
                        "SEPA|getIban|DE1, SEPA|getIban|DE2"),
                SecurityAdvisoryFields.getInvalidValues(SecurityAdvisoryType.TRADE, Map.of(
                        SecurityAdvisoryEntry.Kind.TRADER, List.of("trader.onion:9999", "Trader.onion:9999"),
                        SecurityAdvisoryEntry.Kind.PAYMENT_ACCOUNT, List.of("SEPA|getIban|" + IBAN, "SEPA|getIban",
                                "SEPA|getIban|", "SEPA|iban|" + IBAN,
                                // Two accounts in one line
                                "SEPA|getIban|DE1, SEPA|getIban|DE2"))));

        assertEquals(List.of("seed.onion", "price.onion"), SecurityAdvisoryFields.getInvalidValues(SecurityAdvisoryType.NODE, Map.of(
                SecurityAdvisoryEntry.Kind.SEED_NODE, List.of("seed.onion:8000", "seed.onion"),
                SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE, List.of("price.onion", "price.example.com"))));
    }

    // Nodes accept it, as a later version can know the payment method, but it would match no account here
    @Test
    void namesAnAddedAccountOfAPaymentMethodWhichThisVersionDoesNotKnow() {
        Map<SecurityAdvisoryEntry.Kind, List<String>> fields = Map.of(SecurityAdvisoryEntry.Kind.PAYMENT_ACCOUNT,
                List.of("UNKNOWN_METHOD|getIban|" + IBAN));

        assertEquals(List.of(), SecurityAdvisoryFields.getInvalidValues(SecurityAdvisoryType.TRADE, fields));
        assertEquals(new SecurityAdvisoryFields.UnmatchedAccounts(List.of("UNKNOWN_METHOD|getIban|" + IBAN), List.of()),
                SecurityAdvisoryFields.getUnmatchedAccounts(EMPTY_TRADE_SECURITY_ADVISORY, fields));
        assertTrue(new TradeSecurityAdvisory(List.of(),
                List.of(new PaymentAccountFilter("UNKNOWN_METHOD", "getIban", IBAN_HASH))).isValid());
    }

    // The node compares the text which the named method returns from the account data
    @Test
    void namesAnAddedAccountWhoseMethodNameDoesNotIdentifyIt() {
        Map<SecurityAdvisoryEntry.Kind, List<String>> fields = Map.of(SecurityAdvisoryEntry.Kind.PAYMENT_ACCOUNT, List.of(
                "SEPA|getAccountNr|" + IBAN,
                "SEPA|getMaxTradePeriod|" + IBAN,
                "SEPA|getHolderName|Someone",
                "SEPA|getBic|COBADEFFXXX"));

        assertEquals(List.of("SEPA|getAccountNr|" + IBAN, "SEPA|getMaxTradePeriod|" + IBAN, "SEPA|getBic|COBADEFFXXX"),
                SecurityAdvisoryFields.getUnmatchedAccounts(EMPTY_TRADE_SECURITY_ADVISORY, fields).added());
    }

    // A signer of an earlier version can renew a security advisory with an account of a payment method of a later version
    @Test
    void keepsAnAccountOfTheCurrentSecurityAdvisoryWhichThisVersionCannotMatch() {
        PaymentAccountFilter laterAccount = new PaymentAccountFilter("LATER_METHOD", "getIban", IBAN_HASH);
        TradeSecurityAdvisory current = new TradeSecurityAdvisory(List.of(), List.of(laterAccount,
                new PaymentAccountFilter("SEPA", "getIban", IBAN_HASH)));
        Map<SecurityAdvisoryEntry.Kind, List<String>> fields = new EnumMap<>(SecurityAdvisoryFields.toFields(current));

        assertEquals(new SecurityAdvisoryFields.UnmatchedAccounts(List.of(), List.of("LATER_METHOD|getIban|" + IBAN_HASH)),
                SecurityAdvisoryFields.getUnmatchedAccounts(current, fields));

        fields.put(SecurityAdvisoryEntry.Kind.PAYMENT_ACCOUNT, List.of("LATER_METHOD|getIban|" + IBAN_HASH,
                "OTHER_METHOD|getIban|" + IBAN));
        assertEquals(new SecurityAdvisoryFields.UnmatchedAccounts(List.of("OTHER_METHOD|getIban|" + IBAN),
                List.of("LATER_METHOD|getIban|" + IBAN_HASH)), SecurityAdvisoryFields.getUnmatchedAccounts(current, fields));
    }

    @Test
    void namesTheAddedAndTheRemovedEntries() {
        SecurityAdvisoryContent current = new SoftwareSecurityAdvisory("1.10.12", "", true, true, false, false, false);
        SecurityAdvisoryContent next = new SoftwareSecurityAdvisory("1.10.13", "", true, false, false, true, false);

        SecurityAdvisoryFields.Changes changes = SecurityAdvisoryFields.getChanges(current, next);

        assertEquals(List.of(new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, "1.10.13"),
                new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.AUTO_CONF, "")), changes.added());
        assertEquals(List.of(new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, "1.10.12"),
                new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.BSQ_SWAP, "")), changes.removed());
        assertTrue(SecurityAdvisoryFields.getChanges(next, next).isEmpty());
    }

    // The current security advisory contains the hash, the signer may enter the account data again
    @Test
    void anAccountEnteredAgainIsNoChange() {
        SecurityAdvisoryContent current = new TradeSecurityAdvisory(List.of(), List.of(new PaymentAccountFilter("SEPA", "getIban", IBAN_HASH)));
        SecurityAdvisoryContent next = SecurityAdvisoryFields.toContent(SecurityAdvisoryType.TRADE,
                Map.of(SecurityAdvisoryEntry.Kind.PAYMENT_ACCOUNT, List.of("SEPA|getIban|" + IBAN)));

        assertTrue(SecurityAdvisoryFields.getChanges(current, next).isEmpty());
    }
}
