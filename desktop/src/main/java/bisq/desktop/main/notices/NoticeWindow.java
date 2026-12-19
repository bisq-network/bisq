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

import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleGroup;

import java.util.List;
import java.util.function.Consumer;

/**
 * Asks the user to accept or reject the pending entries of a notice together. Closing the window leaves them pending.
 */
class NoticeWindow extends QuestionWindow {
    private static final int MAX_VISIBLE_LINES = 6;

    private final PendingNotice notice;
    private final List<NoticeEntry> stopsWhichGoOn;
    private final boolean isNewTradePaused;
    private ToggleGroup answer;

    NoticeWindow(PendingNotice notice,
                 List<NoticeEntry> stopsWhichGoOn,
                 boolean isNewTradePaused,
                 Consumer<Boolean> answerHandler) {
        this.notice = notice;
        this.stopsWhichGoOn = stopsWhichGoOn;
        this.isNewTradePaused = isNewTradePaused;

        type = Type.Warning;
        headLine(NoticeTexts.getHeadline(notice.type()));
        actionButtonText(Res.get("shared.save"));
        closeButtonText(Res.get("notice.decideLater"));
        onAction(() -> answerHandler.accept(isFirstSelected(answer)));
    }

    @Override
    protected void addContent() {
        addText(NoticeTexts.getDescription(notice.type(), notice.entries(), stopsWhichGoOn));
        if (notice.type() == NoticeType.NODE) {
            addAddresses();
        }
        addSigner();
        addText(NoticeTexts.getEffectUntilAnswered(isNewTradePaused));
        answer = addQuestion(Res.get("notice.accept"), Res.get("notice.reject"), null);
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
