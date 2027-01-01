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

import bisq.desktop.main.overlays.popups.PopupManager;

import bisq.core.securityadvisory.ArrivalChoice;
import bisq.core.securityadvisory.SecurityAdvisoryDecisionService;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.PendingSecurityAdvisory;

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
 * Asks the user for the choices about security advisories and for the answers to security advisories, one window after the other. See
 * docs/specifications/application/security-advisory-decisions.md.
 */
@Singleton
public class SecurityAdvisoryPresentation {
    enum Choice {
        BAN_LIST,
        ARRIVAL,
        // Whether the user wants to answer the current security advisories again
        ANSWERS
    }

    private static final long RETRY_DELAY_SEC = 10;

    private final SecurityAdvisoryDecisionService securityAdvisoryDecisionService;
    // Asked again after a restart, when the security advisory has a new entry, when an entry waits again after it was answered
    // or withdrawn, or when the user opens the choices
    private final Set<SecurityAdvisoryEntry> postponedEntries = new HashSet<>();
    @Nullable
    private QuestionWindow openWindow;
    // The security advisory of the open window, until the user has answered or closed it
    @Nullable
    private PendingSecurityAdvisory shownSecurityAdvisory;

    @Inject
    public SecurityAdvisoryPresentation(SecurityAdvisoryDecisionService securityAdvisoryDecisionService) {
        this.securityAdvisoryDecisionService = securityAdvisoryDecisionService;
    }

    public void onMainWindowShown() {
        securityAdvisoryDecisionService.addListener(this::askNext);
        askNext();
    }

    // From the preferences
    public void showAllChoices() {
        postponedEntries.clear();
        Set<Choice> choices = EnumSet.of(Choice.BAN_LIST);
        if (!securityAdvisoryDecisionService.isArrivalChoiceSetByOption()) {
            choices.add(Choice.ARRIVAL);
        }
        if (securityAdvisoryDecisionService.hasAnswers()) {
            choices.add(Choice.ANSWERS);
        }
        // A window can still wait for another popup to close
        if (isWindowOpen()) {
            shownSecurityAdvisory = null;
            discardWindow();
        }
        showChoices(choices, true);
    }

    @VisibleForTesting
    void askNext() {
        Optional<PendingSecurityAdvisory> nextSecurityAdvisory = getNextSecurityAdvisory();
        if (isWindowOpen()) {
            if (shownSecurityAdvisory != null && !nextSecurityAdvisory.equals(Optional.of(shownSecurityAdvisory))) {
                // A newer security advisory has arrived. Its window follows when this one is closed.
                shownSecurityAdvisory = null;
                discardWindow();
            }
            return;
        }
        shownSecurityAdvisory = null;
        Set<Choice> missingChoices = getMissingChoices();
        if (!missingChoices.isEmpty() && !DevEnv.isIgnorePopupsInDevMode()) {
            showChoices(missingChoices, false);
            return;
        }
        if (nextSecurityAdvisory.isPresent()) {
            shownSecurityAdvisory = nextSecurityAdvisory.get();
            showSecurityAdvisory(shownSecurityAdvisory);
            return;
        }
        securityAdvisoryDecisionService.getSecurityAdvisoriesToInformAbout().stream().findFirst().ifPresent(this::showInformation);
    }

    // The newest one
    private Optional<PendingSecurityAdvisory> getNextSecurityAdvisory() {
        List<PendingSecurityAdvisory> pendingSecurityAdvisories = securityAdvisoryDecisionService.getPendingSecurityAdvisories();
        // An entry which waits no more, as the user has answered it or the signers have withdrawn it, is asked when
        // it waits again
        postponedEntries.retainAll(pendingSecurityAdvisories.stream()
                .flatMap(securityAdvisory -> securityAdvisory.entries().stream())
                .collect(Collectors.toSet()));
        return pendingSecurityAdvisories.stream()
                .filter(securityAdvisory -> !postponedEntries.containsAll(securityAdvisory.entries()))
                .findFirst();
    }

    // The start asks for them. The option of the operator replaces the arrival choice.
    @VisibleForTesting
    Set<Choice> getMissingChoices() {
        Set<Choice> choices = EnumSet.noneOf(Choice.class);
        if (securityAdvisoryDecisionService.getBanListAccepted().isEmpty()) {
            choices.add(Choice.BAN_LIST);
        }
        if (securityAdvisoryDecisionService.getArrivalChoice().isEmpty()) {
            choices.add(Choice.ARRIVAL);
        }
        return choices;
    }

    @VisibleForTesting
    boolean isWindowOpen() {
        return openWindow != null && PopupManager.isDisplayedOrQueued(openWindow);
    }

    @VisibleForTesting
    void showChoices(Set<Choice> choices, boolean isCancelable) {
        show(new SecurityAdvisoryChoicesWindow(choices, securityAdvisoryDecisionService, isCancelable, this::saveChoices));
    }

    @VisibleForTesting
    void saveChoices(@Nullable Boolean banListAccepted,
                     @Nullable ArrivalChoice arrivalChoice,
                     boolean askAgain) {
        securityAdvisoryDecisionService.updateChoices(banListAccepted, arrivalChoice, askAgain);
    }

    @VisibleForTesting
    void showSecurityAdvisory(PendingSecurityAdvisory securityAdvisory) {
        SecurityAdvisoryWindow window = new SecurityAdvisoryWindow(securityAdvisory,
                securityAdvisoryDecisionService.getStopsWhichGoOn(securityAdvisory.entries()),
                securityAdvisoryDecisionService.getPausedTrades(securityAdvisory.entries()),
                accepted -> answer(securityAdvisory, accepted));
        window.onClose(() -> onSecurityAdvisoryPostponed(securityAdvisory));
        show(window);
    }

    // A security advisory which arrives meanwhile follows, so a newer one does not replace this window
    @VisibleForTesting
    void showInformation(PendingSecurityAdvisory securityAdvisory) {
        SecurityAdvisoryWindow window = new SecurityAdvisoryWindow(securityAdvisory,
                securityAdvisoryDecisionService.getStopsWhichGoOn(securityAdvisory.entries()),
                securityAdvisoryDecisionService.getArrivalChoice().orElseThrow() == ArrivalChoice.ACCEPT);
        securityAdvisoryDecisionService.onInformationOpened(securityAdvisory);
        window.onClose(securityAdvisoryDecisionService::onInformationClosed);
        show(window);
    }

    @VisibleForTesting
    void answer(PendingSecurityAdvisory securityAdvisory, boolean accepted) {
        shownSecurityAdvisory = null;
        securityAdvisoryDecisionService.answer(securityAdvisory, accepted);
    }

    @VisibleForTesting
    void onSecurityAdvisoryPostponed(PendingSecurityAdvisory securityAdvisory) {
        shownSecurityAdvisory = null;
        postponedEntries.addAll(securityAdvisory.entries());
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
