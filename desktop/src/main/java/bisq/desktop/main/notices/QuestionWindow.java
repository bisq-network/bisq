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

import bisq.desktop.components.AutoTooltipRadioButton;
import bisq.desktop.main.overlays.popups.Popup;

import bisq.core.locale.Res;

import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.KeyCode;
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
 * A window with questions which have two answers each. The user can save only when every question is answered, and
 * no answer is preselected for a question which the user has not answered before. The second answer is the riskier
 * one and shows a warning.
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

    protected void addText(String text) {
        addParagraph(label(text, 0));
    }

    protected void addParagraph(Node node) {
        VBox.setMargin(node, new Insets(content.getChildren().isEmpty() ? 0 : 12, 0, 0, 0));
        content.getChildren().add(node);
    }

    protected ToggleGroup addQuestion(String firstAnswer, String secondAnswer, @Nullable Boolean isFirstSelected) {
        ToggleGroup group = new ToggleGroup();
        RadioButton first = answer(firstAnswer, group, true);
        RadioButton second = answer(secondAnswer, group, false);
        if (isFirstSelected != null) {
            group.selectToggle(isFirstSelected ? first : second);
        }
        Label warning = label(Res.get("notice.reducedSupport"), ANSWER_INDENT);
        warning.getStyleClass().add("error-text");
        warning.visibleProperty().bind(second.selectedProperty());
        warning.managedProperty().bind(warning.visibleProperty());
        second.selectedProperty().addListener((observable, oldValue, newValue) -> resize());
        content.getChildren().addAll(first, second, warning);
        questions.add(group);
        return group;
    }

    static boolean isFirstSelected(ToggleGroup group) {
        return Boolean.TRUE.equals(group.getSelectedToggle().getUserData());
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
        actionButton.disableProperty().bind(isAnyUnanswered(questions));
    }

    // The enter key would discard the answers
    @Override
    protected void setupKeyHandler(Scene scene) {
        scene.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ESCAPE) {
                event.consume();
                doClose();
            }
        });
    }

    private RadioButton answer(String text, ToggleGroup group, boolean isFirst) {
        RadioButton radioButton = new AutoTooltipRadioButton(text);
        radioButton.setToggleGroup(group);
        radioButton.setUserData(isFirst);
        VBox.setMargin(radioButton, new Insets(4, 0, 0, ANSWER_INDENT));
        return radioButton;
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
