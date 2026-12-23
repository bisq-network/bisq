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

import bisq.core.notice.ArrivalChoice;
import bisq.core.notice.NoticeDecisionService;
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticeSigner;
import bisq.core.notice.NoticeSigners;
import bisq.core.notice.NoticeType;
import bisq.core.notice.PendingNotice;

import bisq.common.UserThread;
import bisq.common.config.Config;

import javafx.beans.property.SimpleBooleanProperty;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static bisq.desktop.main.notices.NoticePresentation.Choice.ARRIVAL;
import static bisq.desktop.main.notices.NoticePresentation.Choice.BAN_LIST;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NoticePresentationTest {
    private static final NoticeEntry TRADE_STOP = new NoticeEntry(NoticeEntry.Kind.TRADE_BELOW_VERSION, "9.9.9");
    private static final NoticeEntry DAO_STOP = new NoticeEntry(NoticeEntry.Kind.DAO, "");
    private static final NoticeEntry TRADER = new NoticeEntry(NoticeEntry.Kind.TRADER, "trader.onion:9999");
    private static final NoticeSigner SIGNER = new NoticeSigners(new Config()).getSigners(NoticeType.SOFTWARE).get(0);
    private static final PendingNotice SOFTWARE_NOTICE = new PendingNotice(NoticeType.SOFTWARE, "software", 1, SIGNER,
            List.of(TRADE_STOP));
    private static final PendingNotice TRADE_NOTICE = new PendingNotice(NoticeType.TRADE, "trade", 2, SIGNER,
            List.of(TRADER));

    private final NoticeDecisionService service = mock(NoticeDecisionService.class);
    private final List<Object> shownWindows = new ArrayList<>();
    private final List<PendingNotice> informations = new ArrayList<>();
    private boolean isWindowOpen;
    private boolean isChoicesWindowCancelable;
    private int discardedWindows;

    private final NoticePresentation presentation = new NoticePresentation(service) {
        @Override
        boolean isWindowOpen() {
            return isWindowOpen;
        }

        @Override
        void showChoices(Set<Choice> choices, boolean isCancelable) {
            shownWindows.add(choices);
            isChoicesWindowCancelable = isCancelable;
            isWindowOpen = true;
        }

        @Override
        void showNotice(PendingNotice notice) {
            shownWindows.add(notice);
            isWindowOpen = true;
        }

        @Override
        void showInformation(PendingNotice notice) {
            informations.add(notice);
            isWindowOpen = true;
        }

        @Override
        void discardWindow() {
            discardedWindows++;
        }
    };

    @BeforeEach
    void setUp() {
        when(service.getBanListAccepted()).thenReturn(Optional.of(true));
        when(service.getArrivalChoice()).thenReturn(Optional.of(ArrivalChoice.PAUSE));
        setPending();
    }

    // Every user, and they cannot postpone it
    @Test
    void theFirstStartAsksForBothChoicesBeforeTheNotices() {
        when(service.getBanListAccepted()).thenReturn(Optional.empty());
        when(service.getArrivalChoice()).thenReturn(Optional.empty());
        setPending(SOFTWARE_NOTICE);

        presentation.onMainWindowShown();
        assertEquals(List.of(EnumSet.of(BAN_LIST, ARRIVAL)), shownWindows);
        assertFalse(isChoicesWindowCancelable);

        when(service.getBanListAccepted()).thenReturn(Optional.of(false));
        when(service.getArrivalChoice()).thenReturn(Optional.of(ArrivalChoice.PAUSE));
        closeWindow();
        assertEquals(List.of(EnumSet.of(BAN_LIST, ARRIVAL), SOFTWARE_NOTICE), shownWindows);
    }

    @Test
    void theStartAsksOnlyForAMissingChoice() {
        when(service.getArrivalChoice()).thenReturn(Optional.empty());
        presentation.onMainWindowShown();
        assertEquals(List.of(EnumSet.of(ARRIVAL)), shownWindows);
    }

    @Test
    void thePreferencesShowAllChoicesAndTheArrivalChoiceOnlyWithoutTheOption() {
        presentation.showAllChoices();
        assertTrue(isChoicesWindowCancelable);
        when(service.isArrivalChoiceSetByOption()).thenReturn(true);
        presentation.showAllChoices();

        assertEquals(List.of(EnumSet.of(BAN_LIST, ARRIVAL), EnumSet.of(BAN_LIST)), shownWindows);
    }

    @Test
    void thePreferencesReplaceAWindowWhichIsStillOpen() {
        setPending(SOFTWARE_NOTICE);
        presentation.askNext();

        presentation.showAllChoices();
        assertEquals(1, discardedWindows);

        // The window with the choices is not the one of the notice, so a newer notice does not replace it
        setPending(TRADE_NOTICE, SOFTWARE_NOTICE);
        presentation.askNext();
        assertEquals(1, discardedWindows);
        closeWindow();
        assertEquals(List.of(SOFTWARE_NOTICE, EnumSet.of(BAN_LIST, ARRIVAL), TRADE_NOTICE), shownWindows);
    }

    @Test
    void thePreferencesOfferToAnswerAgainOnlyIfTheUserHasAnswered() {
        when(service.hasAnswers()).thenReturn(true);
        presentation.showAllChoices();
        assertEquals(List.of(EnumSet.allOf(NoticePresentation.Choice.class)), shownWindows);

        presentation.saveChoices(true, ArrivalChoice.PAUSE, false);
        verify(service, never()).withdrawAnswers();

        presentation.saveChoices(true, ArrivalChoice.PAUSE, true);
        verify(service).withdrawAnswers();
    }

    @Test
    void savesOnlyTheChoicesWhichWereAsked() {
        presentation.saveChoices(false, null, false);
        verify(service).setBanListAccepted(false);
        verify(service, never()).setArrivalChoice(any());

        presentation.saveChoices(null, ArrivalChoice.ACCEPT, false);
        verify(service, never()).setBanListAccepted(true);
        verify(service).setArrivalChoice(ArrivalChoice.ACCEPT);
    }

    @Test
    void informsAboutTheAutomaticAnswersAfterTheQuestions() {
        when(service.getNoticesToInformAbout()).thenReturn(List.of(TRADE_NOTICE, SOFTWARE_NOTICE));
        setPending(SOFTWARE_NOTICE);
        presentation.askNext();
        assertEquals(List.of(), informations);

        setPending();
        closeWindow();
        assertEquals(List.of(TRADE_NOTICE), informations);

        // A change does not replace the information
        presentation.askNext();
        assertEquals(1, informations.size());

        when(service.getNoticesToInformAbout()).thenReturn(List.of());
        closeWindow();
        assertEquals(1, informations.size());
    }

    // Only the newest notice is shown. An older one follows when the user has answered or closed it.
    @Test
    void asksAboutOneNoticeAfterTheOtherTheNewestOneFirst() {
        setPending(TRADE_NOTICE, SOFTWARE_NOTICE);

        presentation.askNext();
        presentation.askNext();
        assertEquals(List.of(TRADE_NOTICE), shownWindows);

        // The service tells the listeners about the answer while the window is still closing
        setPending(SOFTWARE_NOTICE);
        presentation.answer(TRADE_NOTICE, true);
        verify(service).answer(List.of(TRADER), true);
        presentation.askNext();
        assertEquals(List.of(TRADE_NOTICE), shownWindows);

        closeWindow();
        assertEquals(List.of(TRADE_NOTICE, SOFTWARE_NOTICE), shownWindows);
        assertEquals(0, discardedWindows);

        presentation.answer(SOFTWARE_NOTICE, false);
        verify(service).answer(SOFTWARE_NOTICE.entries(), false);
    }

    @Test
    void aNewerNoticeReplacesTheOpenWindow() {
        setPending(SOFTWARE_NOTICE);
        presentation.askNext();

        setPending(TRADE_NOTICE, SOFTWARE_NOTICE);
        presentation.askNext();
        presentation.askNext();
        assertEquals(List.of(SOFTWARE_NOTICE), shownWindows);
        assertEquals(1, discardedWindows);

        closeWindow();
        assertEquals(List.of(SOFTWARE_NOTICE, TRADE_NOTICE), shownWindows);

        // Also if it lifts the notice of the window
        setPending(SOFTWARE_NOTICE);
        presentation.askNext();
        assertEquals(2, discardedWindows);
        closeWindow();
        assertEquals(List.of(SOFTWARE_NOTICE, TRADE_NOTICE, SOFTWARE_NOTICE), shownWindows);
    }

    @Test
    void noNoticeReplacesTheWindowWithTheChoices() {
        when(service.getBanListAccepted()).thenReturn(Optional.empty());
        presentation.askNext();

        setPending(SOFTWARE_NOTICE);
        presentation.askNext();
        assertEquals(List.of(EnumSet.of(BAN_LIST)), shownWindows);
        assertEquals(0, discardedWindows);
    }

    @Test
    void asksAboutAPostponedNoticeOnlyWhenItHasANewEntryOrTheUserOpensTheChoices() {
        setPending(SOFTWARE_NOTICE);
        presentation.askNext();

        presentation.onNoticePostponed(SOFTWARE_NOTICE);
        closeWindow();
        assertEquals(1, shownWindows.size());

        PendingNotice newerNotice = new PendingNotice(NoticeType.SOFTWARE, "newer", 3, SIGNER,
                List.of(TRADE_STOP, DAO_STOP));
        setPending(newerNotice);
        presentation.askNext();
        assertEquals(newerNotice, shownWindows.get(1));

        presentation.onNoticePostponed(newerNotice);
        closeWindow();
        assertEquals(2, shownWindows.size());

        presentation.showAllChoices();
        closeWindow();
        assertEquals(newerNotice, shownWindows.get(3));
        assertEquals(0, discardedWindows);
    }

    // The signers can add an entry again for another reason, see rule 4 of notice-decisions.md
    @Test
    void asksAgainAboutAPostponedEntryWhichTheSignersWithdrawAndAddAgain() {
        setPending(SOFTWARE_NOTICE);
        presentation.askNext();
        presentation.onNoticePostponed(SOFTWARE_NOTICE);
        closeWindow();

        setPending();
        presentation.askNext();
        PendingNotice withEntryAgain = new PendingNotice(NoticeType.SOFTWARE, "again", 3, SIGNER, List.of(TRADE_STOP));
        setPending(withEntryAgain);
        presentation.askNext();

        assertEquals(List.of(SOFTWARE_NOTICE, withEntryAgain), shownWindows);
    }

    // The user has answered every window which they were shown, so no question of theirs is open
    @Test
    void asksAgainAboutAPostponedEntryWhichWaitsAgainAfterItsAnswer() {
        setPending(SOFTWARE_NOTICE);
        presentation.askNext();
        presentation.onNoticePostponed(SOFTWARE_NOTICE);
        closeWindow();
        PendingNotice withOtherEntry = new PendingNotice(NoticeType.SOFTWARE, "other", 3, SIGNER,
                List.of(TRADE_STOP, DAO_STOP));
        setPending(withOtherEntry);
        presentation.askNext();

        presentation.answer(withOtherEntry, false);
        setPending();
        closeWindow();
        PendingNotice afterAnswer = new PendingNotice(NoticeType.SOFTWARE, "after", 4, SIGNER, List.of(TRADE_STOP));
        setPending(afterAnswer);
        presentation.askNext();

        assertEquals(List.of(SOFTWARE_NOTICE, withOtherEntry, afterAnswer), shownWindows);
    }

    // The user can postpone the newest notice and answer an older one
    @Test
    void aPostponedNoticeDoesNotHideAnOlderOne() {
        setPending(TRADE_NOTICE, SOFTWARE_NOTICE);
        presentation.askNext();

        presentation.onNoticePostponed(TRADE_NOTICE);
        closeWindow();
        assertEquals(List.of(TRADE_NOTICE, SOFTWARE_NOTICE), shownWindows);
    }

    @Test
    void asksLaterIfTooManyPopupsAreWaiting() {
        setPending(SOFTWARE_NOTICE);
        QuestionWindow window = mock(QuestionWindow.class);
        when(window.getIsHiddenProperty()).thenReturn(new SimpleBooleanProperty());
        ArgumentCaptor<Runnable> retry = ArgumentCaptor.forClass(Runnable.class);
        try (MockedStatic<UserThread> userThread = mockStatic(UserThread.class)) {
            isWindowOpen = true;
            presentation.show(window);
            userThread.verifyNoInteractions();

            isWindowOpen = false;
            presentation.show(window);
            userThread.verify(() -> UserThread.runAfter(retry.capture(), anyLong()));
        }
        assertEquals(List.of(), shownWindows);

        retry.getValue().run();
        assertEquals(List.of(SOFTWARE_NOTICE), shownWindows);
    }

    private void setPending(PendingNotice... newestFirst) {
        when(service.getPendingNotices()).thenReturn(List.of(newestFirst));
    }

    private void closeWindow() {
        isWindowOpen = false;
        presentation.askNext();
    }
}
