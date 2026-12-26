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

package bisq.desktop.main.notices;

import bisq.core.locale.Res;
import bisq.core.notice.NoticeDecisionService;

import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

import java.util.EnumSet;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

class NoticeChoicesWindowTest {
    private int closed;

    @BeforeAll
    static void setUp() {
        Res.setup();
    }

    // The first start asks until the user has answered. The escape key closes only what a button can close.
    @Test
    void theEscapeKeyClosesOnlyAWindowWhichCanBeCanceled() {
        KeyEvent escape = new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE, false, false, false, false);

        window(false).onKeyPressed(escape);
        assertEquals(0, closed);

        window(true).onKeyPressed(escape);
        assertEquals(1, closed);
    }

    private NoticeChoicesWindow window(boolean isCancelable) {
        return new NoticeChoicesWindow(EnumSet.allOf(NoticePresentation.Choice.class),
                mock(NoticeDecisionService.class),
                isCancelable,
                (banListAccepted, arrivalChoice, askAgain) -> {
                }) {
            @Override
            protected void doClose() {
                closed++;
            }
        };
    }
}
