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

import bisq.desktop.app.BisqApp;
import bisq.desktop.components.AutoTooltipCheckBox;

import bisq.core.locale.Res;
import bisq.core.securityadvisory.ArrivalChoice;
import bisq.core.securityadvisory.SecurityAdvisoryDecisionService;

import javafx.scene.control.CheckBox;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.KeyEvent;

import java.util.List;
import java.util.Set;

import javax.annotation.Nullable;

/**
 * Asks for the choices which the user makes in advance, see docs/specifications/application/security-advisory-decisions.md.
 */
class SecurityAdvisoryChoicesWindow extends QuestionWindow {
    interface SaveHandler {
        void save(@Nullable Boolean banListAccepted,
                  @Nullable ArrivalChoice arrivalChoice,
                  boolean askAgain);
    }

    private final Set<SecurityAdvisoryPresentation.Choice> choices;
    private final SecurityAdvisoryDecisionService securityAdvisoryDecisionService;
    private final boolean isCancelable;
    @Nullable
    private ToggleGroup banList, arrival;
    @Nullable
    private CheckBox askAgain;

    SecurityAdvisoryChoicesWindow(Set<SecurityAdvisoryPresentation.Choice> choices,
                        SecurityAdvisoryDecisionService securityAdvisoryDecisionService,
                        boolean isCancelable,
                        SaveHandler saveHandler) {
        this.choices = choices;
        this.securityAdvisoryDecisionService = securityAdvisoryDecisionService;
        this.isCancelable = isCancelable;

        type = Type.Attention;
        headLine(Res.get("notice.choices.headline"));
        actionButtonText(Res.get("shared.save"));
        if (isCancelable) {
            closeButtonText(Res.get("shared.cancel"));
        } else {
            // The window blocks the main window, so the user could not stop the application otherwise
            closeButtonText(Res.get("shared.shutDown"));
            onClose(() -> BisqApp.getShutDownHandler().run());
        }
        onAction(() -> saveHandler.save(banList == null ? null : (Boolean) getSelected(banList),
                arrival == null ? null : (ArrivalChoice) getSelected(arrival),
                askAgain != null && askAgain.isSelected()));
    }

    // The escape key must not shut down the application
    @Override
    void onKeyPressed(KeyEvent event) {
        if (isCancelable) {
            super.onKeyPressed(event);
        }
    }

    @Override
    protected void addContent() {
        addText(Res.get("notice.choices.info"));
        if (choices.contains(SecurityAdvisoryPresentation.Choice.BAN_LIST)) {
            addText(Res.get("notice.choices.banList"));
            banList = addQuestion(securityAdvisoryDecisionService.getBanListAccepted().orElse(null),
                    getBanListAnswers());
        }
        if (choices.contains(SecurityAdvisoryPresentation.Choice.ARRIVAL)) {
            addText(Res.get("notice.choices.arrival"));
            arrival = addQuestion(securityAdvisoryDecisionService.getArrivalChoice().orElse(null),
                    getArrivalAnswers());
        } else if (securityAdvisoryDecisionService.isArrivalChoiceSetByOption()) {
            addText(Res.get("notice.choices.arrivalSetByOption"));
        }
        if (choices.contains(SecurityAdvisoryPresentation.Choice.ANSWERS)) {
            askAgain = new AutoTooltipCheckBox(Res.get("notice.choices.askAgain"));
            addParagraph(askAgain);
        }
    }

    // The node stores the value of the selected answer, so the text of an answer must say what its value does
    static List<Answer> getBanListAnswers() {
        return List.of(new Answer(true, Res.get("notice.choices.banList.accept")),
                Answer.withReducedSupport(false, Res.get("notice.choices.banList.reject")));
    }

    static List<Answer> getArrivalAnswers() {
        return List.of(new Answer(ArrivalChoice.PAUSE, Res.get("notice.choices.arrival.pause")),
                new Answer(ArrivalChoice.ACCEPT, Res.get("notice.choices.arrival.accept"),
                        Res.get("notice.choices.arrival.accept.halt"), false),
                Answer.withReducedSupport(ArrivalChoice.REJECT, Res.get("notice.choices.arrival.reject")));
    }
}
