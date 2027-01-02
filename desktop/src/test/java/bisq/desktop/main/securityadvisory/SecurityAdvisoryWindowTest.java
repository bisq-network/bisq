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
import bisq.core.securityadvisory.PendingSecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisorySigner;
import bisq.core.securityadvisory.SecurityAdvisorySigners;
import bisq.core.securityadvisory.SecurityAdvisoryType;

import bisq.common.config.Config;
import bisq.common.util.Utilities;

import javafx.application.Platform;

import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Label;
import javafx.scene.layout.Region;

import java.util.List;
import java.util.Set;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class SecurityAdvisoryWindowTest {
    @BeforeAll
    static void setUp() {
        Res.setup();
    }

    // A window which gets less height than it needs shortens the nodes which can shrink. The line with the fingerprint
    // must not be one of them.
    @Test
    void theLineWithTheFingerprintOfTheSignerKeepsItsHeight() throws Exception {
        onFxThread(() -> {
            SecurityAdvisorySigner signer = new SecurityAdvisorySigners(new Config()).getSigners(SecurityAdvisoryType.TRADE).get(0);
            PendingSecurityAdvisory securityAdvisory = new PendingSecurityAdvisory(SecurityAdvisoryType.TRADE, "id", 7, signer,
                    List.of(new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADER, "trader.onion:9999")));

            Label fingerprint = new TestWindow(securityAdvisory).findLabel(SecurityAdvisoryTexts.getFingerprint(signer));

            assertEquals(Region.USE_PREF_SIZE, fingerprint.getMinHeight());
            SignerText signerText = assertInstanceOf(SignerText.class, fingerprint.getParent().getParent());
            assertEquals(Region.USE_PREF_SIZE, signerText.getMinHeight());
        });
    }

    private static class TestWindow extends SecurityAdvisoryWindow {
        private TestWindow(PendingSecurityAdvisory securityAdvisory) {
            super(securityAdvisory, List.of(), Set.of(), answer -> {
            });
        }

        // Builds the content with the real controls, but without a stage and without the queue of the popups
        private Label findLabel(String text) {
            createGridPane();
            addMessage();
            return descendants(gridPane)
                    .filter(Label.class::isInstance)
                    .map(Label.class::cast)
                    .filter(label -> text.equals(label.getText()))
                    .findFirst()
                    .orElseThrow();
        }

        private static Stream<Node> descendants(Node node) {
            Stream<Node> children = node instanceof Parent parent ?
                    parent.getChildrenUnmodifiable().stream().flatMap(TestWindow::descendants) :
                    Stream.empty();
            return Stream.concat(Stream.of(node), children);
        }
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
