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

import bisq.desktop.components.InputTextField;
import bisq.desktop.util.DisplayUtils;
import bisq.desktop.util.Layout;

import bisq.core.locale.Res;
import bisq.core.securityadvisory.SecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryContent;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.securityadvisory.SecurityAdvisorySigner;
import bisq.core.securityadvisory.SecurityAdvisorySigners;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.SignedSecurityAdvisory;
import bisq.core.securityadvisory.SoftwareSecurityAdvisory;
import bisq.core.securityadvisory.TradeSecurityAdvisory;
import bisq.core.user.Cookie;
import bisq.core.user.CookieKey;
import bisq.core.user.User;

import bisq.common.config.Config;
import bisq.common.util.Utilities;

import javafx.application.Platform;

import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputControl;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

import javafx.geometry.Insets;

import javafx.beans.property.DoubleProperty;
import javafx.beans.property.ReadOnlyDoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SecurityAdvisorySignerWindowTest {
    private static final String CURRENT_ID = "ID of current one";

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
    void publisherGetsHigherWithTheMainWindow() throws Exception {
        onFxThread(() -> {
            StackPane mainWindow = new StackPane();
            new Scene(mainWindow, 1200, 1100);
            SecurityAdvisorySignerWindow window = createPublisher(mainWindow);
            window.show();

            assertEquals(1040, window.getRootContainer().getMaxHeight());
            // Also in a main window which is smaller than its minimum, as its title bar takes a part of the height
            assertEquals(560, SecurityAdvisorySignerWindow.getMaxHeight(590));
        });
    }

    @Test
    void followsItsInputsAndTheMainWindowOnlyUntilItIsClosed() throws Exception {
        onFxThread(() -> {
            StackPane mainWindow = new StackPane();
            new Scene(mainWindow);
            DoubleProperty mainWindowHeight = new SimpleDoubleProperty(1100);
            AtomicInteger numResizes = new AtomicInteger();
            SecurityAdvisoryService service = createService();
            Cookie cookie = new Cookie();
            SecurityAdvisorySigners signers = new SecurityAdvisorySigners(new Config());
            SecurityAdvisorySignerWindow window = new SecurityAdvisorySignerWindow(service, signers, createUser(cookie), false) {
                {
                    owner = mainWindow;
                }

                @Override
                public void display() {
                }

                @Override
                ReadOnlyDoubleProperty getMainWindowHeight() {
                    return mainWindowHeight;
                }

                @Override
                void requestResize() {
                    numResizes.incrementAndGet();
                }
            };
            window.show();
            Publisher publisher = new Publisher(window, List.of(), List.of());
            GridPane grid = (GridPane) ((ScrollPane) window.getRootContainer()).getContent();
            List<SecurityAdvisorySigner> softwareSigners = signers.getSigners(SecurityAdvisoryType.SOFTWARE);
            TextInputControl field = publisher.fieldInput();
            CheckBox checkBox = publisher.checkBox();
            String invalidSignature = Res.get("noticeSigner.pgp.invalid");

            mainWindowHeight.set(900);
            assertEquals(840, window.getRootContainer().getMaxHeight());
            assertEquals(1, numResizes.get());
            grid.resize(1000, 500);
            assertEquals(2, numResizes.get());
            publisher.signerInput().getSelectionModel().select(1);
            assertEquals(softwareSigners.get(1).getId(), cookie.get(CookieKey.SECURITY_ADVISORY_SIGNER_KEY));
            clearInvocations(service);
            field.setText("1.10.15");
            verify(service).newSecurityAdvisory(any());
            checkBox.setSelected(!checkBox.isSelected());
            verify(service, times(2)).newSecurityAdvisory(any());
            publisher.signatureInput().setText("signature");
            assertTrue(publisher.findLabel(invalidSignature).isPresent());

            window.cleanup();
            clearInvocations(service);

            mainWindowHeight.set(700);
            assertEquals(840, window.getRootContainer().getMaxHeight());
            grid.resize(1000, 600);
            assertEquals(2, numResizes.get());
            publisher.signerInput().getSelectionModel().select(0);
            assertEquals(softwareSigners.get(1).getId(), cookie.get(CookieKey.SECURITY_ADVISORY_SIGNER_KEY));
            publisher.signatureInput().setText("");
            assertTrue(publisher.findLabel(invalidSignature).isPresent());
            field.setText("1.10.16");
            checkBox.setSelected(!checkBox.isSelected());
            publisher.select(SecurityAdvisoryType.TRADE);
            verifyNoInteractions(service);
        });
    }

    @Test
    void ignoresTheFieldsOfATypeWhichIsNoLongerSelected() throws Exception {
        onFxThread(() -> {
            SecurityAdvisoryService service = createService();
            Publisher publisher = showPublisher(service, new SecurityAdvisorySigners(new Config()));
            TextInputControl field = publisher.fieldInput();
            CheckBox checkBox = publisher.checkBox();
            publisher.select(SecurityAdvisoryType.TRADE);
            clearInvocations(service);

            field.setText("1.10.15");
            checkBox.setSelected(!checkBox.isSelected());

            verifyNoInteractions(service);
        });
    }

    @Test
    void theCopyButtonBesideTheSigningKeysCopiesTheSelectedOneAndIsCenteredWithThem() throws Exception {
        onFxThread(() -> {
            SecurityAdvisorySigners signers = new SecurityAdvisorySigners(new Config());
            Publisher publisher = showPublisher(createService(), signers);
            SecurityAdvisorySigner second = signers.getSigners(SecurityAdvisoryType.SOFTWARE).get(1);
            ComboBox<SecurityAdvisorySigner> selection = publisher.signerInput();
            selection.getSelectionModel().select(second);
            Button copySelection = (Button) selection.getParent().getChildrenUnmodifiable().get(1);

            try (var clipboard = mockStatic(Utilities.class)) {
                copySelection.fire();
                clipboard.verify(() -> Utilities.copyToClipboard(second.getId()));
            }

            Region root = publisher.window().getRootContainer();
            new Scene(root, 1000, 900);
            root.applyCss();
            root.layout();
            assertTrue(selection.getHeight() > 0);
            assertEquals(getCenterY(selection), getCenterY(copySelection), SignerTextTest.MAX_DISTANCE);
        });
    }

    private static double getCenterY(Node node) {
        return node.localToScene(node.getLayoutBounds()).getCenterY();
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
                    new SoftwareSecurityAdvisory("", "", false, true, false, false, false));
            when(service.getSecurityAdvisory(SecurityAdvisoryType.SOFTWARE)).thenReturn(Optional.of(current));
            when(service.getSigner(SecurityAdvisoryType.SOFTWARE)).thenReturn(Optional.of(signerOfCurrent));

            try (var signing = mockStatic(SecurityAdvisorySigners.class, CALLS_REAL_METHODS)) {
                signing.when(() -> SecurityAdvisorySigners.withPgpSignature(any(), any())).thenReturn(mock(SignedSecurityAdvisory.class));
                Publisher publisher = showPublisher(service, signers);

                String date = DisplayUtils.formatDateTime(new Date(7));
                assertTrue(publisher.findLabel(Res.get("noticeSigner.current", date)).isPresent());
                assertTrue(publisher.findLabel("B8A5 D214 ADFA A387 A14C 8BCF 02AA 2BAE 387C 8307").isPresent());
                String fingerprintOfSignature = "B493 3191 06CC 3D1F 252E 19CB F806 F422 E222 AA02";
                assertTrue(publisher.findLabel(fingerprintOfSignature).isEmpty());

                publisher.signatureInput().setText("signature");

                assertTrue(publisher.findLabel(Res.get("noticeSigner.pgp.valid")).isPresent());
                assertTrue(publisher.findLabel(fingerprintOfSignature).isPresent());
            }
        });
    }

    // Another node has published the current trade security advisory, so the one of this node is still in the P2P network
    @Test
    void offersToRemoveTheOlderSecurityAdvisoriesOfThisNodeOnlyForATypeWhichHasSome() throws Exception {
        onFxThread(() -> {
            SecurityAdvisoryService service = createService();
            Publisher publisher = showPublisherWithOlderTradeSecurityAdvisory(service, 0);

            assertFalse(publisher.removeButton().isVisible());
            assertFalse(publisher.removeButton().isManaged());
            assertTrue(publisher.findLabel(Res.get("noticeSigner.older")).isEmpty());

            publisher.select(SecurityAdvisoryType.TRADE);

            assertTrue(publisher.removeButton().isVisible());
            assertTrue(publisher.removeButton().isManaged());
            Label older = publisher.findLabel(Res.get("noticeSigner.older")).orElseThrow();
            assertTrue(older.isManaged());
            // The same key has signed the current one
            assertEquals(List.of(Res.get("noticeSigner.older"),
                            "- " + Res.get("noticeSigner.older.signed", DisplayUtils.formatDateTime(new Date(7)),
                                    Res.get("notice.pgpKey", "B8A5 D214 ADFA A387 A14C 8BCF 02AA 2BAE 387C 8307"))),
                    older.getText().lines().toList());
            verify(service, never()).removeMyOlderSecurityAdvisories(any(), any(), any());

            publisher.select(SecurityAdvisoryType.NODE);

            assertFalse(publisher.removeButton().isVisible());
            assertTrue(publisher.findLabel(Res.get("noticeSigner.older")).isEmpty());
        });
    }

    // The node has removed them when it published the current one, and without a word the signer would look for them
    @Test
    void saysIfThereAreNoOlderSecurityAdvisoriesThanTheCurrentOne() throws Exception {
        onFxThread(() -> {
            SecurityAdvisoryService service = createService();
            Publisher publisher = showPublisherWithOlderTradeSecurityAdvisory(service, 0);
            // There is no current one of the first type
            assertTrue(publisher.findLabel(Res.get("noticeSigner.older.none")).isEmpty());

            publisher.select(SecurityAdvisoryType.TRADE);
            assertTrue(publisher.findLabel(Res.get("noticeSigner.older.none")).isEmpty());

            when(service.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE)).thenReturn(List.of());
            publisher.select(SecurityAdvisoryType.NODE);
            publisher.select(SecurityAdvisoryType.TRADE);
            assertTrue(publisher.findLabel(Res.get("noticeSigner.older.none")).orElseThrow().isManaged());
            assertFalse(publisher.removeButton().isVisible());
        });
    }

    // A version of Bisq which does not list the key of the current one still needs the older one
    @Test
    void saysIfAnotherKeyHasSignedAnOlderSecurityAdvisoryThanTheCurrentOne() throws Exception {
        onFxThread(() -> {
            Publisher publisher = showPublisherWithOlderTradeSecurityAdvisory(createService(), 1);

            publisher.select(SecurityAdvisoryType.TRADE);

            String older = publisher.findLabel(Res.get("noticeSigner.older")).orElseThrow().getText();
            assertTrue(older.endsWith("\n" + Res.get("noticeSigner.older.otherKey")), older);
        });
    }

    @Test
    void removesTheOlderSecurityAdvisoriesWhichItListsOnRequest() throws Exception {
        onFxThread(() -> {
            SecurityAdvisoryService service = createService();
            Publisher publisher = showPublisherWithOlderTradeSecurityAdvisory(service, 0);
            publisher.select(SecurityAdvisoryType.TRADE);
            List<SecurityAdvisoryService.OlderSecurityAdvisory> listed = service.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE);
            when(service.removeMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE, Optional.of(CURRENT_ID), listed)).thenAnswer(invocation -> {
                when(service.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE)).thenReturn(List.of());
                return 1;
            });
            // What the node holds by now is for the node to compare
            when(service.getSecurityAdvisoryId(SecurityAdvisoryType.TRADE)).thenReturn(Optional.of("ID of one which has arrived"));
            when(service.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE)).thenReturn(List.of(
                    new SecurityAdvisoryService.OlderSecurityAdvisory("ID of another older one", 5, Optional.empty())));

            publisher.removeButton().fire();

            verify(service).removeMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE, Optional.of(CURRENT_ID), listed);
            assertFalse(publisher.removeButton().isVisible());
            assertFalse(publisher.removeButton().isManaged());
            assertTrue(publisher.findLabel(Res.get("noticeSigner.older.removed", 1)).isPresent());
            assertEquals(List.of(), publisher.warnings());

            // The confirmation is about the removal, not about the type
            publisher.select(SecurityAdvisoryType.NODE);
            publisher.select(SecurityAdvisoryType.TRADE);
            assertTrue(publisher.findLabel(Res.get("noticeSigner.older.removed", 1)).isEmpty());
        });
    }

    @Test
    void keepsOfferingTheOlderSecurityAdvisoriesWhichItCouldNotRemove() throws Exception {
        onFxThread(() -> {
            SecurityAdvisoryService service = createService();
            Publisher publisher = showPublisherWithOlderTradeSecurityAdvisory(service, 0);
            publisher.select(SecurityAdvisoryType.TRADE);

            publisher.removeButton().fire();

            assertEquals(List.of(Res.get("noticeSigner.older.notRemoved")), publisher.warnings());
            assertTrue(publisher.removeButton().isVisible());
            assertTrue(publisher.findLabel(Res.get("noticeSigner.older")).isPresent());
        });
    }

    // For example after a newer security advisory has arrived, or while the node is not connected
    @Test
    void showsTheCurrentSecurityAdvisoriesAfterARefusedRemoval() throws Exception {
        onFxThread(() -> {
            SecurityAdvisoryService service = createService();
            Publisher publisher = showPublisherWithOlderTradeSecurityAdvisory(service, 0);
            publisher.select(SecurityAdvisoryType.TRADE);
            SecurityAdvisorySigner signer = service.getSigner(SecurityAdvisoryType.TRADE).orElseThrow();
            List<SecurityAdvisoryService.OlderSecurityAdvisory> arrived = List.of(
                    new SecurityAdvisoryService.OlderSecurityAdvisory("ID of older one", 9, Optional.of(signer)),
                    new SecurityAdvisoryService.OlderSecurityAdvisory("ID of oldest one", 7, Optional.of(signer)));
            when(service.removeMyOlderSecurityAdvisories(any(), any(), any())).thenAnswer(invocation -> {
                when(service.getSecurityAdvisoryId(SecurityAdvisoryType.TRADE)).thenReturn(Optional.of("ID of newer one"));
                when(service.getSecurityAdvisory(SecurityAdvisoryType.TRADE)).thenReturn(Optional.of(new SecurityAdvisory("BTC_REGTEST", 11,
                        new TradeSecurityAdvisory(List.of("a.onion:9999"), List.of()))));
                when(service.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE)).thenReturn(arrived);
                throw new IllegalArgumentException("changed");
            });
            assertTrue(publisher.findLabel(Res.get("noticeSigner.changes.none")).isPresent());

            publisher.removeButton().fire();

            assertEquals(List.of("changed"), publisher.warnings());
            assertTrue(publisher.findLabel(Res.get("noticeSigner.current", DisplayUtils.formatDateTime(new Date(11)))).isPresent());
            // The entries of the window are those of the replaced one, so a new one would lose the entry of the one which has arrived
            assertTrue(publisher.findLabel(Res.get("noticeSigner.changes.removed")).orElseThrow().getText().contains("a.onion:9999"));
            assertEquals(3, publisher.findLabel(Res.get("noticeSigner.older")).orElseThrow().getText().lines().count());
            assertTrue(publisher.removeButton().isVisible());

            // The signer has seen them now
            publisher.removeButton().fire();

            verify(service).removeMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE, Optional.of("ID of newer one"), arrived);
        });
    }

    // The window shows the one which has arrived, so the signer signs once for it and not again after a refused publication
    @Test
    void publishesFromTheSecurityAdvisoryWhichItShowsAfterARefusedRemoval() throws Exception {
        onFxThread(() -> {
            SecurityAdvisorySigners realSigners = new SecurityAdvisorySigners(new Config());
            SecurityAdvisorySigners signers = mock(SecurityAdvisorySigners.class);
            when(signers.getSigners(any())).thenAnswer(invocation -> realSigners.getSigners(invocation.getArgument(0)));
            when(signers.findSigner(any())).thenReturn(Optional.of(realSigners.getSigners(SecurityAdvisoryType.TRADE).get(0)));
            SecurityAdvisoryService service = createService();
            when(service.hasInitialData()).thenReturn(true);
            SignedSecurityAdvisory signedSecurityAdvisory = mock(SignedSecurityAdvisory.class);

            try (var signing = mockStatic(SecurityAdvisorySigners.class, CALLS_REAL_METHODS)) {
                signing.when(() -> SecurityAdvisorySigners.withPgpSignature(any(), any())).thenReturn(signedSecurityAdvisory);
                Publisher publisher = showPublisherWithOlderTradeSecurityAdvisory(service, signers, 0);
                publisher.select(SecurityAdvisoryType.TRADE);
                when(service.removeMyOlderSecurityAdvisories(any(), any(), any())).thenAnswer(invocation -> {
                    when(service.getSecurityAdvisoryId(SecurityAdvisoryType.TRADE)).thenReturn(Optional.of("ID of newer one"));
                    when(service.getSecurityAdvisory(SecurityAdvisoryType.TRADE)).thenReturn(Optional.of(tradeSecurityAdvisory(11)));
                    when(service.newSecurityAdvisory(any())).thenReturn(tradeSecurityAdvisory(12));
                    throw new IllegalArgumentException("changed");
                });
                publisher.removeButton().fire();

                publisher.signatureInput().setText("signature");
                publisher.button(Res.get("noticeSigner.publish")).fire();

                // The new one is later than the one which has arrived
                signing.verify(() -> SecurityAdvisorySigners.withPgpSignature(eq(tradeSecurityAdvisory(12)), any()), atLeastOnce());
                signing.verify(() -> SecurityAdvisorySigners.withPgpSignature(eq(tradeSecurityAdvisory(1)), any()), never());
                verify(service).publish(signedSecurityAdvisory, Optional.of("ID of newer one"));
                assertEquals(List.of("changed"), publisher.warnings());
            }
        });
    }

    @Test
    void saysWhetherTheSelectedKeyHasSignedTheCurrentSecurityAdvisory() throws Exception {
        onFxThread(() -> {
            SecurityAdvisorySigners signers = new SecurityAdvisorySigners(new Config());
            List<SecurityAdvisorySigner> softwareSigners = signers.getSigners(SecurityAdvisoryType.SOFTWARE);
            SecurityAdvisoryService service = createService();
            setCurrent(service, SecurityAdvisoryType.SOFTWARE, new SoftwareSecurityAdvisory("1.10.15", "", false, false, false, false, false),
                    softwareSigners.get(1));
            Publisher publisher = showPublisher(service, signers);
            String mine = Res.get("noticeSigner.current.mine");
            String notMine = Res.get("noticeSigner.current.notMine");

            assertTrue(publisher.findLabel(notMine).isPresent());
            publisher.signerInput().getSelectionModel().select(1);
            assertTrue(publisher.findLabel(mine).isPresent());
            assertTrue(publisher.findLabel(notMine).isEmpty());
            publisher.select(SecurityAdvisoryType.TRADE);
            assertTrue(publisher.findLabel(mine).isEmpty());
            assertTrue(publisher.findLabel(notMine).isEmpty());
            // The key which was selected last
            publisher.select(SecurityAdvisoryType.SOFTWARE);
            assertTrue(publisher.findLabel(mine).isPresent());
        });
    }

    @Test
    void removesTheCurrentSecurityAdvisoryOfTheSelectedKeyWithOneWithoutEntries() throws Exception {
        onFxThread(() -> {
            try (var signing = mockStatic(SecurityAdvisorySigners.class, CALLS_REAL_METHODS)) {
                SecurityAdvisorySigner signer = new SecurityAdvisorySigners(new Config()).getSigners(SecurityAdvisoryType.SOFTWARE).get(0);
                SecurityAdvisorySigners signers = mock(SecurityAdvisorySigners.class);
                when(signers.getSigners(any())).thenReturn(List.of(signer));
                when(signers.findSigner(any())).thenReturn(Optional.of(signer));
                SecurityAdvisoryService service = createService();
                setCurrent(service, SecurityAdvisoryType.SOFTWARE, new SoftwareSecurityAdvisory("1.10.15", "", false, false, false, false, false), signer);
                when(service.hasInitialData()).thenReturn(true);
                SoftwareSecurityAdvisory withoutEntries = new SoftwareSecurityAdvisory("", "", false, false, false, false, false);
                SignedSecurityAdvisory signed = mock(SignedSecurityAdvisory.class);
                signing.when(() -> SecurityAdvisorySigners.withPgpSignature(argThat(securityAdvisory -> securityAdvisory != null &&
                        securityAdvisory.getContent().equals(withoutEntries)), eq("signature"))).thenReturn(signed);
                when(service.publish(signed, Optional.of(CURRENT_ID))).thenReturn(1);
                Publisher publisher = showPublisher(service, signers);
                TextInputControl field = publisher.fieldInput();
                field.setText("1.10.16");

                publisher.button(Res.get("noticeSigner.remove")).fire();
                assertFalse(field.getParent().isVisible());
                assertTrue(publisher.findLabel(Res.get("noticeSigner.remove.info")).isPresent());
                assertTrue(publisher.findLabel(Res.get("noticeSigner.changes.removed")).isPresent());

                // What the signer has entered comes back
                publisher.button(Res.get("noticeSigner.remove.cancel")).fire();
                assertTrue(field.getParent().isVisible());
                assertEquals("1.10.16", field.getText());
                assertTrue(publisher.findLabel(Res.get("noticeSigner.changes.added")).isPresent());

                publisher.button(Res.get("noticeSigner.remove")).fire();
                publisher.signatureInput().setText("signature");
                publisher.button(Res.get("noticeSigner.remove.publish")).fire();

                verify(service).publish(signed, Optional.of(CURRENT_ID));
                assertEquals(List.of(SecurityAdvisoryTexts.getPublished(true, 1)), publisher.confirmations());
            }
        });
    }

    // It still stops the nodes of earlier versions
    @Test
    void offersToRemoveAStopBelowAVersionWhichTheNodeOfTheSignerHasReached() throws Exception {
        onFxThread(() -> {
            SecurityAdvisorySigners signers = new SecurityAdvisorySigners(new Config());
            SecurityAdvisoryService service = createService();
            SoftwareSecurityAdvisory content = new SoftwareSecurityAdvisory("1.10.0", "", false, false, false, false, false);
            assertEquals(List.of(), content.getEntries());
            setCurrent(service, SecurityAdvisoryType.SOFTWARE, content, signers.getSigners(SecurityAdvisoryType.SOFTWARE).get(0));

            Publisher publisher = showPublisher(service, signers);

            assertTrue(publisher.button(Res.get("noticeSigner.remove")).isVisible());
            assertTrue(publisher.findLabel(Res.get("noticeSigner.current.mine")).isPresent());
            assertTrue(publisher.findLabel(Res.get("noticeSigner.current", DisplayUtils.formatDateTime(new Date(7)))).isPresent());

            publisher.button(Res.get("noticeSigner.remove")).fire();
            assertTrue(publisher.findLabel(Res.get("noticeSigner.changes.removed")).orElseThrow().getText().contains("1.10.0"));
        });
    }

    @Test
    void offersToRemoveOnlyACurrentSecurityAdvisoryWithEntriesOfTheSelectedKey() throws Exception {
        onFxThread(() -> {
            SecurityAdvisorySigners signers = new SecurityAdvisorySigners(new Config());
            List<SecurityAdvisorySigner> softwareSigners = signers.getSigners(SecurityAdvisoryType.SOFTWARE);
            SecurityAdvisoryService service = createService();
            setCurrent(service, SecurityAdvisoryType.SOFTWARE, new SoftwareSecurityAdvisory("1.10.15", "", false, false, false, false, false),
                    softwareSigners.get(0));
            setCurrent(service, SecurityAdvisoryType.TRADE, new TradeSecurityAdvisory(List.of(), List.of()), softwareSigners.get(0));
            Publisher publisher = showPublisher(service, signers);
            Button removeButton = publisher.button(Res.get("noticeSigner.remove"));
            Button publishButton = publisher.button(Res.get("noticeSigner.publish"));

            assertTrue(removeButton.isVisible());
            removeButton.fire();
            assertEquals(Res.get("noticeSigner.remove.publish"), publishButton.getText());
            // Another key than the one which has signed it
            publisher.signerInput().getSelectionModel().select(1);
            assertFalse(removeButton.isVisible());
            assertEquals(Res.get("noticeSigner.publish"), publishButton.getText());
            assertTrue(publisher.fieldInput().getParent().isVisible());
            assertTrue(publisher.findLabel(Res.get("noticeSigner.changes.none")).isPresent());

            publisher.signerInput().getSelectionModel().select(0);
            assertTrue(removeButton.isVisible());
            removeButton.fire();
            publisher.select(SecurityAdvisoryType.NODE);
            assertFalse(removeButton.isVisible());
            assertEquals(Res.get("noticeSigner.publish"), publishButton.getText());

            publisher.select(SecurityAdvisoryType.TRADE);
            assertFalse(removeButton.isVisible());
            assertTrue(publisher.findLabel(Res.get("noticeSigner.current.mine")).isEmpty());
            assertTrue(publisher.findLabel(Res.get("noticeSigner.current.removed",
                    DisplayUtils.formatDateTime(new Date(7)))).isPresent());

            // The choice to remove counts only for the type for which the signer has made it
            publisher.select(SecurityAdvisoryType.SOFTWARE);
            removeButton.fire();
            setCurrent(service, SecurityAdvisoryType.TRADE, new TradeSecurityAdvisory(List.of("trader.onion:9999"), List.of()), softwareSigners.get(0));
            publisher.select(SecurityAdvisoryType.TRADE);
            assertTrue(removeButton.isVisible());
            assertEquals(Res.get("noticeSigner.publish"), publishButton.getText());
        });
    }

    @Test
    void selectsTheKeyWhichTheSignerHasChosenLast() throws Exception {
        onFxThread(() -> {
            SecurityAdvisorySigners realSigners = new SecurityAdvisorySigners(new Config());
            SecurityAdvisorySigner first = realSigners.getSigners(SecurityAdvisoryType.SOFTWARE).get(0);
            SecurityAdvisorySigner second = realSigners.getSigners(SecurityAdvisoryType.SOFTWARE).get(1);
            SecurityAdvisorySigners signers = mock(SecurityAdvisorySigners.class);
            when(signers.getSigners(any())).thenReturn(List.of(first, second));
            // The list of this type lacks the second key
            when(signers.getSigners(SecurityAdvisoryType.NODE)).thenReturn(List.of(first));
            Cookie cookie = new Cookie();
            User user = createUser(cookie);

            Publisher publisher = showPublisher(createService(), signers, user);
            assertEquals(first, publisher.signerInput().getValue());
            publisher.select(SecurityAdvisoryType.TRADE);
            // The signer has chosen nothing yet
            assertEquals(new Cookie(), cookie);

            publisher.signerInput().getSelectionModel().select(second);
            assertEquals(second.getId(), cookie.get(CookieKey.SECURITY_ADVISORY_SIGNER_KEY));
            verify(user).requestPersistence();

            publisher.select(SecurityAdvisoryType.NODE);
            assertEquals(first, publisher.signerInput().getValue());
            publisher.select(SecurityAdvisoryType.TRADE);
            assertEquals(second, publisher.signerInput().getValue());
            assertEquals(second, showPublisher(createService(), signers, user).signerInput().getValue());

            publisher.signerInput().getSelectionModel().select(first);
            assertEquals(first, showPublisher(createService(), signers, user).signerInput().getValue());
        });
    }

    // The node removes its older security advisories of the type when it publishes, and the signer wants to know that
    @Test
    void saysAfterThePublicationHowManyOlderSecurityAdvisoriesTheNodeHasRemoved() throws Exception {
        onFxThread(() -> {
            SecurityAdvisorySigners realSigners = new SecurityAdvisorySigners(new Config());
            SecurityAdvisorySigner signer = realSigners.getSigners(SecurityAdvisoryType.SOFTWARE).get(0);
            SecurityAdvisorySigners signers = mock(SecurityAdvisorySigners.class);
            when(signers.getSigners(any())).thenAnswer(invocation -> realSigners.getSigners(invocation.getArgument(0)));
            when(signers.findSigner(any())).thenReturn(Optional.of(signer));
            SecurityAdvisoryService service = createService();
            // Without a current security advisory, and before the data of the start, the window asks to confirm
            SecurityAdvisory current = new SecurityAdvisory("BTC_REGTEST", 1,
                    new SoftwareSecurityAdvisory("", "", false, true, false, false, false));
            when(service.getSecurityAdvisory(SecurityAdvisoryType.SOFTWARE)).thenReturn(Optional.of(current));
            when(service.getSecurityAdvisoryId(SecurityAdvisoryType.SOFTWARE)).thenReturn(Optional.of("id"));
            when(service.getSigner(SecurityAdvisoryType.SOFTWARE)).thenReturn(Optional.of(signer));
            when(service.hasInitialData()).thenReturn(true);
            SignedSecurityAdvisory signedSecurityAdvisory = mock(SignedSecurityAdvisory.class);
            when(service.publish(signedSecurityAdvisory, Optional.of("id"))).thenReturn(2);

            try (var signing = mockStatic(SecurityAdvisorySigners.class, CALLS_REAL_METHODS)) {
                signing.when(() -> SecurityAdvisorySigners.withPgpSignature(any(), any())).thenReturn(signedSecurityAdvisory);
                Publisher publisher = showPublisher(service, signers);
                publisher.signatureInput().setText("signature");

                publisher.button(Res.get("noticeSigner.publish")).fire();

                verify(service).publish(signedSecurityAdvisory, Optional.of("id"));
                assertEquals(List.of(SecurityAdvisoryTexts.getPublished(false, 2)), publisher.confirmations());
                assertEquals(List.of(), publisher.warnings());
            }
        });
    }

    /**
     * @param signerOfCurrent which of the keys for trade security advisories has signed the current one. The first one has
     *                        signed the older one.
     */
    private static Publisher showPublisherWithOlderTradeSecurityAdvisory(SecurityAdvisoryService service, int signerOfCurrent) {
        return showPublisherWithOlderTradeSecurityAdvisory(service, new SecurityAdvisorySigners(new Config()), signerOfCurrent);
    }

    private static Publisher showPublisherWithOlderTradeSecurityAdvisory(SecurityAdvisoryService service,
                                                                         SecurityAdvisorySigners signers,
                                                                         int signerOfCurrent) {
        List<SecurityAdvisorySigner> tradeSigners = signers.getSigners(SecurityAdvisoryType.TRADE);
        when(service.getSecurityAdvisoryId(SecurityAdvisoryType.TRADE)).thenReturn(Optional.of(CURRENT_ID));
        when(service.getSecurityAdvisory(SecurityAdvisoryType.TRADE)).thenReturn(Optional.of(tradeSecurityAdvisory(9)));
        when(service.getSigner(SecurityAdvisoryType.TRADE)).thenReturn(Optional.of(tradeSigners.get(signerOfCurrent)));
        when(service.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE)).thenReturn(List.of(
                new SecurityAdvisoryService.OlderSecurityAdvisory("ID of older one", 7, Optional.of(tradeSigners.get(0)))));
        return showPublisher(service, signers);
    }

    private static SecurityAdvisory tradeSecurityAdvisory(long date) {
        return new SecurityAdvisory("BTC_REGTEST", date, new TradeSecurityAdvisory(List.of(), List.of()));
    }

    // With the real controls, but without a stage and without the windows which tell the signer something
    private static Publisher showPublisher(SecurityAdvisoryService service, SecurityAdvisorySigners signers) {
        return showPublisher(service, signers, createUser(new Cookie()));
    }

    private static User createUser(Cookie cookie) {
        User user = mock(User.class);
        when(user.getCookie()).thenReturn(cookie);
        return user;
    }

    private static Publisher showPublisher(SecurityAdvisoryService service, SecurityAdvisorySigners signers, User user) {
        List<String> confirmations = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        SecurityAdvisorySignerWindow window = new SecurityAdvisorySignerWindow(service, signers, user, false) {
            @Override
            public void display() {
            }

            @Override
            public void hide() {
            }

            @Override
            void confirm(String text) {
                confirmations.add(text);
            }

            @Override
            void warn(String text) {
                warnings.add(text);
            }
        };
        window.show();
        return new Publisher(window, confirmations, warnings);
    }

    private record Publisher(SecurityAdvisorySignerWindow window, List<String> confirmations, List<String> warnings) {
        @SuppressWarnings("unchecked")
        void select(SecurityAdvisoryType type) {
            ComboBox<SecurityAdvisoryType> types = descendants()
                    .filter(ComboBox.class::isInstance)
                    .map(node -> (ComboBox<SecurityAdvisoryType>) node)
                    .filter(comboBox -> comboBox.getItems().contains(type))
                    .findFirst()
                    .orElseThrow();
            types.getSelectionModel().select(type);
        }

        @SuppressWarnings("unchecked")
        ComboBox<SecurityAdvisorySigner> signerInput() {
            return descendants()
                    .filter(ComboBox.class::isInstance)
                    .map(node -> (ComboBox<SecurityAdvisorySigner>) node)
                    .reduce((first, second) -> second)
                    .orElseThrow();
        }

        TextInputControl fieldInput() {
            return descendants()
                    .filter(InputTextField.class::isInstance)
                    .map(TextInputControl.class::cast)
                    .findFirst()
                    .orElseThrow();
        }

        CheckBox checkBox() {
            return descendants()
                    .filter(CheckBox.class::isInstance)
                    .map(CheckBox.class::cast)
                    .findFirst()
                    .orElseThrow();
        }

        // The last text area of the window
        TextArea signatureInput() {
            return descendants()
                    .filter(TextArea.class::isInstance)
                    .map(TextArea.class::cast)
                    .reduce((first, second) -> second)
                    .orElseThrow();
        }

        Button removeButton() {
            return button(Res.get("noticeSigner.older.remove"));
        }

        Button button(String text) {
            return descendants()
                    .filter(Button.class::isInstance)
                    .map(Button.class::cast)
                    .filter(button -> text.equalsIgnoreCase(button.getText()))
                    .findFirst()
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

    private static void setCurrent(SecurityAdvisoryService service,
                                   SecurityAdvisoryType type,
                                   SecurityAdvisoryContent content,
                                   SecurityAdvisorySigner signer) {
        when(service.getSecurityAdvisory(type)).thenReturn(Optional.of(new SecurityAdvisory("BTC_REGTEST", 7, content)));
        when(service.getSecurityAdvisoryId(type)).thenReturn(Optional.of(CURRENT_ID));
        when(service.getSigner(type)).thenReturn(Optional.of(signer));
    }

    private static SecurityAdvisorySignerWindow createPublisher() {
        return createPublisher(null);
    }

    private static SecurityAdvisorySignerWindow createPublisher(Pane mainWindow) {
        return new SecurityAdvisorySignerWindow(createService(), new SecurityAdvisorySigners(new Config()), createUser(new Cookie()), false) {
            {
                owner = mainWindow;
            }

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
