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

import bisq.desktop.components.AutoTooltipRadioButton;
import bisq.desktop.main.overlays.popups.Popup;

import bisq.core.locale.Res;

import com.google.common.annotations.VisibleForTesting;

import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import javafx.geometry.Insets;

import javafx.beans.binding.Bindings;
import javafx.beans.binding.BooleanBinding;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

/**
 * A window with questions. The user can save only when every question is answered, and no answer is preselected for a
 * question which the user has not answered before.
 */
abstract class QuestionWindow extends Popup {
    private static final double CONTENT_WIDTH = 640;
    private static final double ANSWER_INDENT = 20;

    private final List<ToggleGroup> questions = new ArrayList<>();
    private VBox content;
    private boolean isDiscarded;

    QuestionWindow() {
        width = CONTENT_WIDTH + 2 * 64;
    }

    protected abstract void addContent();

    /**
     * Closes the window without an answer, also if it still waits for other popups to close.
     */
    void discard() {
        isDiscarded = true;
        if (stage != null) {
            hide();
        }
    }

    @Override
    public void onReadyForDisplay() {
        if (isDiscarded) {
            onHidden();
            isHiddenProperty.set(true);
        } else {
            super.onReadyForDisplay();
        }
    }

    @Override
    protected void addMessage() {
        content = new VBox(6);
        addContent();
        GridPane.setRowIndex(content, ++rowIndex);
        GridPane.setColumnSpan(content, 2);
        GridPane.setHgrow(content, Priority.ALWAYS);
        gridPane.getChildren().add(content);
    }

    protected Label addText(String text) {
        Label label = label(text, 0);
        addParagraph(label);
        return label;
    }

    protected void addParagraph(Node node) {
        VBox.setMargin(node, new Insets(content.getChildren().isEmpty() ? 0 : 12, 0, 0, 0));
        content.getChildren().add(node);
    }

    /**
     * @param hint shown while the answer is selected
     */
    protected record Answer(Object value, String text, @Nullable String hint, boolean isWarning) {
        Answer(Object value, String text) {
            this(value, text, null, false);
        }

        // Of the answers which reduce the protection of the user
        static Answer withReducedSupport(Object value, String text) {
            return new Answer(value, text, Res.get("notice.reducedSupport"), true);
        }
    }

    /**
     * @param selected the value of the answer which the user has given before
     */
    protected ToggleGroup addQuestion(@Nullable Object selected, List<Answer> answers) {
        ToggleGroup group = new ToggleGroup();
        for (Answer answer : answers) {
            RadioButton radioButton = new AutoTooltipRadioButton(answer.text());
            radioButton.setToggleGroup(group);
            radioButton.setUserData(answer.value());
            VBox.setMargin(radioButton, new Insets(4, 0, 0, ANSWER_INDENT));
            content.getChildren().add(radioButton);
            if (answer.value().equals(selected)) {
                group.selectToggle(radioButton);
            }
            if (answer.hint() != null) {
                addHint(answer, radioButton);
            }
        }
        questions.add(group);
        return group;
    }

    private void addHint(Answer answer, RadioButton radioButton) {
        Label hint = label(answer.hint(), 2 * ANSWER_INDENT);
        if (answer.isWarning()) {
            hint.getStyleClass().add("error-text");
        }
        hint.visibleProperty().bind(radioButton.selectedProperty());
        hint.managedProperty().bind(hint.visibleProperty());
        radioButton.selectedProperty().addListener((observable, oldValue, newValue) -> resize());
        content.getChildren().add(hint);
    }

    static Object getSelected(ToggleGroup group) {
        return group.getSelectedToggle().getUserData();
    }

    static BooleanBinding isAnyUnanswered(List<ToggleGroup> questions) {
        BooleanBinding unanswered = Bindings.createBooleanBinding(() -> false);
        for (ToggleGroup group : questions) {
            unanswered = unanswered.or(group.selectedToggleProperty().isNull());
        }
        return unanswered;
    }

    @Override
    protected void addButtons() {
        super.addButtons();
        // A window without a question informs only
        if (actionButton != null) {
            actionButton.disableProperty().bind(isAnyUnanswered(questions));
        }
    }

    // The enter key would discard the answers, and without a close button the user has to answer
    @Override
    protected void setupKeyHandler(Scene scene) {
        scene.setOnKeyPressed(this::onKeyPressed);
    }

    @VisibleForTesting
    void onKeyPressed(KeyEvent event) {
        if (event.getCode() == KeyCode.ESCAPE && !hideCloseButton) {
            event.consume();
            doClose();
        }
    }

    private void resize() {
        if (stage != null) {
            stage.sizeToScene();
            layout();
        }
    }

    private static Label label(String text, double indent) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.setPrefWidth(CONTENT_WIDTH - indent);
        label.setMinHeight(Region.USE_PREF_SIZE);
        VBox.setMargin(label, new Insets(0, 0, 0, indent));
        return label;
    }
}
