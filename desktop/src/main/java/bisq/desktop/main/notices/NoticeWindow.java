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

import bisq.desktop.components.BisqTextArea;
import bisq.desktop.components.TextFieldWithCopyIcon;
import bisq.desktop.util.FormBuilder;

import bisq.core.locale.Res;
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticeType;
import bisq.core.notice.PendingNotice;
import bisq.core.offer.TradeKind;

import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleGroup;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import javax.annotation.Nullable;

/**
 * Asks the user to accept or reject the pending entries of a notice together. Closing the window leaves them pending.
 * If the choice of the user has answered them already, the window informs about it.
 */
class NoticeWindow extends QuestionWindow {
    private static final int MAX_VISIBLE_LINES = 6;

    private final PendingNotice notice;
    private final List<NoticeEntry> stopsWhichGoOn;
    private final Set<TradeKind> pausedTrades;
    @Nullable
    private final Boolean automaticAnswer;
    private ToggleGroup answer;

    NoticeWindow(PendingNotice notice,
                 List<NoticeEntry> stopsWhichGoOn,
                 Set<TradeKind> pausedTrades,
                 Consumer<Boolean> answerHandler) {
        this.notice = notice;
        this.stopsWhichGoOn = stopsWhichGoOn;
        this.pausedTrades = pausedTrades;
        this.automaticAnswer = null;

        type = Type.Warning;
        headLine(NoticeTexts.getHeadline(notice.type()));
        actionButtonText(Res.get("shared.save"));
        closeButtonText(Res.get("notice.decideLater"));
        onAction(() -> answerHandler.accept((Boolean) getSelected(answer)));
    }

    /**
     * @param automaticAnswer whether the choice of the user has accepted or rejected the entries
     */
    NoticeWindow(PendingNotice notice, List<NoticeEntry> stopsWhichGoOn, boolean automaticAnswer) {
        this.notice = notice;
        this.stopsWhichGoOn = automaticAnswer ? List.of() : stopsWhichGoOn;
        this.pausedTrades = Set.of();
        this.automaticAnswer = automaticAnswer;

        type = Type.Information;
        headLine(NoticeTexts.getHeadline(notice.type()));
        closeButtonText(Res.get("shared.ok"));
    }

    @Override
    protected void addContent() {
        addText(NoticeTexts.getDescription(notice.type(), notice.entries(), stopsWhichGoOn,
                automaticAnswer != null));
        if (notice.type() == NoticeType.NODE) {
            addAddresses();
            NoticeTexts.getRestartHint(notice.entries(), automaticAnswer).ifPresent(this::addText);
        }
        addSigner();
        if (automaticAnswer != null) {
            addText(Res.get(automaticAnswer ? "notice.acceptedAutomatically" : "notice.rejectedAutomatically"));
        } else {
            addText(NoticeTexts.getEffectUntilAnswered(pausedTrades));
            answer = addQuestion(null,
                    new Answer(true, Res.get("notice.accept")),
                    Answer.withReducedSupport(false, Res.get("notice.reject")));
        }
    }

    private void addAddresses() {
        String addresses = NoticeTexts.getAddresses(notice.entries());
        TextArea textArea = new BisqTextArea();
        textArea.setEditable(false);
        textArea.setText(addresses);
        textArea.setPrefRowCount((int) Math.min(addresses.lines().count(), MAX_VISIBLE_LINES));
        addParagraph(FormBuilder.getTopLabelWithVBox(Res.get("notice.node.addresses"), textArea).second);
    }

    private void addSigner() {
        TextFieldWithCopyIcon textField = new TextFieldWithCopyIcon();
        textField.setText(notice.signer().getId());
        addParagraph(FormBuilder.getTopLabelWithVBox(NoticeTexts.getSigned(notice), textField).second);
    }
}
