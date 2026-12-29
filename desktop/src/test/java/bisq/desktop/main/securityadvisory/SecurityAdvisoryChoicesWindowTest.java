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

import bisq.desktop.app.BisqApp;

import bisq.core.locale.Res;
import bisq.core.securityadvisory.SecurityAdvisoryDecisionService;

import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

import java.util.EnumSet;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.mockito.MockedStatic;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

class SecurityAdvisoryChoicesWindowTest {
    private int closed;

    @BeforeAll
    static void setUp() {
        Res.setup();
    }

    // The first start asks until the user has answered. Its window blocks the main window, so it offers to stop the
    // application instead.
    @Test
    void aWindowWhichCannotBeCanceledShutsDownTheApplicationWhenItIsClosed() {
        AtomicInteger shutDowns = new AtomicInteger();
        try (MockedStatic<BisqApp> bisqApp = mockStatic(BisqApp.class)) {
            bisqApp.when(BisqApp::getShutDownHandler).thenReturn((Runnable) shutDowns::incrementAndGet);

            TestWindow window = new TestWindow(false);
            assertEquals(Optional.of(Res.get("shared.shutDown")), window.getCloseButtonText());
            window.close();
            assertEquals(1, shutDowns.get());

            window = new TestWindow(true);
            assertEquals(Optional.of(Res.get("shared.cancel")), window.getCloseButtonText());
            window.close();
            assertEquals(1, shutDowns.get());
        }
    }

    // The escape key would shut down the application
    @Test
    void theEscapeKeyClosesOnlyAWindowWhichCanBeCanceled() {
        KeyEvent escape = new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE, false, false, false, false);

        new TestWindow(false).onKeyPressed(escape);
        assertEquals(0, closed);

        new TestWindow(true).onKeyPressed(escape);
        assertEquals(1, closed);
    }

    private class TestWindow extends SecurityAdvisoryChoicesWindow {
        private TestWindow(boolean isCancelable) {
            super(EnumSet.allOf(SecurityAdvisoryPresentation.Choice.class),
                    mock(SecurityAdvisoryDecisionService.class),
                    isCancelable,
                    (banListAccepted, arrivalChoice, askAgain) -> {
                    });
        }

        // The text of the button, if the window has one
        private Optional<String> getCloseButtonText() {
            return hideCloseButton ? Optional.empty() : Optional.of(closeButtonText);
        }

        private void close() {
            super.doClose();
        }

        @Override
        protected void doClose() {
            closed++;
        }
    }
}
