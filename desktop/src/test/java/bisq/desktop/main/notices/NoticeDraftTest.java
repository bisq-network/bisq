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
import bisq.core.notice.Notice;
import bisq.core.notice.NoticeContent;
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticeService;
import bisq.core.notice.NoticeType;
import bisq.core.notice.SignedNotice;
import bisq.core.notice.SoftwareNotice;
import bisq.core.notice.TradeNotice;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NoticeDraftTest {
    private static final Map<NoticeEntry.Kind, List<String>> STOP_BELOW_VERSION =
            Map.of(NoticeEntry.Kind.TRADE_BELOW_VERSION, List.of("1.10.14"));

    private final NoticeService noticeService = mock(NoticeService.class);
    private final SignedNotice signedNotice = mock(SignedNotice.class);
    private long date;

    @BeforeAll
    static void setUpTexts() {
        Res.setup();
    }

    @BeforeEach
    void setUp() {
        when(noticeService.getNotice(any())).thenReturn(Optional.empty());
        when(noticeService.getNoticeId(any())).thenReturn(Optional.empty());
        when(noticeService.newNotice(any())).thenAnswer(invocation -> notice(invocation.getArgument(0)));
    }

    @Test
    void namesTheChangedEntriesByFieldInTheOrderOfTheFields() {
        setCurrentNotice("id",
                new NodeNotice(List.of(), List.of(), List.of(), List.of("btcnode.onion:8333"), List.of()));
        NoticeDraft draft = new NoticeDraft(noticeService, NoticeType.NODE);

        String text = draft.update(Map.of(NoticeEntry.Kind.SEED_NODE, List.of("seed.onion:8000"),
                NoticeEntry.Kind.MEDIATOR, List.of("a.onion:9999", "b.onion:9999")));

        assertEquals(String.join("\n",
                Res.get("noticeSigner.changes.added"),
                "- " + Res.get("noticeSigner.field.MEDIATOR") + ": a.onion:9999, b.onion:9999",
                "- " + Res.get("noticeSigner.field.SEED_NODE") + ": seed.onion:8000",
                Res.get("noticeSigner.changes.removed"),
                "- " + Res.get("noticeSigner.field.BTC_NODE") + ": btcnode.onion:8333"), text);
        assertEquals(new NodeNotice(List.of("a.onion:9999", "b.onion:9999"), List.of(), List.of("seed.onion:8000"),
                List.of(), List.of()), draft.getNotice().orElseThrow().getContent());
    }

    @Test
    void aFlagIsNamedWithoutAValue() {
        setCurrentNotice("id", new SoftwareNotice("", "", true, false, false, false));

        assertEquals(Res.get("noticeSigner.changes.removed") + "\n- " + Res.get("noticeSigner.field.DAO"),
                new NoticeDraft(noticeService, NoticeType.SOFTWARE).update(Map.of()));
    }

    @Test
    void saysWhenTheEntriesAreTheSame() {
        assertEquals(Res.get("noticeSigner.changes.noEntries"),
                new NoticeDraft(noticeService, NoticeType.TRADE).update(Map.of()));

        setCurrentNotice("id", new SoftwareNotice("1.10.14", "", false, false, false, false));
        NoticeDraft draft = new NoticeDraft(noticeService, NoticeType.SOFTWARE);

        assertEquals(Res.get("noticeSigner.changes.none"),
                draft.update(NoticeFields.toFields(draft.getCurrentContent())));
        assertTrue(draft.getNotice().isPresent());
    }

    @Test
    void thereIsNoNoticeToSignWhileOtherNodesWouldRefuseIt() {
        NoticeDraft draft = new NoticeDraft(noticeService, NoticeType.TRADE);
        draft.update(Map.of());
        assertTrue(draft.getNotice().isPresent());

        assertEquals(Res.get("noticeSigner.invalidValues", "Trader"),
                draft.update(Map.of(NoticeEntry.Kind.TRADER, List.of("a.onion:9999", "Trader"))));
        assertEquals(Optional.empty(), draft.getNotice());

        assertEquals(Res.get("noticeSigner.unmatchedAccounts.added", "SEPA|getOther|DE1"),
                draft.update(Map.of(NoticeEntry.Kind.PAYMENT_ACCOUNT, List.of("SEPA|getOther|DE1"))));
        assertEquals(Optional.empty(), draft.getNotice());

        String tooManyEntries = Res.get("noticeSigner.tooManyEntries", NoticeContent.MAX_ENTRIES);
        assertEquals(tooManyEntries, draft.update(Map.of(NoticeEntry.Kind.TRADER,
                Collections.nCopies(NoticeContent.MAX_ENTRIES + 1, "a.onion:9999"))));
        assertEquals(Optional.empty(), draft.getNotice());

        // The limit of the size
        assertEquals(tooManyEntries, draft.update(Map.of(NoticeEntry.Kind.PAYMENT_ACCOUNT,
                Collections.nCopies(NoticeContent.MAX_ENTRIES, "SEPA|getIban|DE1"))));
        assertEquals(Optional.empty(), draft.getNotice());
    }

    @Test
    void namesTheAccountsOfTheCurrentNoticeWhichThisVersionCannotMatch() {
        String value = PaymentAccountFilterMatcher.hashValue("LATER", "getIban", "DE1");
        setCurrentNotice("id", new TradeNotice(List.of(),
                List.of(new PaymentAccountFilter("LATER", "getIban", value))));
        NoticeDraft draft = new NoticeDraft(noticeService, NoticeType.TRADE);

        String text = draft.update(NoticeFields.toFields(draft.getCurrentContent()));

        assertTrue(text.endsWith("\n" + Res.get("noticeSigner.unmatchedAccounts.kept", "LATER|getIban|" + value)),
                text);
        assertTrue(draft.getNotice().isPresent());
    }

    // A PGP key signs outside of Bisq, so a notice with a new date would need another signature
    @Test
    void theNoticeStaysTheSameUntilItsEntriesChange() {
        NoticeDraft draft = new NoticeDraft(noticeService, NoticeType.SOFTWARE);
        draft.update(STOP_BELOW_VERSION);
        Notice notice = draft.getNotice().orElseThrow();

        draft.update(STOP_BELOW_VERSION);
        assertSame(notice, draft.getNotice().orElseThrow());

        draft.update(Map.of());
        assertNotEquals(notice, draft.getNotice().orElseThrow());
    }

    // For example while the node is not connected to the P2P network yet
    @Test
    void theNoticeStaysTheSameWhenItsPublicationIsRefused() {
        setCurrentNotice("id", new SoftwareNotice("", "", false, false, false, false));
        NoticeDraft draft = new NoticeDraft(noticeService, NoticeType.SOFTWARE);
        draft.update(STOP_BELOW_VERSION);
        Notice notice = draft.getNotice().orElseThrow();
        doThrow(new IllegalArgumentException("not connected")).when(noticeService).publish(any(), any());

        assertEquals("not connected",
                assertThrows(IllegalArgumentException.class, () -> draft.publish(signedNotice)).getMessage());
        draft.update(STOP_BELOW_VERSION);

        assertSame(notice, draft.getNotice().orElseThrow());
    }

    // The new notice also replaces the one which has arrived, so its signer has to see the changes and to sign again
    @Test
    void refersToTheNoticeWhichHasArrivedOnlyAfterARefusedPublication() {
        NoticeDraft draft = new NoticeDraft(noticeService, NoticeType.SOFTWARE);
        draft.update(STOP_BELOW_VERSION);
        Notice notice = draft.getNotice().orElseThrow();
        setCurrentNotice("other", new SoftwareNotice("", "", true, false, false, false));
        doThrow(new IllegalArgumentException()).when(noticeService).publish(any(), any());

        assertThrows(IllegalArgumentException.class, () -> draft.publish(signedNotice));

        verify(noticeService).publish(signedNotice, Optional.empty());
        assertEquals(Optional.empty(), draft.getNotice());
        assertTrue(draft.update(STOP_BELOW_VERSION).contains(Res.get("noticeSigner.field.DAO")));
        assertTrue(draft.getNotice().orElseThrow().getDate() > notice.getDate());

        doNothing().when(noticeService).publish(any(), any());
        draft.publish(signedNotice);
        verify(noticeService).publish(signedNotice, Optional.of("other"));
    }

    @Test
    void warnsIfTheNodeHoldsNoNoticeOfTheType() {
        assertEquals(Optional.of(Res.get("noticeSigner.noCurrentNotice")),
                new NoticeDraft(noticeService, NoticeType.SOFTWARE).getWarning());

        setCurrentNotice("id", new SoftwareNotice("", "", false, false, false, false));
        assertEquals(Optional.empty(), new NoticeDraft(noticeService, NoticeType.SOFTWARE).getWarning());
    }

    // The signers must be able to lift such a notice, but not by mistake
    @Test
    void warnsIfTheCurrentNoticeHasFieldsWhichThisVersionDoesNotKnow() {
        setCurrentNotice("id", new SoftwareNotice("", "", false, false, false, false));
        when(noticeService.hasFieldsUnknownToThisVersion(NoticeType.SOFTWARE)).thenReturn(true);
        NoticeDraft draft = new NoticeDraft(noticeService, NoticeType.SOFTWARE);

        assertEquals(Res.get("noticeSigner.changes.none") + "\n" + Res.get("noticeSigner.unknownFields"),
                draft.update(Map.of()));
        assertTrue(draft.getNotice().isPresent());
        assertEquals(Optional.of(Res.get("noticeSigner.unknownFields")), draft.getWarning());
    }

    private void setCurrentNotice(String id, NoticeContent content) {
        Notice notice = notice(content);
        when(noticeService.getNotice(content.getType())).thenReturn(Optional.of(notice));
        when(noticeService.getNoticeId(content.getType())).thenReturn(Optional.of(id));
    }

    private Notice notice(NoticeContent content) {
        return new Notice("BTC_REGTEST", ++date, content);
    }
}
