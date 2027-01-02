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

import bisq.desktop.util.DisplayUtils;

import bisq.core.filter.PaymentAccountFilter;
import bisq.core.locale.Res;
import bisq.core.securityadvisory.NodeSecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.securityadvisory.SecurityAdvisorySigner;
import bisq.core.securityadvisory.SecurityAdvisorySigners;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.PendingSecurityAdvisory;
import bisq.core.securityadvisory.TradeSecurityAdvisory;
import bisq.core.offer.TradeKind;

import bisq.common.config.Config;

import java.util.Arrays;
import java.util.Date;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityAdvisoryTextsTest {
    @BeforeAll
    static void setUp() {
        Res.setup();
    }

    @Test
    void everyTypeHasAHeadline() {
        Arrays.stream(SecurityAdvisoryType.values())
                .forEach(type -> assertFalse(SecurityAdvisoryTexts.getHeadline(type).startsWith("notice."), type.name()));
    }

    @Test
    void aSoftwareSecurityAdvisoryNamesEveryStopAndTheVersionToUpdateTo() {
        List<SecurityAdvisoryEntry> entries = Arrays.stream(SecurityAdvisoryEntry.Kind.values())
                .filter(kind -> kind.getType() == SecurityAdvisoryType.SOFTWARE)
                .map(kind -> new SecurityAdvisoryEntry(kind, "9.8.7"))
                .toList();

        String description = SecurityAdvisoryTexts.getDescription(SecurityAdvisoryType.SOFTWARE, entries, List.of(), false);

        assertFalse(description.contains("notice.software."), description);
        assertTrue(description.split("\n").length > entries.size(), description);
        assertTrue(description.contains("9.8.7"), description);
    }

    // The user has accepted the stop for another version, so it is in force while the window asks about it
    @Test
    void aSoftwareSecurityAdvisorySaysWhichStopStaysInForceUntilTheAnswer() {
        SecurityAdvisoryEntry tradeStop = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, "9.8.7");
        SecurityAdvisoryEntry daoStop = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.DAO_BELOW_VERSION, "9.8.7");

        String[] lines = SecurityAdvisoryTexts.getDescription(SecurityAdvisoryType.SOFTWARE, List.of(tradeStop, daoStop), List.of(daoStop), false)
                .split("\n");

        assertEquals("- " + Res.get("notice.software.TRADE_BELOW_VERSION", "9.8.7"), lines[1]);
        assertEquals("- " + Res.get("notice.software.goesOn", Res.get("notice.software.DAO_BELOW_VERSION", "9.8.7")),
                lines[2]);
        assertTrue(lines[2].contains("remains in effect until you decide"), lines[2]);

        lines = SecurityAdvisoryTexts.getDescription(SecurityAdvisoryType.SOFTWARE, List.of(daoStop), List.of(daoStop), true).split("\n");
        assertTrue(lines[1].endsWith("It remains in effect.)"), lines[1]);
    }

    // Another source can stop new trades as well, so the text for no pause must not say that new trades go on
    @Test
    void saysWhetherTheQuestionPausesNewTrades() {
        assertEquals(Res.get("notice.paused.OTHER"),
                SecurityAdvisoryTexts.getEffectUntilAnswered(EnumSet.allOf(TradeKind.class)));
        assertEquals(Res.get("notice.paused.BSQ_SWAP") + "\n" + Res.get("notice.paused.XMR"),
                SecurityAdvisoryTexts.getEffectUntilAnswered(EnumSet.of(TradeKind.XMR, TradeKind.BSQ_SWAP)));
        assertEquals(Res.get("notice.notPaused"), SecurityAdvisoryTexts.getEffectUntilAnswered(Set.of()));
        assertFalse(SecurityAdvisoryTexts.getEffectUntilAnswered(Set.of()).contains("go on"));
    }

    // A rejection or acceptance must not depend on who the traders are
    @Test
    void aTradeSecurityAdvisoryTellsNothingAboutTheTraders() {
        String description = SecurityAdvisoryTexts.getDescription(SecurityAdvisoryType.TRADE, List.of(
                new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADER, "trader.onion:9999"),
                new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.PAYMENT_ACCOUNT, "SEPA|getIban|hash")), List.of(), false);

        assertFalse(description.contains("trader.onion"), description);
        assertFalse(description.contains("SEPA"), description);
        assertFalse(description.startsWith("notice."), description);
        assertTrue(description.endsWith(Res.get("notice.trade.question")), description);
        assertEquals(Res.get("notice.trade"),
                SecurityAdvisoryTexts.getDescription(SecurityAdvisoryType.TRADE, List.of(), List.of(), true));
    }

    @Test
    void aNodeSecurityAdvisoryCountsTheNodesOfEachRole() {
        String description = SecurityAdvisoryTexts.getDescription(SecurityAdvisoryType.NODE, List.of(
                new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.MEDIATOR, "a.onion:9999"),
                new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.MEDIATOR, "b.onion:9999"),
                new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.REFUND_AGENT, "c.onion:9999"),
                new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.SEED_NODE, "d.onion:8000"),
                new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.BTC_NODE, "e.onion:8333"),
                new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE, "f.example.com")), List.of(), false);

        assertFalse(description.contains("notice.node."), description);
        assertFalse(description.contains(".onion"), description);
        assertTrue(description.contains(": 2"), description);
        assertTrue(description.split("\n").length >= 6, description);
    }

    @Test
    void anAcceptedSeedOrBitcoinNodeNeedsARestart() {
        for (SecurityAdvisoryEntry.Kind kind : SecurityAdvisoryEntry.Kind.values()) {
            List<SecurityAdvisoryEntry> entries = List.of(new SecurityAdvisoryEntry(kind, "value"));
            boolean needsRestart = kind == SecurityAdvisoryEntry.Kind.SEED_NODE || kind == SecurityAdvisoryEntry.Kind.BTC_NODE;
            assertEquals(needsRestart ? Optional.of(Res.get("notice.node.restart")) : Optional.empty(),
                    SecurityAdvisoryTexts.getRestartHint(entries, null), kind.name());
            assertEquals(needsRestart ? Optional.of(Res.get("notice.node.restartAccepted")) : Optional.empty(),
                    SecurityAdvisoryTexts.getRestartHint(entries, true), kind.name());
            assertEquals(Optional.empty(), SecurityAdvisoryTexts.getRestartHint(entries, false), kind.name());
        }
    }

    @Test
    void theAddressesOfTheNodesAreGroupedByRole() {
        assertEquals(String.join("\n",
                Res.get("notice.node.MEDIATOR", 2), "a.onion:9999", "b.onion:9999", "",
                Res.get("notice.node.SEED_NODE", 1), "d.onion:8000"), SecurityAdvisoryTexts.getAddresses(List.of(
                new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.MEDIATOR, "a.onion:9999"),
                new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.SEED_NODE, "d.onion:8000"),
                new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.MEDIATOR, "b.onion:9999"))));
    }

    // Anyone can create a key whose fingerprint ends with given characters, so the end alone does not name a key
    @Test
    void namesTheKeyWhichHasSignedWithItsWholeFingerprint() {
        SecurityAdvisorySigner pgpKey = new SecurityAdvisorySigners(new Config()).getSigners(SecurityAdvisoryType.SOFTWARE).get(0);

        String fingerprint = "B8A5 D214 ADFA A387 A14C 8BCF 02AA 2BAE 387C 8307";
        assertEquals(fingerprint, SecurityAdvisoryTexts.getFingerprint(pgpKey));
        assertEquals(fingerprint.replace(" ", ""), pgpKey.getId());
        assertEquals(Res.get("notice.pgpKey", fingerprint), SecurityAdvisoryTexts.getName(pgpKey));
    }

    // A window which breaks the line inside the fingerprint makes it hard to compare
    @Test
    void givesTheFingerprintOfTheKeyWhichHasSignedALineOfItsOwn() {
        SecurityAdvisorySigner pgpKey = new SecurityAdvisorySigners(new Config()).getSigners(SecurityAdvisoryType.SOFTWARE).get(0);
        String fingerprint = "B8A5 D214 ADFA A387 A14C 8BCF 02AA 2BAE 387C 8307";
        String date = DisplayUtils.formatDateTime(new Date(7));

        assertEquals(Res.get("notice.signedWithPgpKey", date) + "\n" + fingerprint,
                SecurityAdvisoryTexts.getSigned(signedWith(pgpKey)));
        assertEquals(Res.get("noticeSigner.current", date) + "\n" + fingerprint, SecurityAdvisoryTexts.getCurrent(7, pgpKey));
        assertEquals(Res.get("noticeSigner.pgp.valid") + "\n" + fingerprint, SecurityAdvisoryTexts.getValidSignature(pgpKey));
        List.of(SecurityAdvisoryTexts.getSigned(signedWith(pgpKey)), SecurityAdvisoryTexts.getCurrent(7, pgpKey))
                .forEach(text -> assertTrue(text.lines().findFirst().orElseThrow().contains(date), text));
        List.of(Res.get("notice.signedWithPgpKey", date), Res.get("noticeSigner.current", date), Res.get("noticeSigner.pgp.valid"))
                .forEach(text -> assertFalse(text.contains("{") || text.contains("\n") || text.startsWith("notice"), text));
    }

    @Test
    void listsTheOlderSecurityAdvisoriesOfThisNodeWithTheirDateAndKey() {
        SecurityAdvisorySigner pgpKey = new SecurityAdvisorySigners(new Config()).getSigners(SecurityAdvisoryType.SOFTWARE).get(1);

        List<String> lines = SecurityAdvisoryTexts.getOlderSecurityAdvisories(List.of(
                new SecurityAdvisoryService.OlderSecurityAdvisory("ID of older one", 7, Optional.of(pgpKey)),
                // The release no longer lists its key
                new SecurityAdvisoryService.OlderSecurityAdvisory("ID of oldest one", 3, Optional.empty())), pgpKey).lines().toList();

        assertEquals(List.of(Res.get("noticeSigner.older"),
                "- " + Res.get("noticeSigner.older.signed", DisplayUtils.formatDateTime(new Date(7)),
                        Res.get("notice.pgpKey", "B493 3191 06CC 3D1F 252E 19CB F806 F422 E222 AA02")),
                "- " + Res.get("noticeSigner.older.unknownKey", DisplayUtils.formatDateTime(new Date(3))),
                Res.get("noticeSigner.older.otherKey")), lines);
        assertFalse(String.join("", lines).contains("noticeSigner."), String.join("\n", lines));
    }

    // A version of Bisq which does not list the key of the current security advisory does not accept that one, so it
    // still needs an older one of a key which it lists
    @Test
    void saysIfAnOlderSecurityAdvisoryOfThisNodeHasAnotherKeyThanTheCurrentOne() {
        List<SecurityAdvisorySigner> signers = new SecurityAdvisorySigners(new Config()).getSigners(SecurityAdvisoryType.SOFTWARE);
        var ofFirstKey = new SecurityAdvisoryService.OlderSecurityAdvisory("ID of older one", 7, Optional.of(signers.get(0)));
        var ofSecondKey = new SecurityAdvisoryService.OlderSecurityAdvisory("ID of oldest one", 5, Optional.of(signers.get(1)));
        var ofUnlistedKey = new SecurityAdvisoryService.OlderSecurityAdvisory("ID of first one", 3, Optional.empty());
        String otherKey = "\n" + Res.get("noticeSigner.older.otherKey");

        assertFalse(SecurityAdvisoryTexts.getOlderSecurityAdvisories(List.of(ofFirstKey), signers.get(0)).endsWith(otherKey));
        // Its fingerprint tells whether it is the same key
        SecurityAdvisorySigner firstKeyAgain = new SecurityAdvisorySigners(new Config()).getSigners(SecurityAdvisoryType.SOFTWARE).get(0);
        assertFalse(SecurityAdvisoryTexts.getOlderSecurityAdvisories(List.of(ofFirstKey), firstKeyAgain).endsWith(otherKey));
        assertTrue(SecurityAdvisoryTexts.getOlderSecurityAdvisories(List.of(ofFirstKey), signers.get(1)).endsWith(otherKey));
        assertTrue(SecurityAdvisoryTexts.getOlderSecurityAdvisories(List.of(ofFirstKey, ofSecondKey), signers.get(0)).endsWith(otherKey));
        assertTrue(SecurityAdvisoryTexts.getOlderSecurityAdvisories(List.of(ofUnlistedKey), signers.get(0)).endsWith(otherKey));
    }

    // A text which is missing shows as its key
    @Test
    void everyTextAboutTheOlderSecurityAdvisoriesOfThisNodeExists() {
        List.of("noticeSigner.older", "noticeSigner.older.signed", "noticeSigner.older.unknownKey", "noticeSigner.older.otherKey",
                        "noticeSigner.older.remove", "noticeSigner.older.removed", "noticeSigner.older.notRemoved",
                        "noticeSigner.published.removedOlder")
                .forEach(key -> assertFalse(Res.get(key).startsWith("noticeSigner."), key));
    }

    @Test
    void saysHowManyOlderSecurityAdvisoriesThePublicationHasRemoved() {
        String removedOlder = Res.get("noticeSigner.published.removedOlder", 2);
        // The text names the number
        assertNotEquals(removedOlder, Res.get("noticeSigner.published.removedOlder", 3));
        assertEquals(Res.get("noticeSigner.published"), SecurityAdvisoryTexts.getPublished(false, 0));
        assertEquals(Res.get("noticeSigner.published") + " " + removedOlder, SecurityAdvisoryTexts.getPublished(false, 2));
        assertEquals(Res.get("noticeSigner.remove.published"), SecurityAdvisoryTexts.getPublished(true, 0));
        assertEquals(Res.get("noticeSigner.remove.published") + " " + removedOlder, SecurityAdvisoryTexts.getPublished(true, 2));
    }

    // Nodes accept a security advisory which names a value twice, and take it for one entry
    @Test
    void countsARepeatedValueOnce() {
        PaymentAccountFilter account = new PaymentAccountFilter("SEPA", "getIban", "ab".repeat(32));
        assertEquals(Res.get("notice.trade") +
                        "\n- " + Res.get("notice.active.TRADER", 1) +
                        "\n- " + Res.get("notice.active.PAYMENT_ACCOUNT", 1),
                SecurityAdvisoryTexts.getFields(new TradeSecurityAdvisory(
                        List.of("trader.onion:9999", "trader.onion:9999"), List.of(account, account))));
        assertEquals(Res.get("notice.node") + "\n- " + Res.get("notice.node.MEDIATOR", 2),
                SecurityAdvisoryTexts.getFields(new NodeSecurityAdvisory(
                        List.of("a.onion:9999", "b.onion:9999", "a.onion:9999"), List.of(), List.of(), List.of(), List.of())));
    }

    private static PendingSecurityAdvisory signedWith(SecurityAdvisorySigner signer) {
        return new PendingSecurityAdvisory(SecurityAdvisoryType.NODE, "id", 7, signer, List.of());
    }
}
