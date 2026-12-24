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


package bisq.desktop.main.notices;

import bisq.core.filter.PaymentAccountFilter;
import bisq.core.filter.PaymentAccountFilterMatcher;
import bisq.core.locale.Res;
import bisq.core.notice.NodeNotice;
import bisq.core.notice.NoticeContent;
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticeType;
import bisq.core.notice.SoftwareNotice;
import bisq.core.notice.TradeNotice;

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

class NoticeFieldsTest {
    private static final String IBAN = "DE89370400440532013000";
    private static final String IBAN_HASH = PaymentAccountFilterMatcher.hashValue("SEPA", "getIban", IBAN);
    private static final TradeNotice EMPTY_TRADE_NOTICE = new TradeNotice(List.of(), List.of());

    @BeforeAll
    static void setUp() {
        Res.setup();
    }

    @Test
    void theFieldsGiveBackTheContentOfEachType() {
        List<NoticeContent> contents = List.of(
                new SoftwareNotice("1.10.13", "1.10.12", true, false, true, false),
                new TradeNotice(List.of("trader.onion:9999"),
                        List.of(new PaymentAccountFilter("SEPA", "getIban", IBAN_HASH))),
                new NodeNotice(List.of("mediator.onion:9999"),
                        List.of("refundagent.onion:9999"),
                        List.of("seed.onion:8000"),
                        List.of("btcnode.onion:8333"),
                        List.of("price.example.com")));

        contents.forEach(content ->
                assertEquals(content, NoticeFields.toContent(content.getType(), NoticeFields.toFields(content))));
    }

    @Test
    void aNoticeWithoutFieldsHasNoEntries() {
        Arrays.stream(NoticeType.values()).forEach(type -> {
            NoticeContent content = NoticeFields.toContent(type, Map.of());
            assertEquals(type, content.getType());
            assertTrue(content.getEntries().isEmpty(), type.name());
            assertTrue(NoticeFields.toFields(content).values().stream().allMatch(List::isEmpty), type.name());
        });
    }

    @Test
    void onlyTheHashOfTheAccountDataIsPublished() {
        TradeNotice notice = (TradeNotice) NoticeFields.toContent(NoticeType.TRADE, Map.of(
                NoticeEntry.Kind.PAYMENT_ACCOUNT, List.of("SEPA|getIban|" + IBAN, " SEPA | getIban | " + IBAN_HASH)));

        assertEquals(List.of(new PaymentAccountFilter("SEPA", "getIban", IBAN_HASH),
                        new PaymentAccountFilter("SEPA", "getIban", IBAN_HASH)),
                notice.bannedPaymentAccounts());
    }

    // It would otherwise be hashed again and match no account
    @Test
    void aHashInUpperCaseIsRefused() {
        assertFalse(NoticeFields.toContent(NoticeType.TRADE, Map.of(NoticeEntry.Kind.PAYMENT_ACCOUNT,
                List.of("SEPA|getIban|" + IBAN_HASH.toUpperCase(Locale.ROOT)))).isValid());
    }

    @Test
    void aSecondVersionInAFieldMakesTheNoticeInvalid() {
        assertFalse(NoticeFields.toContent(NoticeType.SOFTWARE,
                Map.of(NoticeEntry.Kind.TRADE_BELOW_VERSION, List.of("1.10.13", "1.10.14"))).isValid());
    }

    @Test
    void aListTakesEntriesSeparatedByCommasOrLineBreaks() {
        assertEquals(List.of("a.onion:1", "b.onion:2", "c.onion:3"),
                NoticeFields.toValues(NoticeEntry.Kind.TRADER, " a.onion:1,b.onion:2\n\nc.onion:3, "));
        assertEquals(List.of("SEPA|getHolderName|Doe, John", "SEPA|getIban|DE1"),
                NoticeFields.toValues(NoticeEntry.Kind.PAYMENT_ACCOUNT,
                        "SEPA|getHolderName|Doe, John\n\n SEPA|getIban|DE1 "));
        assertEquals(List.of("1.10.13, 1.10.14"),
                NoticeFields.toValues(NoticeEntry.Kind.TRADE_BELOW_VERSION, " 1.10.13, 1.10.14 "));
        assertEquals(List.of(), NoticeFields.toValues(NoticeEntry.Kind.DAO_BELOW_VERSION, "  "));
    }

    @Test
    void namesTheValuesWhichOtherNodesWouldRefuse() {
        assertEquals(List.of("1.10", "1.10.13, 1.10.14"), NoticeFields.getInvalidValues(NoticeType.SOFTWARE, Map.of(
                NoticeEntry.Kind.TRADE_BELOW_VERSION, List.of("1.10"),
                NoticeEntry.Kind.DAO_BELOW_VERSION, List.of("1.10.13, 1.10.14"),
                NoticeEntry.Kind.DAO, List.of(""))));
        assertEquals(List.of(), NoticeFields.getInvalidValues(NoticeType.SOFTWARE, Map.of(
                NoticeEntry.Kind.TRADE_BELOW_VERSION, List.of("1.10.13"),
                NoticeEntry.Kind.API, List.of(""))));

        assertEquals(List.of("Trader.onion:9999", "SEPA|getIban", "SEPA|getIban|", "SEPA|iban|" + IBAN,
                        "SEPA|getIban|DE1, SEPA|getIban|DE2"),
                NoticeFields.getInvalidValues(NoticeType.TRADE, Map.of(
                        NoticeEntry.Kind.TRADER, List.of("trader.onion:9999", "Trader.onion:9999"),
                        NoticeEntry.Kind.PAYMENT_ACCOUNT, List.of("SEPA|getIban|" + IBAN, "SEPA|getIban",
                                "SEPA|getIban|", "SEPA|iban|" + IBAN,
                                // Two accounts in one line
                                "SEPA|getIban|DE1, SEPA|getIban|DE2"))));

        assertEquals(List.of("seed.onion", "price.onion"), NoticeFields.getInvalidValues(NoticeType.NODE, Map.of(
                NoticeEntry.Kind.SEED_NODE, List.of("seed.onion:8000", "seed.onion"),
                NoticeEntry.Kind.PRICE_RELAY_NODE, List.of("price.onion", "price.example.com"))));
    }

    // Nodes accept it, as a later version can know the payment method, but it would match no account here
    @Test
    void namesAnAddedAccountOfAPaymentMethodWhichThisVersionDoesNotKnow() {
        Map<NoticeEntry.Kind, List<String>> fields = Map.of(NoticeEntry.Kind.PAYMENT_ACCOUNT,
                List.of("UNKNOWN_METHOD|getIban|" + IBAN));

        assertEquals(List.of(), NoticeFields.getInvalidValues(NoticeType.TRADE, fields));
        assertEquals(new NoticeFields.UnmatchedAccounts(List.of("UNKNOWN_METHOD|getIban|" + IBAN), List.of()),
                NoticeFields.getUnmatchedAccounts(EMPTY_TRADE_NOTICE, fields));
        assertTrue(new TradeNotice(List.of(),
                List.of(new PaymentAccountFilter("UNKNOWN_METHOD", "getIban", IBAN_HASH))).isValid());
    }

    // The node compares the text which the named method returns from the account data
    @Test
    void namesAnAddedAccountWhoseMethodNameDoesNotIdentifyIt() {
        Map<NoticeEntry.Kind, List<String>> fields = Map.of(NoticeEntry.Kind.PAYMENT_ACCOUNT, List.of(
                "SEPA|getAccountNr|" + IBAN,
                "SEPA|getMaxTradePeriod|" + IBAN,
                "SEPA|getHolderName|Someone",
                "SEPA|getBic|COBADEFFXXX"));

        assertEquals(List.of("SEPA|getAccountNr|" + IBAN, "SEPA|getMaxTradePeriod|" + IBAN, "SEPA|getBic|COBADEFFXXX"),
                NoticeFields.getUnmatchedAccounts(EMPTY_TRADE_NOTICE, fields).added());
    }

    // A signer of an earlier version can renew a notice with an account of a payment method of a later version
    @Test
    void keepsAnAccountOfTheCurrentNoticeWhichThisVersionCannotMatch() {
        PaymentAccountFilter laterAccount = new PaymentAccountFilter("LATER_METHOD", "getIban", IBAN_HASH);
        TradeNotice current = new TradeNotice(List.of(), List.of(laterAccount,
                new PaymentAccountFilter("SEPA", "getIban", IBAN_HASH)));
        Map<NoticeEntry.Kind, List<String>> fields = new EnumMap<>(NoticeFields.toFields(current));

        assertEquals(new NoticeFields.UnmatchedAccounts(List.of(), List.of("LATER_METHOD|getIban|" + IBAN_HASH)),
                NoticeFields.getUnmatchedAccounts(current, fields));

        fields.put(NoticeEntry.Kind.PAYMENT_ACCOUNT, List.of("LATER_METHOD|getIban|" + IBAN_HASH,
                "OTHER_METHOD|getIban|" + IBAN));
        assertEquals(new NoticeFields.UnmatchedAccounts(List.of("OTHER_METHOD|getIban|" + IBAN),
                List.of("LATER_METHOD|getIban|" + IBAN_HASH)), NoticeFields.getUnmatchedAccounts(current, fields));
    }

    @Test
    void namesTheAddedAndTheRemovedEntries() {
        NoticeContent current = new SoftwareNotice("1.10.12", "", true, true, false, false);
        NoticeContent next = new SoftwareNotice("1.10.13", "", true, false, false, true);

        NoticeFields.Changes changes = NoticeFields.getChanges(current, next);

        assertEquals(List.of(new NoticeEntry(NoticeEntry.Kind.TRADE_BELOW_VERSION, "1.10.13"),
                new NoticeEntry(NoticeEntry.Kind.AUTO_CONF, "")), changes.added());
        assertEquals(List.of(new NoticeEntry(NoticeEntry.Kind.TRADE_BELOW_VERSION, "1.10.12"),
                new NoticeEntry(NoticeEntry.Kind.BSQ_SWAP, "")), changes.removed());
        assertTrue(NoticeFields.getChanges(next, next).isEmpty());
    }

    // The current notice contains the hash, the signer may enter the account data again
    @Test
    void anAccountEnteredAgainIsNoChange() {
        NoticeContent current = new TradeNotice(List.of(), List.of(new PaymentAccountFilter("SEPA", "getIban", IBAN_HASH)));
        NoticeContent next = NoticeFields.toContent(NoticeType.TRADE,
                Map.of(NoticeEntry.Kind.PAYMENT_ACCOUNT, List.of("SEPA|getIban|" + IBAN)));

        assertTrue(NoticeFields.getChanges(current, next).isEmpty());
    }
}
