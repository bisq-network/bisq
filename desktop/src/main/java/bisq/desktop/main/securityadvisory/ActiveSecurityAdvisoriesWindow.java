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

import bisq.desktop.components.AutoTooltipButton;

import bisq.core.locale.Res;
import bisq.core.securityadvisory.SecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryDecisionService;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.securityadvisory.SecurityAdvisorySigner;
import bisq.core.securityadvisory.SecurityAdvisoryType;

import bisq.network.p2p.P2PService;

import com.google.inject.Inject;

import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

import javafx.beans.value.ChangeListener;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Shows the security advisories which the node holds and whether it follows them, see
 * docs/specifications/application/security-advisory-decisions.md.
 */
public class ActiveSecurityAdvisoriesWindow extends ScrollingWindow<ActiveSecurityAdvisoriesWindow> {
    private final SecurityAdvisoryService securityAdvisoryService;
    private final SecurityAdvisoryDecisionService securityAdvisoryDecisionService;
    private final P2PService p2PService;
    private final VBox securityAdvisoriesBox = new VBox(30);
    private final Runnable decisionListener = this::showSecurityAdvisories;
    // The initial data can contain no security advisory, then the decision service tells about no change
    private final ChangeListener<Boolean> initialDataListener = (observable, oldValue, newValue) -> showSecurityAdvisories();

    @Inject
    public ActiveSecurityAdvisoriesWindow(SecurityAdvisoryService securityAdvisoryService,
                                          SecurityAdvisoryDecisionService securityAdvisoryDecisionService,
                                          P2PService p2PService) {
        this.securityAdvisoryService = securityAdvisoryService;
        this.securityAdvisoryDecisionService = securityAdvisoryDecisionService;
        this.p2PService = p2PService;
        type = Type.Information;
    }

    @Override
    public void show() {
        width = 800;
        headLine = Res.get("notice.active.headline");
        super.show();
    }

    @Override
    protected void addContent() {
        closeButton = new AutoTooltipButton(Res.get("shared.close"));
        closeButton.setOnAction(event -> doClose());
        content.setSpacing(30);
        content.getChildren().addAll(securityAdvisoriesBox, closeButton);

        // Also tells about security advisories which arrive
        securityAdvisoryDecisionService.addListener(decisionListener);
        p2PService.initialDataReceivedProperty().addListener(initialDataListener);
        showSecurityAdvisories();
    }

    @Override
    protected void cleanup() {
        super.cleanup();

        securityAdvisoryDecisionService.removeListener(decisionListener);
        p2PService.initialDataReceivedProperty().removeListener(initialDataListener);
    }

    private void showSecurityAdvisories() {
        // One without fields only withdraws the one before
        List<SecurityAdvisory> securityAdvisories = Arrays.stream(SecurityAdvisoryType.values())
                .map(securityAdvisoryService::getSecurityAdvisory)
                .flatMap(Optional::stream)
                .filter(securityAdvisory -> SecurityAdvisoryFields.hasFields(securityAdvisory.getContent()))
                .sorted(Comparator.comparingLong(SecurityAdvisory::getDate).reversed())
                .toList();

        securityAdvisoriesBox.getChildren().setAll(securityAdvisories.stream().map(this::createBox).toList());
        if (securityAdvisories.isEmpty()) {
            securityAdvisoriesBox.getChildren().add(createLabel(Res.get("notice.active.none")));
        }
        if (!securityAdvisoryService.hasInitialData()) {
            securityAdvisoriesBox.getChildren().add(createLabel(Res.get("notice.active.noInitialData")));
        }
    }

    private VBox createBox(SecurityAdvisory securityAdvisory) {
        SecurityAdvisoryType type = securityAdvisory.getType();
        SecurityAdvisorySigner signer = securityAdvisoryService.getSigner(type).orElseThrow();
        Label headline = createLabel(SecurityAdvisoryTexts.getHeadline(type));
        headline.getStyleClass().add("bold-text");
        Label signed = createLabel(SecurityAdvisoryTexts.getSigned(securityAdvisory.getDate(), signer));
        FingerprintCopy.attach(signed, signer);

        VBox box = new VBox(10, headline, createLabel(SecurityAdvisoryTexts.getFields(securityAdvisory.getContent())));
        if (type == SecurityAdvisoryType.NODE) {
            box.getChildren().add(SecurityAdvisoryWindow.createAddresses(securityAdvisory.getContent().getEntries()));
        }
        SecurityAdvisoryTexts.getDecision(securityAdvisory.getContent().getEntries(), securityAdvisoryDecisionService)
                .ifPresent(decision -> box.getChildren().add(createLabel(decision)));
        box.getChildren().add(signed);
        return box;
    }
}
