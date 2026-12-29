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

import bisq.desktop.util.DisplayUtils;

import bisq.core.locale.Res;
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticeSigner;
import bisq.core.notice.NoticeSigners;
import bisq.core.notice.NoticeType;
import bisq.core.notice.PendingNotice;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

class NoticeTextsTest {
    @BeforeAll
    static void setUp() {
        Res.setup();
    }

    @Test
    void everyTypeHasAHeadline() {
        Arrays.stream(NoticeType.values())
                .forEach(type -> assertFalse(NoticeTexts.getHeadline(type).startsWith("notice."), type.name()));
    }

    @Test
    void aSoftwareNoticeNamesEveryStopAndTheVersionToUpdateTo() {
        List<NoticeEntry> entries = Arrays.stream(NoticeEntry.Kind.values())
                .filter(kind -> kind.getType() == NoticeType.SOFTWARE)
                .map(kind -> new NoticeEntry(kind, "9.8.7"))
                .toList();

        String description = NoticeTexts.getDescription(NoticeType.SOFTWARE, entries, List.of(), false);

        assertFalse(description.contains("notice.software."), description);
        assertTrue(description.split("\n").length > entries.size(), description);
        assertTrue(description.contains("9.8.7"), description);
    }

    // The user has accepted the stop for another version, so it is in force while the window asks about it
    @Test
    void aSoftwareNoticeSaysWhichStopStaysInForceUntilTheAnswer() {
        NoticeEntry tradeStop = new NoticeEntry(NoticeEntry.Kind.TRADE_BELOW_VERSION, "9.8.7");
        NoticeEntry daoStop = new NoticeEntry(NoticeEntry.Kind.DAO_BELOW_VERSION, "9.8.7");

        String[] lines = NoticeTexts.getDescription(NoticeType.SOFTWARE, List.of(tradeStop, daoStop), List.of(daoStop), false)
                .split("\n");

        assertEquals("- " + Res.get("notice.software.TRADE_BELOW_VERSION", "9.8.7"), lines[1]);
        assertEquals("- " + Res.get("notice.software.goesOn", Res.get("notice.software.DAO_BELOW_VERSION", "9.8.7")),
                lines[2]);
        assertTrue(lines[2].contains("remains in effect until you decide"), lines[2]);

        lines = NoticeTexts.getDescription(NoticeType.SOFTWARE, List.of(daoStop), List.of(daoStop), true).split("\n");
        assertTrue(lines[1].endsWith("It remains in effect.)"), lines[1]);
    }

    // Another source can stop new trades as well, so the text for no pause must not say that new trades go on
    @Test
    void saysWhetherTheQuestionPausesNewTrades() {
        assertEquals(Res.get("notice.paused.OTHER"),
                NoticeTexts.getEffectUntilAnswered(EnumSet.allOf(TradeKind.class)));
        assertEquals(Res.get("notice.paused.BSQ_SWAP") + "\n" + Res.get("notice.paused.XMR"),
                NoticeTexts.getEffectUntilAnswered(EnumSet.of(TradeKind.XMR, TradeKind.BSQ_SWAP)));
        assertEquals(Res.get("notice.notPaused"), NoticeTexts.getEffectUntilAnswered(Set.of()));
        assertFalse(NoticeTexts.getEffectUntilAnswered(Set.of()).contains("go on"));
    }

    // A rejection or acceptance must not depend on who the traders are
    @Test
    void aTradeNoticeTellsNothingAboutTheTraders() {
        String description = NoticeTexts.getDescription(NoticeType.TRADE, List.of(
                new NoticeEntry(NoticeEntry.Kind.TRADER, "trader.onion:9999"),
                new NoticeEntry(NoticeEntry.Kind.PAYMENT_ACCOUNT, "SEPA|getIban|hash")), List.of(), false);

        assertFalse(description.contains("trader.onion"), description);
        assertFalse(description.contains("SEPA"), description);
        assertFalse(description.startsWith("notice."), description);
        assertTrue(description.endsWith(Res.get("notice.trade.question")), description);
        assertEquals(Res.get("notice.trade"),
                NoticeTexts.getDescription(NoticeType.TRADE, List.of(), List.of(), true));
    }

    @Test
    void aNodeNoticeCountsTheNodesOfEachRole() {
        String description = NoticeTexts.getDescription(NoticeType.NODE, List.of(
                new NoticeEntry(NoticeEntry.Kind.MEDIATOR, "a.onion:9999"),
                new NoticeEntry(NoticeEntry.Kind.MEDIATOR, "b.onion:9999"),
                new NoticeEntry(NoticeEntry.Kind.REFUND_AGENT, "c.onion:9999"),
                new NoticeEntry(NoticeEntry.Kind.SEED_NODE, "d.onion:8000"),
                new NoticeEntry(NoticeEntry.Kind.BTC_NODE, "e.onion:8333"),
                new NoticeEntry(NoticeEntry.Kind.PRICE_RELAY_NODE, "f.example.com")), List.of(), false);

        assertFalse(description.contains("notice.node."), description);
        assertFalse(description.contains(".onion"), description);
        assertTrue(description.contains(": 2"), description);
        assertTrue(description.split("\n").length >= 6, description);
    }

    @Test
    void anAcceptedSeedOrBitcoinNodeNeedsARestart() {
        for (NoticeEntry.Kind kind : NoticeEntry.Kind.values()) {
            List<NoticeEntry> entries = List.of(new NoticeEntry(kind, "value"));
            boolean needsRestart = kind == NoticeEntry.Kind.SEED_NODE || kind == NoticeEntry.Kind.BTC_NODE;
            assertEquals(needsRestart ? Optional.of(Res.get("notice.node.restart")) : Optional.empty(),
                    NoticeTexts.getRestartHint(entries, null), kind.name());
            assertEquals(needsRestart ? Optional.of(Res.get("notice.node.restartAccepted")) : Optional.empty(),
                    NoticeTexts.getRestartHint(entries, true), kind.name());
            assertEquals(Optional.empty(), NoticeTexts.getRestartHint(entries, false), kind.name());
        }
    }

    @Test
    void theAddressesOfTheNodesAreGroupedByRole() {
        assertEquals(String.join("\n",
                Res.get("notice.node.MEDIATOR", 2), "a.onion:9999", "b.onion:9999", "",
                Res.get("notice.node.SEED_NODE", 1), "d.onion:8000"), NoticeTexts.getAddresses(List.of(
                new NoticeEntry(NoticeEntry.Kind.MEDIATOR, "a.onion:9999"),
                new NoticeEntry(NoticeEntry.Kind.SEED_NODE, "d.onion:8000"),
                new NoticeEntry(NoticeEntry.Kind.MEDIATOR, "b.onion:9999"))));
    }

    @Test
    void namesTheDateAndTheKeyWhichHasSigned() {
        NoticeSigner pgpKey = new NoticeSigners(new Config()).getSigners(NoticeType.SOFTWARE).get(0);
        String date = DisplayUtils.formatDateTime(new Date(7));

        String name = Res.get("notice.pgpKey", "387C 8307");
        assertEquals(name, NoticeTexts.getName(pgpKey));
        assertEquals(Res.get("notice.signedWithPgpKey", date, name), NoticeTexts.getSigned(signedWith(pgpKey)));
        assertTrue(NoticeTexts.getSigned(signedWith(pgpKey)).contains(date));
        assertTrue(NoticeTexts.getSigned(signedWith(pgpKey)).contains("387C 8307"));
        assertEquals("B8A5D214ADFAA387A14C8BCF02AA2BAE387C8307", pgpKey.getId());
    }

    private static PendingNotice signedWith(NoticeSigner signer) {
        return new PendingNotice(NoticeType.NODE, "id", 7, signer, List.of());
    }
}
