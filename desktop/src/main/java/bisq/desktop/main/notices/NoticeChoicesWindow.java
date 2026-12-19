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

import bisq.desktop.components.AutoTooltipCheckBox;

import bisq.core.locale.Res;
import bisq.core.notice.AwayChoice;
import bisq.core.notice.NoticeDecisionService;

import javafx.scene.control.CheckBox;
import javafx.scene.control.ToggleGroup;

import java.util.Set;

import javax.annotation.Nullable;

/**
 * Asks for the choices which the user makes in advance, see docs/specifications/application/notice-decisions.md.
 */
class NoticeChoicesWindow extends QuestionWindow {
    interface SaveHandler {
        void save(@Nullable Boolean banListAccepted,
                  @Nullable Boolean haltAccepted,
                  @Nullable AwayChoice awayChoice,
                  boolean askAgain);
    }

    private final Set<NoticePresentation.Choice> choices;
    private final NoticeDecisionService noticeDecisionService;
    @Nullable
    private ToggleGroup banList, halt, away;
    @Nullable
    private CheckBox askAgain;

    NoticeChoicesWindow(Set<NoticePresentation.Choice> choices,
                        NoticeDecisionService noticeDecisionService,
                        SaveHandler saveHandler) {
        this.choices = choices;
        this.noticeDecisionService = noticeDecisionService;

        type = Type.Attention;
        headLine(Res.get("notice.choices.headline"));
        actionButtonText(Res.get("shared.save"));
        closeButtonText(Res.get(isEveryChoiceMade() ? "shared.cancel" : "notice.decideLater"));
        onAction(() -> saveHandler.save(isAccepted(banList),
                isAccepted(halt),
                away == null ? null : isFirstSelected(away) ? AwayChoice.PAUSE : AwayChoice.CARRY_ON,
                askAgain != null && askAgain.isSelected()));
    }

    @Override
    protected void addContent() {
        addText(Res.get("notice.choices.info"));
        if (choices.contains(NoticePresentation.Choice.BAN_LIST)) {
            addText(Res.get("notice.choices.banList"));
            banList = addQuestion(Res.get("notice.choices.banList.accept"),
                    Res.get("notice.choices.banList.reject"),
                    noticeDecisionService.getBanListAccepted().orElse(null));
        }
        if (choices.contains(NoticePresentation.Choice.HALT)) {
            addText(Res.get("notice.choices.halt"));
            halt = addQuestion(Res.get("notice.choices.halt.accept"),
                    Res.get("notice.choices.halt.reject"),
                    noticeDecisionService.getHaltAccepted().orElse(null));
        }
        if (choices.contains(NoticePresentation.Choice.AWAY)) {
            addText(Res.get("notice.choices.away"));
            away = addQuestion(Res.get("notice.choices.away.pause"),
                    Res.get("notice.choices.away.carryOn"),
                    noticeDecisionService.getAwayChoice().map(choice -> choice == AwayChoice.PAUSE).orElse(null));
        } else if (noticeDecisionService.isAwayChoiceSetByOption()) {
            addText(Res.get("notice.choices.awaySetByOption"));
        }
        if (choices.contains(NoticePresentation.Choice.ANSWERS)) {
            askAgain = new AutoTooltipCheckBox(Res.get("notice.choices.askAgain"));
            addParagraph(askAgain);
        }
    }

    private boolean isEveryChoiceMade() {
        return noticeDecisionService.getBanListAccepted().isPresent() &&
                noticeDecisionService.getHaltAccepted().isPresent() &&
                (!choices.contains(NoticePresentation.Choice.AWAY) || noticeDecisionService.getAwayChoice().isPresent());
    }

    @Nullable
    private static Boolean isAccepted(@Nullable ToggleGroup group) {
        return group == null ? null : isFirstSelected(group);
    }
}
