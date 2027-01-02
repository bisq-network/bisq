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
import bisq.core.securityadvisory.NodeSecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryContent;
import bisq.core.securityadvisory.SecurityAdvisoryDecisionService;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.securityadvisory.SecurityAdvisorySigner;
import bisq.core.securityadvisory.SecurityAdvisorySigners;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.SoftwareSecurityAdvisory;
import bisq.core.securityadvisory.TradeSecurityAdvisory;

import bisq.network.p2p.P2PService;

import bisq.common.config.Config;
import bisq.common.util.Utilities;

import javafx.application.Platform;

import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.layout.StackPane;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ChangeListener;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ActiveSecurityAdvisoriesWindowTest {
    private static final SecurityAdvisorySigner SIGNER = new SecurityAdvisorySigners(new Config()).getSigners(SecurityAdvisoryType.SOFTWARE).get(0);
    private static final SecurityAdvisoryEntry DAO_STOP = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.DAO, "");
    private static final SecurityAdvisoryEntry API_STOP = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.API, "");

    private final SecurityAdvisoryService service = mock(SecurityAdvisoryService.class);
    private final SecurityAdvisoryDecisionService decisionService = mock(SecurityAdvisoryDecisionService.class);
    private final P2PService p2PService = mock(P2PService.class);
    private final BooleanProperty initialDataReceived = spy(new SimpleBooleanProperty(true));

    @BeforeAll
    static void setUpTexts() {
        Res.setup();
    }

    @BeforeEach
    void setUp() {
        when(service.hasInitialData()).thenReturn(true);
        when(p2PService.initialDataReceivedProperty()).thenReturn(initialDataReceived);
        when(service.getSecurityAdvisory(any())).thenReturn(Optional.empty());
        when(decisionService.getAnswer(any())).thenReturn(Optional.of(true));
        when(decisionService.isApplied(any(SecurityAdvisoryEntry.class))).thenReturn(true);
    }

    @Test
    void saysIfThereIsNoActiveSecurityAdvisory() throws Exception {
        // The withdrawals of earlier ones
        hold(1, new SoftwareSecurityAdvisory("", "", false, false, false, false, false));
        hold(2, new TradeSecurityAdvisory(List.of(), List.of()));
        hold(3, new NodeSecurityAdvisory(List.of(), List.of(), List.of(), List.of(), List.of()));
        onFxThread(() -> assertEquals(List.of(Res.get("notice.active.none")), getTexts(show())));
    }

    // The node holds only the security advisories of its last run
    @Test
    void saysIfNewerSecurityAdvisoriesCanFollow() throws Exception {
        when(service.hasInitialData()).thenAnswer(invocation -> initialDataReceived.get());
        initialDataReceived.set(false);
        onFxThread(() -> {
            ActiveSecurityAdvisoriesWindow window = show();
            assertEquals(List.of(Res.get("notice.active.none"), Res.get("notice.active.noInitialData")), getTexts(window));

            initialDataReceived.set(true);
            assertEquals(List.of(Res.get("notice.active.none")), getTexts(window));

            @SuppressWarnings("unchecked")
            ArgumentCaptor<ChangeListener<Boolean>> listener = ArgumentCaptor.forClass(ChangeListener.class);
            verify(initialDataReceived).addListener(listener.capture());
            window.cleanup();
            verify(initialDataReceived).removeListener(listener.getValue());
        });
    }

    @Test
    void showsEachSecurityAdvisoryWithItsFieldsTheDecisionAndTheSignerNewestFirst() throws Exception {
        hold(1, new SoftwareSecurityAdvisory("", "", true, false, false, false, false));
        hold(3, new NodeSecurityAdvisory(List.of("mediator.onion:9999"), List.of(), List.of(), List.of(), List.of()));
        hold(2, new TradeSecurityAdvisory(List.of("trader.onion:9999"), List.of()));
        onFxThread(() -> {
            ActiveSecurityAdvisoriesWindow window = show();

            String applied = Res.get("notice.active.applied");
            assertEquals(List.of(
                            Res.get("notice.headline.NODE"),
                            Res.get("notice.node") + "\n- " + Res.get("notice.node.MEDIATOR", 1),
                            Res.get("notice.node.addresses"),
                            applied,
                            SecurityAdvisoryTexts.getSigned(3),
                            SecurityAdvisoryTexts.getFingerprint(SIGNER),
                            Res.get("notice.headline.TRADE"),
                            Res.get("notice.trade") + "\n- " + Res.get("notice.active.TRADER", 1),
                            applied,
                            SecurityAdvisoryTexts.getSigned(2),
                            SecurityAdvisoryTexts.getFingerprint(SIGNER),
                            Res.get("notice.headline.SOFTWARE"),
                            Res.get("notice.software") + "\n- " + Res.get("notice.software.DAO"),
                            applied,
                            SecurityAdvisoryTexts.getSigned(1),
                            SecurityAdvisoryTexts.getFingerprint(SIGNER)),
                    getTexts(window));
            assertTrue(descendants(window).filter(TextArea.class::isInstance).map(TextArea.class::cast)
                    .allMatch(textArea -> textArea.getText().contains("mediator.onion:9999") && !textArea.getText().contains("trader.onion")));
        });
    }

    // The user has nothing to decide about it
    @Test
    void showsAStopWhichDoesNotConcernThisVersion() throws Exception {
        hold(1, new SoftwareSecurityAdvisory("1.10.0", "1.10.1", false, false, false, false, false));
        onFxThread(() -> assertEquals(List.of(Res.get("notice.headline.SOFTWARE"),
                        Res.get("notice.software") +
                                "\n- " + Res.get("notice.active.versionReached.TRADE_BELOW_VERSION", "1.10.0") +
                                "\n- " + Res.get("notice.active.versionReached.DAO_BELOW_VERSION", "1.10.1"),
                        SecurityAdvisoryTexts.getSigned(1),
                        SecurityAdvisoryTexts.getFingerprint(SIGNER)),
                getTexts(show())));
    }

    @Test
    void saysWhetherTheNodeFollowsTheEntries() {
        List<SecurityAdvisoryEntry> entries = List.of(DAO_STOP, API_STOP);
        assertEquals(Optional.of(Res.get("notice.active.applied")), SecurityAdvisoryTexts.getDecision(entries, decisionService));
        when(decisionService.isApplied(API_STOP)).thenReturn(false);
        assertEquals(Optional.of(Res.get("notice.active.partlyApplied")), SecurityAdvisoryTexts.getDecision(entries, decisionService));
        when(decisionService.isApplied(DAO_STOP)).thenReturn(false);
        assertEquals(Optional.of(Res.get("notice.active.declined")), SecurityAdvisoryTexts.getDecision(entries, decisionService));
        when(decisionService.getAnswer(DAO_STOP)).thenReturn(Optional.empty());
        assertEquals(Optional.of(Res.get("notice.active.pending")), SecurityAdvisoryTexts.getDecision(entries, decisionService));
        for (String key : List.of("headline", "none", "noInitialData", "applied", "partlyApplied", "declined", "pending", "TRADER", "PAYMENT_ACCOUNT",
                "versionReached.TRADE_BELOW_VERSION", "versionReached.DAO_BELOW_VERSION")) {
            assertFalse(Res.get("notice.active." + key).startsWith("notice."), key);
        }
    }

    @Test
    void followsTheChangesUntilItIsClosed() throws Exception {
        onFxThread(() -> {
            ActiveSecurityAdvisoriesWindow window = show();
            ArgumentCaptor<Runnable> listener = ArgumentCaptor.forClass(Runnable.class);
            verify(decisionService).addListener(listener.capture());

            hold(1, new SoftwareSecurityAdvisory("", "", true, false, false, false, false));
            listener.getValue().run();
            assertTrue(getTexts(window).contains(Res.get("notice.headline.SOFTWARE")));
            assertFalse(getTexts(window).contains(Res.get("notice.active.none")));

            window.cleanup();
            verify(decisionService).removeListener(listener.getValue());
        });
    }

    private void hold(long date, SecurityAdvisoryContent content) {
        when(service.getSecurityAdvisory(content.getType())).thenReturn(Optional.of(new SecurityAdvisory("BTC_REGTEST", date, content)));
        when(service.getSigner(content.getType())).thenReturn(Optional.of(SIGNER));
    }

    private ActiveSecurityAdvisoriesWindow show() {
        StackPane mainWindow = new StackPane();
        new Scene(mainWindow);
        ActiveSecurityAdvisoriesWindow window = new ActiveSecurityAdvisoriesWindow(service, decisionService, p2PService) {
            {
                owner = mainWindow;
            }

            @Override
            public void display() {
                // Build the real controls without opening a modal stage.
            }
        };
        window.show();
        return window;
    }

    // Without the headline of the window and its icon
    private static List<String> getTexts(ActiveSecurityAdvisoriesWindow window) {
        return descendants(window.content)
                .filter(Label.class::isInstance)
                .map(node -> ((Label) node).getText())
                .filter(text -> text != null && !text.isEmpty())
                .toList();
    }

    private static Stream<Node> descendants(ActiveSecurityAdvisoriesWindow window) {
        return descendants(((ScrollPane) window.getRootContainer()).getContent());
    }

    private static Stream<Node> descendants(Node node) {
        Stream<Node> children = node instanceof Parent parent ?
                parent.getChildrenUnmodifiable().stream().flatMap(ActiveSecurityAdvisoriesWindowTest::descendants) :
                Stream.empty();
        return Stream.concat(Stream.of(node), children);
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
