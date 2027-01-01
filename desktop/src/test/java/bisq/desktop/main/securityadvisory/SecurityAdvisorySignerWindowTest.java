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

import bisq.desktop.util.DisplayUtils;
import bisq.desktop.util.Layout;

import bisq.core.locale.Res;
import bisq.core.securityadvisory.SecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.securityadvisory.SecurityAdvisorySigner;
import bisq.core.securityadvisory.SecurityAdvisorySigners;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.SignedSecurityAdvisory;
import bisq.core.securityadvisory.SoftwareSecurityAdvisory;

import bisq.common.config.Config;
import bisq.common.util.Utilities;

import javafx.application.Platform;

import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.layout.GridPane;

import javafx.geometry.Insets;

import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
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

    // The signer compares the key of the current security advisory and the key of a signature with the one they expect
    @Test
    void namesTheKeyOfTheCurrentSecurityAdvisoryAndOfASignatureWithItsWholeFingerprint() throws Exception {
        onFxThread(() -> {
            SecurityAdvisorySigners realSigners = new SecurityAdvisorySigners(new Config());
            SecurityAdvisorySigner signerOfCurrent = realSigners.getSigners(SecurityAdvisoryType.SOFTWARE).get(0);
            SecurityAdvisorySigner signerOfSignature = realSigners.getSigners(SecurityAdvisoryType.SOFTWARE).get(1);
            SecurityAdvisorySigners signers = mock(SecurityAdvisorySigners.class);
            when(signers.getSigners(any())).thenAnswer(invocation -> realSigners.getSigners(invocation.getArgument(0)));
            when(signers.findSigner(any())).thenReturn(Optional.of(signerOfSignature));
            SecurityAdvisoryService service = createService();
            SecurityAdvisory current = new SecurityAdvisory("BTC_REGTEST", 7,
                    new SoftwareSecurityAdvisory("", "", false, true, false, false));
            when(service.getSecurityAdvisory(SecurityAdvisoryType.SOFTWARE)).thenReturn(Optional.of(current));
            when(service.getSigner(SecurityAdvisoryType.SOFTWARE)).thenReturn(Optional.of(signerOfCurrent));

            try (var signing = mockStatic(SecurityAdvisorySigners.class, CALLS_REAL_METHODS)) {
                signing.when(() -> SecurityAdvisorySigners.withPgpSignature(any(), any())).thenReturn(mock(SignedSecurityAdvisory.class));
                Publisher publisher = showPublisher(service, signers);

                String date = DisplayUtils.formatDateTime(new Date(7));
                assertEquals(List.of(Res.get("noticeSigner.current", date), "B8A5 D214 ADFA A387 A14C 8BCF 02AA 2BAE 387C 8307"),
                        publisher.findLabel(Res.get("noticeSigner.current", date)).orElseThrow().getText().lines().toList());

                publisher.signatureInput().setText("signature");

                assertEquals(List.of(Res.get("noticeSigner.pgp.valid"), "B493 3191 06CC 3D1F 252E 19CB F806 F422 E222 AA02"),
                        publisher.findLabel(Res.get("noticeSigner.pgp.valid")).orElseThrow().getText().lines().toList());
            }
        });
    }

    // With the real controls, but without a stage
    private static Publisher showPublisher(SecurityAdvisoryService service, SecurityAdvisorySigners signers) {
        SecurityAdvisorySignerWindow window = new SecurityAdvisorySignerWindow(service, signers, false) {
            @Override
            public void display() {
            }
        };
        window.show();
        return new Publisher(window);
    }

    private record Publisher(SecurityAdvisorySignerWindow window) {
        // The last text area of the window
        TextArea signatureInput() {
            return descendants()
                    .filter(TextArea.class::isInstance)
                    .map(TextArea.class::cast)
                    .reduce((first, second) -> second)
                    .orElseThrow();
        }

        // A label without text takes no place in the window
        Optional<Label> findLabel(String start) {
            return descendants()
                    .filter(Label.class::isInstance)
                    .map(Label.class::cast)
                    .filter(label -> label.getText() != null && label.getText().startsWith(start))
                    .findFirst();
        }

        private Stream<Node> descendants() {
            return descendants(((ScrollPane) window.getRootContainer()).getContent());
        }

        private static Stream<Node> descendants(Node node) {
            Stream<Node> children = node instanceof Parent parent ?
                    parent.getChildrenUnmodifiable().stream().flatMap(Publisher::descendants) :
                    Stream.empty();
            return Stream.concat(Stream.of(node), children);
        }
    }

    private static SecurityAdvisoryService createService() {
        SecurityAdvisoryService service = mock(SecurityAdvisoryService.class);
        when(service.newSecurityAdvisory(any())).thenAnswer(invocation -> new SecurityAdvisory("BTC_REGTEST", 1, invocation.getArgument(0)));
        return service;
    }

    private static SecurityAdvisorySignerWindow createPublisher() {
        return new SecurityAdvisorySignerWindow(createService(), new SecurityAdvisorySigners(new Config()), false) {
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
