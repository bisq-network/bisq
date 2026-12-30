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

import javafx.scene.control.Toggle;
import javafx.scene.control.ToggleGroup;

import javafx.beans.binding.BooleanBinding;
import javafx.beans.property.SimpleBooleanProperty;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class QuestionWindowTest {
    // No answer is preselected, so the user has to choose one for every question
    @Test
    void theAnswersCanBeSavedOnlyWhenEveryQuestionIsAnswered() {
        ToggleGroup first = new ToggleGroup();
        ToggleGroup second = new ToggleGroup();
        BooleanBinding unanswered = QuestionWindow.isAnyUnanswered(List.of(first, second));
        assertTrue(unanswered.get());

        first.selectToggle(answer(first, true));
        assertTrue(unanswered.get());

        second.selectToggle(answer(second, false));
        assertFalse(unanswered.get());
        assertEquals(true, QuestionWindow.getSelected(first));
        assertEquals(false, QuestionWindow.getSelected(second));
    }

    private static Toggle answer(ToggleGroup group, boolean value) {
        Toggle toggle = mock(Toggle.class);
        when(toggle.getToggleGroup()).thenReturn(group);
        when(toggle.getUserData()).thenReturn(value);
        when(toggle.selectedProperty()).thenReturn(new SimpleBooleanProperty());
        return toggle;
    }
}
