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

import bisq.core.securityadvisory.SecurityAdvisorySigner;

import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import javafx.geometry.Pos;

import javax.annotation.Nullable;

/**
 * A text which names a signing key. The fingerprint has a line of its own, so that no window breaks it, and the button
 * which copies it is centered with that line.
 */
class SignerText extends VBox {
    private final Label text = new Label();
    private final Label fingerprint = new Label();
    private final HBox signerLine;
    @Nullable
    private SecurityAdvisorySigner signer;

    SignerText() {
        text.setWrapText(true);
        // A window which gets less height than it needs must not cut a line
        text.setMinHeight(Region.USE_PREF_SIZE);
        fingerprint.setMinSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        signerLine = new HBox(6, fingerprint, FingerprintCopy.button(() -> signer));
        signerLine.setAlignment(Pos.CENTER_LEFT);
        setMinHeight(Region.USE_PREF_SIZE);
        getChildren().addAll(text, signerLine);
        set("", null);
    }

    SignerText(String text, SecurityAdvisorySigner signer) {
        this();
        set(text, signer);
    }

    /**
     * @param text   takes no space if it is empty
     * @param signer the key which follows the text, or null if the text names none
     */
    void set(String text, @Nullable SecurityAdvisorySigner signer) {
        this.signer = signer;
        this.text.setText(text);
        fingerprint.setText(signer == null ? "" : SecurityAdvisoryTexts.getFingerprint(signer));
        signerLine.setVisible(signer != null);
        signerLine.setManaged(signer != null);
        setManaged(!text.isEmpty());
    }
}
