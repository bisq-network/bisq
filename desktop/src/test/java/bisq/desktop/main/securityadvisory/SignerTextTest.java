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

import bisq.core.locale.Res;
import bisq.core.securityadvisory.SecurityAdvisorySigner;
import bisq.core.securityadvisory.SecurityAdvisorySigners;
import bisq.core.securityadvisory.SecurityAdvisoryType;

import bisq.common.config.Config;
import bisq.common.util.Utilities;

import javafx.application.Platform;

import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;

import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.Mockito.mockStatic;

class SignerTextTest {
    // JavaFX puts the nodes on whole pixels
    static final double MAX_DISTANCE = 1;
    private static final List<SecurityAdvisorySigner> SIGNERS = new SecurityAdvisorySigners(new Config()).getSigners(SecurityAdvisoryType.SOFTWARE);

    @BeforeAll
    static void setUp() {
        Res.setup();
    }

    @Test
    void theCopyButtonIsCenteredWithTheLineOfTheFingerprint() throws Exception {
        onFxThread(() -> {
            SignerText signerText = new SignerText("Signed on a day with PGP key", SIGNERS.get(0));
            new Scene(signerText, 600, 400);
            signerText.applyCss();
            signerText.layout();

            assertEquals(getCenterY(getFingerprint(signerText)), getCenterY(getButton(signerText)), MAX_DISTANCE);
            // The sentence above has a line of its own
            assertTrue(getCenterY(signerText.getChildren().get(0)) < getCenterY(getButton(signerText)) - 10);
        });
    }

    @Test
    void namesAndCopiesTheKeyWhichItShows() throws Exception {
        onFxThread(() -> {
            SignerText signerText = new SignerText("Signed", SIGNERS.get(0));
            signerText.set("Signed again", SIGNERS.get(1));

            assertEquals("Signed again", ((Label) signerText.getChildren().get(0)).getText());
            assertEquals(SecurityAdvisoryTexts.getFingerprint(SIGNERS.get(1)), getFingerprint(signerText).getText());
            try (var clipboard = mockStatic(Utilities.class)) {
                getButton(signerText).fire();
                clipboard.verify(() -> Utilities.copyToClipboard(SIGNERS.get(1).getId()));
            }
        });
    }

    @Test
    void takesSpaceOnlyForWhatItShows() throws Exception {
        onFxThread(() -> {
            SignerText signerText = new SignerText("Signed", SIGNERS.get(0));
            assertTrue(signerText.isManaged());
            assertTrue(getSignerLine(signerText).isManaged());

            signerText.set("There is none", null);
            assertTrue(signerText.isManaged());
            assertFalse(getSignerLine(signerText).isManaged());
            assertFalse(getSignerLine(signerText).isVisible());

            signerText.set("", null);
            assertFalse(signerText.isManaged());
        });
    }

    private static double getCenterY(Node node) {
        return node.localToScene(node.getLayoutBounds()).getCenterY();
    }

    private static HBox getSignerLine(SignerText signerText) {
        return (HBox) signerText.getChildren().get(1);
    }

    private static Label getFingerprint(SignerText signerText) {
        return (Label) getSignerLine(signerText).getChildren().get(0);
    }

    private static Button getButton(SignerText signerText) {
        return (Button) getSignerLine(signerText).getChildren().get(1);
    }

    private static void onFxThread(Runnable check) throws Exception {
        assumeFalse(Utilities.isLinux() && System.getenv("DISPLAY") == null, "JavaFX needs a display server");
        FutureTask<Void> task = new FutureTask<>(check, null);
        try {
            Platform.startup(task);
        } catch (IllegalStateException alreadyStarted) {
            Platform.runLater(task);
        }
        task.get(10, TimeUnit.SECONDS);
    }
}
