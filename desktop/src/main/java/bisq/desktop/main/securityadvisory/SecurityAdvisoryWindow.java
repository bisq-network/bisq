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

import bisq.desktop.components.BisqTextArea;
import bisq.desktop.util.FormBuilder;

import bisq.core.locale.Res;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.PendingSecurityAdvisory;
import bisq.core.offer.TradeKind;

import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.Region;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import javax.annotation.Nullable;

/**
 * Asks the user to accept or reject the pending entries of a security advisory together. Closing the window leaves them pending.
 * If the choice of the user has answered them already, the window informs about it.
 */
class SecurityAdvisoryWindow extends QuestionWindow {
    private static final int MAX_VISIBLE_LINES = 6;

    private final PendingSecurityAdvisory securityAdvisory;
    private final List<SecurityAdvisoryEntry> stopsWhichGoOn;
    private final Set<TradeKind> pausedTrades;
    @Nullable
    private final Boolean automaticAnswer;
    private ToggleGroup answer;

    SecurityAdvisoryWindow(PendingSecurityAdvisory securityAdvisory,
                 List<SecurityAdvisoryEntry> stopsWhichGoOn,
                 Set<TradeKind> pausedTrades,
                 Consumer<Boolean> answerHandler) {
        this.securityAdvisory = securityAdvisory;
        this.stopsWhichGoOn = stopsWhichGoOn;
        this.pausedTrades = pausedTrades;
        this.automaticAnswer = null;

        type = Type.Warning;
        headLine(SecurityAdvisoryTexts.getHeadline(securityAdvisory.type()));
        actionButtonText(Res.get("shared.save"));
        closeButtonText(Res.get("notice.decideLater"));
        onAction(() -> answerHandler.accept((Boolean) getSelected(answer)));
    }

    /**
     * @param automaticAnswer whether the choice of the user has accepted or rejected the entries
     */
    SecurityAdvisoryWindow(PendingSecurityAdvisory securityAdvisory, List<SecurityAdvisoryEntry> stopsWhichGoOn, boolean automaticAnswer) {
        this.securityAdvisory = securityAdvisory;
        this.stopsWhichGoOn = automaticAnswer ? List.of() : stopsWhichGoOn;
        this.pausedTrades = Set.of();
        this.automaticAnswer = automaticAnswer;

        type = Type.Information;
        headLine(SecurityAdvisoryTexts.getHeadline(securityAdvisory.type()));
        closeButtonText(Res.get("shared.ok"));
    }

    @Override
    protected void addContent() {
        addText(SecurityAdvisoryTexts.getDescription(securityAdvisory.type(), securityAdvisory.entries(), stopsWhichGoOn,
                automaticAnswer != null));
        if (securityAdvisory.type() == SecurityAdvisoryType.NODE) {
            addAddresses();
            SecurityAdvisoryTexts.getRestartHint(securityAdvisory.entries(), automaticAnswer).ifPresent(this::addText);
        }
        addSigner();
        if (automaticAnswer != null) {
            addText(Res.get(automaticAnswer ? "notice.acceptedAutomatically" : "notice.rejectedAutomatically"));
        } else {
            addText(SecurityAdvisoryTexts.getEffectUntilAnswered(pausedTrades));
            answer = addQuestion(null, getAnswers());
        }
    }

    // The node records the value of the selected answer, so the text of an answer must say what its value does
    static List<Answer> getAnswers() {
        return List.of(new Answer(true, Res.get("notice.accept")),
                Answer.withReducedSupport(false, Res.get("notice.reject")));
    }

    private void addAddresses() {
        addParagraph(createAddresses(securityAdvisory.entries()));
    }

    static Region createAddresses(List<SecurityAdvisoryEntry> nodes) {
        String addresses = SecurityAdvisoryTexts.getAddresses(nodes);
        TextArea textArea = new BisqTextArea();
        textArea.setEditable(false);
        textArea.setText(addresses);
        textArea.setPrefRowCount((int) Math.min(addresses.lines().count(), MAX_VISIBLE_LINES));
        return FormBuilder.getTopLabelWithVBox(Res.get("notice.node.addresses"), textArea).second;
    }

    // As every text of the window, so that a window which gets less height than it needs does not cut the line with the
    // fingerprint
    private void addSigner() {
        FingerprintCopy.attach(addText(SecurityAdvisoryTexts.getSigned(securityAdvisory)), securityAdvisory.signer());
    }
}
