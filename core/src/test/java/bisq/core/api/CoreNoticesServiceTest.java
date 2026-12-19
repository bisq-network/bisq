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

package bisq.core.api;

import bisq.core.api.exception.FailedPreconditionException;
import bisq.core.api.exception.NotFoundException;
import bisq.core.api.model.NoticeStatus;
import bisq.core.notice.AwayChoice;
import bisq.core.notice.NoticeDecisionService;
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticeService;
import bisq.core.notice.NoticeSigner;
import bisq.core.notice.NoticeType;
import bisq.core.notice.PendingNotice;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CoreNoticesServiceTest {
    private static final long DATE = 1_800_000_000_000L;
    private static final NoticeEntry TRADE_STOP = new NoticeEntry(NoticeEntry.Kind.TRADE_BELOW_VERSION, "9.9.9");
    private static final NoticeEntry TRADER = new NoticeEntry(NoticeEntry.Kind.TRADER, "trader.onion:9999");

    private final NoticeService noticeService = mock(NoticeService.class);
    private final NoticeDecisionService noticeDecisionService = mock(NoticeDecisionService.class);
    private final CoreNoticesService service = new CoreNoticesService(noticeService, noticeDecisionService);

    @BeforeEach
    void setUp() {
        when(noticeService.getNoticeId(any())).thenReturn(Optional.empty());
        when(noticeService.getNoticeId(NoticeType.SOFTWARE)).thenReturn(Optional.of("software-id"));
        when(noticeService.getNoticeId(NoticeType.TRADE)).thenReturn(Optional.of("trade-id"));
        when(noticeDecisionService.getPendingEntries(any())).thenReturn(List.of());
        when(noticeDecisionService.getPendingEntries(NoticeType.SOFTWARE)).thenReturn(List.of(TRADE_STOP));
        when(noticeDecisionService.getPendingEntries(NoticeType.TRADE)).thenReturn(List.of(TRADER));
    }

    // A trade notice names no traders and accounts to the user, also not with the API
    @Test
    void theStatusListsTheNoticesWithPendingEntriesWithoutTheTraders() {
        NoticeSigner signer = new NoticeSigner.BitcoinKey("02ab");
        when(noticeDecisionService.getPendingNotices()).thenReturn(List.of(
                new PendingNotice(NoticeType.TRADE, "trade-id", DATE + 1, signer, List.of(TRADER)),
                new PendingNotice(NoticeType.SOFTWARE, "software-id", DATE, signer, List.of(TRADE_STOP))));
        when(noticeDecisionService.getAwayChoice()).thenReturn(Optional.of(AwayChoice.CARRY_ON));
        when(noticeDecisionService.getBanListAccepted()).thenReturn(Optional.of(false));
        when(noticeDecisionService.getHaltAccepted()).thenReturn(Optional.empty());

        NoticeStatus status = service.getNoticeStatus();

        assertEquals(List.of(new PendingNotice(NoticeType.TRADE, "trade-id", DATE + 1, signer,
                        List.of(new NoticeEntry(NoticeEntry.Kind.TRADER, ""))),
                new PendingNotice(NoticeType.SOFTWARE, "software-id", DATE, signer, List.of(TRADE_STOP))),
                status.pendingNotices());
        assertEquals(Optional.of(AwayChoice.CARRY_ON), status.awayChoice());
        assertEquals(Optional.of(false), status.banListAccepted());
        assertEquals(Optional.empty(), status.haltAccepted());
    }

    @Test
    void anAnswerAcceptsOrRejectsThePendingEntriesOfTheNoticeWithTheId() {
        service.answerNotice("software", "software-id", true);
        verify(noticeDecisionService).answer(List.of(TRADE_STOP), true);

        service.answerNotice("TRADE", "trade-id", false);
        verify(noticeDecisionService).answer(List.of(TRADER), false);
    }

    // The operator has not seen a newer notice, so the answer must not apply to it
    @Test
    void anAnswerToAnOlderNoticeIsRefused() {
        assertThrows(FailedPreconditionException.class, () -> service.answerNotice("SOFTWARE", "older-id", true));
        verify(noticeDecisionService, never()).answer(any(), anyBoolean());
    }

    @Test
    void anAnswerWithoutANoticeOrPendingEntriesIsRefused() {
        assertThrows(NotFoundException.class, () -> service.answerNotice("NODE", "node-id", true));
        when(noticeDecisionService.getPendingEntries(NoticeType.SOFTWARE)).thenReturn(List.of());
        assertThrows(FailedPreconditionException.class, () -> service.answerNotice("SOFTWARE", "software-id", true));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> service.answerNotice("OTHER", "id", true))
                .getMessage().contains("SOFTWARE"));
        verify(noticeDecisionService, never()).answer(any(), anyBoolean());
    }

    @Test
    void theAnswersCanBeWithdrawn() {
        service.withdrawNoticeAnswers();
        verify(noticeDecisionService).withdrawAnswers();
    }

    @Test
    void onlyTheGivenChoicesChange() {
        service.setNoticeChoices(null, false, "");
        verify(noticeDecisionService).setHaltAccepted(false);
        verify(noticeDecisionService, never()).setBanListAccepted(anyBoolean());
        verify(noticeDecisionService, never()).setAwayChoice(any());

        service.setNoticeChoices(true, null, "carry_on");
        verify(noticeDecisionService).setBanListAccepted(true);
        verify(noticeDecisionService).setAwayChoice(AwayChoice.CARRY_ON);
    }

    // A request with an error changes nothing
    @Test
    void anUnknownAwayChoiceChangesNoChoice() {
        assertThrows(IllegalArgumentException.class, () -> service.setNoticeChoices(true, true, "later"));
        verify(noticeDecisionService, never()).setBanListAccepted(anyBoolean());
        verify(noticeDecisionService, never()).setHaltAccepted(anyBoolean());
    }
}
