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

import bisq.common.config.Config;

import java.util.Arrays;
import java.util.Date;
import java.util.List;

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

        String description = NoticeTexts.getDescription(NoticeType.SOFTWARE, entries);

        assertFalse(description.contains("notice.software."), description);
        assertTrue(description.split("\n").length > entries.size(), description);
        assertTrue(description.contains("9.8.7"), description);
    }

    // A rejection or acceptance must not depend on who the traders are
    @Test
    void aTradeNoticeTellsNothingAboutTheTraders() {
        String description = NoticeTexts.getDescription(NoticeType.TRADE, List.of(
                new NoticeEntry(NoticeEntry.Kind.TRADER, "trader.onion:9999"),
                new NoticeEntry(NoticeEntry.Kind.PAYMENT_ACCOUNT, "SEPA|getIban|hash")));

        assertFalse(description.contains("trader.onion"), description);
        assertFalse(description.contains("SEPA"), description);
        assertFalse(description.startsWith("notice."), description);
    }

    @Test
    void aNodeNoticeCountsTheNodesOfEachRole() {
        String description = NoticeTexts.getDescription(NoticeType.NODE, List.of(
                new NoticeEntry(NoticeEntry.Kind.MEDIATOR, "a.onion:9999"),
                new NoticeEntry(NoticeEntry.Kind.MEDIATOR, "b.onion:9999"),
                new NoticeEntry(NoticeEntry.Kind.REFUND_AGENT, "c.onion:9999"),
                new NoticeEntry(NoticeEntry.Kind.SEED_NODE, "d.onion:8000"),
                new NoticeEntry(NoticeEntry.Kind.BTC_NODE, "e.onion:8333"),
                new NoticeEntry(NoticeEntry.Kind.PRICE_RELAY_NODE, "f.example.com")));

        assertFalse(description.contains("notice.node."), description);
        assertFalse(description.contains(".onion"), description);
        assertTrue(description.contains(": 2"), description);
        assertTrue(description.split("\n").length >= 6, description);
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
    void namesTheDateAndTheKindOfTheKeyWhichHasSigned() {
        NoticeSigner bitcoinKey = new NoticeSigner.BitcoinKey("02ab");
        NoticeSigner pgpKey = new NoticeSigners(new Config()).getSigners(NoticeType.SOFTWARE).get(0);
        String date = DisplayUtils.formatDateTime(new Date(7));

        assertEquals(Res.get("notice.signedWithBitcoinKey", date), NoticeTexts.getSigned(signedWith(bitcoinKey)));
        assertEquals(Res.get("notice.signedWithPgpKey", date), NoticeTexts.getSigned(signedWith(pgpKey)));
        assertTrue(NoticeTexts.getSigned(signedWith(pgpKey)).contains(date));
        assertEquals(Res.get("notice.bitcoinKey", "02ab"), NoticeTexts.getName(bitcoinKey));
        assertTrue(NoticeTexts.getName(pgpKey).contains("B8A5D214ADFAA387A14C8BCF02AA2BAE387C8307"));
    }

    private static PendingNotice signedWith(NoticeSigner signer) {
        return new PendingNotice(NoticeType.NODE, "id", 7, signer, List.of());
    }
}
