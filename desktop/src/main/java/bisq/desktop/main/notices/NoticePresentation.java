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

import bisq.desktop.Navigation;
import bisq.desktop.common.view.View;
import bisq.desktop.common.view.ViewPath;
import bisq.desktop.main.offer.bisq_v1.createoffer.CreateOfferView;
import bisq.desktop.main.overlays.popups.PopupManager;
import bisq.desktop.main.portfolio.cloneoffer.CloneOfferView;
import bisq.desktop.main.portfolio.duplicateoffer.DuplicateOfferView;

import bisq.core.notice.ArrivalChoice;
import bisq.core.notice.NoticeDecisionService;
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.PendingNotice;
import bisq.core.offer.OpenOfferManager;

import bisq.common.UserThread;
import bisq.common.app.DevEnv;

import javax.inject.Inject;
import javax.inject.Singleton;

import com.google.common.annotations.VisibleForTesting;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import javax.annotation.Nullable;

/**
 * Asks the user for the choices about notices and for the answers to notices, one window after the other. See
 * docs/specifications/application/notice-decisions.md.
 */
@Singleton
public class NoticePresentation {
    enum Choice {
        BAN_LIST,
        ARRIVAL,
        // Whether the user wants to answer the current notices again
        ANSWERS
    }

    private static final long RETRY_DELAY_SEC = 10;
    // The user starts to create an offer in these views
    private static final Set<Class<? extends View>> NEW_OFFER_VIEWS = Set.of(CreateOfferView.class,
            DuplicateOfferView.class,
            CloneOfferView.class);

    private final NoticeDecisionService noticeDecisionService;
    private final OpenOfferManager openOfferManager;
    private final Navigation navigation;
    // Asked again after a restart, when the notice has a new entry, when an entry waits again after it was answered
    // or withdrawn, or when the user opens the choices
    private final Set<NoticeEntry> postponedEntries = new HashSet<>();
    private boolean choicesPostponed;
    @Nullable
    private QuestionWindow openWindow;
    // The notice of the open window, until the user has answered or closed it
    @Nullable
    private PendingNotice shownNotice;

    @Inject
    public NoticePresentation(NoticeDecisionService noticeDecisionService,
                              OpenOfferManager openOfferManager,
                              Navigation navigation) {
        this.noticeDecisionService = noticeDecisionService;
        this.openOfferManager = openOfferManager;
        this.navigation = navigation;
    }

    public void onMainWindowShown() {
        noticeDecisionService.addListener(this::askNext);
        navigation.addListener((path, data) -> {
            if (isNewOfferView(path)) {
                askArrivalChoice();
            }
        });
        askNext();
    }

    // From the preferences
    public void showAllChoices() {
        postponedEntries.clear();
        choicesPostponed = false;
        Set<Choice> choices = EnumSet.of(Choice.BAN_LIST);
        if (!noticeDecisionService.isArrivalChoiceSetByOption()) {
            choices.add(Choice.ARRIVAL);
        }
        if (noticeDecisionService.hasAnswers()) {
            choices.add(Choice.ANSWERS);
        }
        // A window can still wait for another popup to close
        if (isWindowOpen()) {
            shownNotice = null;
            discardWindow();
        }
        showChoices(choices);
    }

    @VisibleForTesting
    void askNext() {
        Optional<PendingNotice> nextNotice = getNextNotice();
        if (isWindowOpen()) {
            if (shownNotice != null && !nextNotice.equals(Optional.of(shownNotice))) {
                // A newer notice has arrived. Its window follows when this one is closed.
                shownNotice = null;
                discardWindow();
            }
            return;
        }
        shownNotice = null;
        Set<Choice> missingChoices = getMissingChoices();
        if (!choicesPostponed && !missingChoices.isEmpty() && !DevEnv.isIgnorePopupsInDevMode()) {
            showChoices(missingChoices);
            return;
        }
        if (nextNotice.isPresent()) {
            shownNotice = nextNotice.get();
            showNotice(shownNotice);
            return;
        }
        noticeDecisionService.getNoticesToInformAbout().stream().findFirst().ifPresent(this::showInformation);
    }

    // The newest one
    private Optional<PendingNotice> getNextNotice() {
        List<PendingNotice> pendingNotices = noticeDecisionService.getPendingNotices();
        // An entry which waits no more, as the user has answered it or the signers have withdrawn it, is asked when
        // it waits again
        postponedEntries.retainAll(pendingNotices.stream()
                .flatMap(notice -> notice.entries().stream())
                .collect(Collectors.toSet()));
        return pendingNotices.stream()
                .filter(notice -> !postponedEntries.containsAll(notice.entries()))
                .findFirst();
    }

    private static boolean isNewOfferView(@Nullable ViewPath path) {
        return path != null && path.tip() != null && NEW_OFFER_VIEWS.contains(path.tip());
    }

    // The arrival choice matters only for open offers, so without them it is asked before the first offer. The start can
    // restore a view for a new offer before the main window is shown.
    @VisibleForTesting
    Set<Choice> getMissingChoices() {
        Set<Choice> choices = EnumSet.noneOf(Choice.class);
        if (noticeDecisionService.getBanListAccepted().isEmpty()) {
            choices.add(Choice.BAN_LIST);
        }
        if (noticeDecisionService.getArrivalChoice().isEmpty() &&
                (!openOfferManager.getObservableList().isEmpty() || isNewOfferView(navigation.getCurrentPath()))) {
            choices.add(Choice.ARRIVAL);
        }
        return choices;
    }

    @VisibleForTesting
    void askArrivalChoice() {
        // The user can open several views for a new offer before they answer
        if (!isWindowOpen() && noticeDecisionService.getArrivalChoice().isEmpty() && !DevEnv.isIgnorePopupsInDevMode()) {
            showChoices(EnumSet.of(Choice.ARRIVAL));
        }
    }

    @VisibleForTesting
    boolean isWindowOpen() {
        return openWindow != null && PopupManager.isDisplayedOrQueued(openWindow);
    }

    @VisibleForTesting
    void showChoices(Set<Choice> choices) {
        NoticeChoicesWindow window = new NoticeChoicesWindow(choices, noticeDecisionService, this::saveChoices);
        window.onClose(this::onChoicesPostponed);
        show(window);
    }

    @VisibleForTesting
    void onChoicesPostponed() {
        choicesPostponed = true;
    }

    @VisibleForTesting
    void saveChoices(@Nullable Boolean banListAccepted,
                     @Nullable ArrivalChoice arrivalChoice,
                     boolean askAgain) {
        if (banListAccepted != null) {
            noticeDecisionService.setBanListAccepted(banListAccepted);
        }
        if (arrivalChoice != null) {
            noticeDecisionService.setArrivalChoice(arrivalChoice);
        }
        if (askAgain) {
            noticeDecisionService.withdrawAnswers();
        }
    }

    @VisibleForTesting
    void showNotice(PendingNotice notice) {
        NoticeWindow window = new NoticeWindow(notice,
                noticeDecisionService.getStopsWhichGoOn(notice.entries()),
                noticeDecisionService.isNewTradePaused(),
                accepted -> answer(notice, accepted));
        window.onClose(() -> onNoticePostponed(notice));
        show(window);
    }

    // A notice which arrives meanwhile follows, so a newer one does not replace this window
    @VisibleForTesting
    void showInformation(PendingNotice notice) {
        NoticeWindow window = new NoticeWindow(notice,
                noticeDecisionService.getStopsWhichGoOn(notice.entries()),
                noticeDecisionService.getArrivalChoice().orElseThrow() == ArrivalChoice.ACCEPT);
        window.onClose(() -> noticeDecisionService.onInformed(notice.entries()));
        show(window);
    }

    @VisibleForTesting
    void answer(PendingNotice notice, boolean accepted) {
        shownNotice = null;
        noticeDecisionService.answer(notice.entries(), accepted);
    }

    @VisibleForTesting
    void onNoticePostponed(PendingNotice notice) {
        shownNotice = null;
        postponedEntries.addAll(notice.entries());
    }

    @VisibleForTesting
    void discardWindow() {
        openWindow.discard();
    }

    @VisibleForTesting
    void show(QuestionWindow window) {
        openWindow = window;
        window.getIsHiddenProperty().addListener((observable, oldValue, newValue) -> askNext());
        window.show();
        if (!isWindowOpen()) {
            // Too many other popups are waiting
            UserThread.runAfter(this::askNext, RETRY_DELAY_SEC);
        }
    }
}
