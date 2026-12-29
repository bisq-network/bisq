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

import bisq.desktop.util.Layout;

import bisq.core.locale.Res;
import bisq.core.securityadvisory.SecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.securityadvisory.SecurityAdvisorySigner;
import bisq.core.securityadvisory.SecurityAdvisorySigners;
import bisq.core.securityadvisory.SecurityAdvisoryType;

import bisq.common.config.Config;
import bisq.common.util.Utilities;

import javafx.application.Platform;

import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.GridPane;

import javafx.geometry.Insets;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class SecurityAdvisorySignerWindowTest {
    @BeforeAll
    static void setUp() {
        Res.setup();
    }

    @Test
    void everyFieldAndTypeHasATextForTheSigner() {
        Arrays.stream(SecurityAdvisoryEntry.Kind.values()).forEach(kind -> assertFalse(
                Res.get("noticeSigner.field." + kind.name()).startsWith("noticeSigner."), kind.name()));
        Arrays.stream(SecurityAdvisoryType.values()).forEach(type -> assertFalse(
                Res.get("noticeSigner.format." + type.name()).startsWith("noticeSigner."), type.name()));
    }

    @Test
    void publisherFitsTheMinimumWindowWithCompactVerticalPadding() throws Exception {
        onFxThread(() -> {
            SecurityAdvisorySignerWindow window = createPublisher();
            window.show();

            ScrollPane scrollPane = (ScrollPane) window.getRootContainer();
            GridPane grid = (GridPane) scrollPane.getContent();
            assertTrue(scrollPane.maxHeight(-1) <= Layout.MIN_WINDOW_HEIGHT);
            assertEquals(new Insets(32, 64, 32, 64), grid.getPadding());
        });
    }

    @Test
    void eachCopyButtonUsesTheFullFingerprintOfItsOwnSigner() throws Exception {
        onFxThread(() -> {
            List<SecurityAdvisorySigner> signers = new SecurityAdvisorySigners(new Config()).getSigners(SecurityAdvisoryType.SOFTWARE);
            SecurityAdvisorySigner first = signers.get(0);
            SecurityAdvisorySigner second = signers.get(1);
            Label signedBy = new Label();
            FingerprintCopy.attach(signedBy, first);
            ComboBox<SecurityAdvisorySigner> selection = new ComboBox<>();
            selection.setValue(first);
            Button copySelection = FingerprintCopy.button(selection::getValue);
            selection.setValue(second);

            try (var clipboard = mockStatic(Utilities.class)) {
                copySelection.fire();
                clipboard.verify(() -> Utilities.copyToClipboard(second.getId()));
                ((Button) signedBy.getGraphic()).fire();
                clipboard.verify(() -> Utilities.copyToClipboard(first.getId()));
            }

            FingerprintCopy.attach(signedBy, null);
            assertNull(signedBy.getGraphic());
        });
    }

    private static SecurityAdvisorySignerWindow createPublisher() {
        SecurityAdvisoryService service = mock(SecurityAdvisoryService.class);
        when(service.newSecurityAdvisory(any())).thenAnswer(invocation -> new SecurityAdvisory("BTC_REGTEST", 1, invocation.getArgument(0)));
        return new SecurityAdvisorySignerWindow(service, new SecurityAdvisorySigners(new Config()), false) {
            @Override
            public void display() {
                // Build the real controls without opening a modal stage.
            }
        };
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

    // Without the exclamation mark GnuPG prefers a signing subkey, and with the setting textmode in its configuration
    // it signs a text document. Nodes accept neither signature.
    @Test
    void theCommandSignsTheTextAsBinaryDocumentWithExactlyTheKey() {
        assertEquals("printf '%s' 'bisq-notice-v1:ab12' | " +
                        "gpg --digest-algo SHA256 --no-textmode --armor --detach-sign --local-user 'B8A5D214!'",
                SecurityAdvisorySignerWindow.getPgpCommand("bisq-notice-v1:ab12", "B8A5D214"));
    }
}
