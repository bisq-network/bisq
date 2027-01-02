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

import bisq.desktop.components.BisqScrollPane;
import bisq.desktop.main.MainView;
import bisq.desktop.main.overlays.Overlay;
import bisq.desktop.util.Layout;

import bisq.common.UserThread;

import com.google.common.annotations.VisibleForTesting;

import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import javafx.geometry.HPos;
import javafx.geometry.Insets;

import javafx.beans.property.ReadOnlyDoubleProperty;
import javafx.beans.value.ChangeListener;

import javax.annotation.Nullable;

/**
 * A window which gets as high as its content, up to the height of the main window, and scrolls only if that is not enough.
 */
abstract class ScrollingWindow<T extends Overlay<T>> extends Overlay<T> {
    protected final VBox content = new VBox(10);
    private ScrollPane scrollPane;
    // Null without a main window
    @Nullable
    private ReadOnlyDoubleProperty mainWindowHeight;
    private final ChangeListener<Number> mainWindowHeightListener =
            (observable, oldValue, newValue) -> onMainWindowHeightChanged(newValue.doubleValue());
    private final ChangeListener<Number> contentHeightListener =
            (observable, oldValue, newValue) -> requestResize();

    protected abstract void addContent();

    @Override
    public void show() {
        createGridPane();
        gridPane.setPadding(new Insets(32, 64, 32, 64));
        gridPane.getColumnConstraints().remove(1);
        gridPane.getColumnConstraints().get(0).setHalignment(HPos.LEFT);

        scrollPane = new BisqScrollPane();
        scrollPane.setContent(gridPane);
        scrollPane.setFitToWidth(true);
        addHeightListeners();
        scrollPane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);

        addHeadLine();
        GridPane.setRowIndex(content, ++rowIndex);
        gridPane.getChildren().add(content);
        addContent();
        applyStyles();
        display();
    }

    @Override
    protected Region getRootContainer() {
        return scrollPane;
    }

    // The window gets as high as its content, up to the height of the main window. The content can change while the
    // window is open.
    private void addHeightListeners() {
        mainWindowHeight = getMainWindowHeight();
        if (mainWindowHeight == null) {
            scrollPane.setMaxHeight(getMaxHeight(0));
        } else {
            scrollPane.setMaxHeight(getMaxHeight(mainWindowHeight.get()));
            mainWindowHeight.addListener(mainWindowHeightListener);
        }
        gridPane.heightProperty().addListener(contentHeightListener);
    }

    @VisibleForTesting
    @Nullable
    ReadOnlyDoubleProperty getMainWindowHeight() {
        if (owner == null) {
            owner = MainView.getRootContainer();
        }
        return owner == null || owner.getScene() == null ? null : owner.getScene().heightProperty();
    }

    private void onMainWindowHeightChanged(double height) {
        scrollPane.setMaxHeight(getMaxHeight(height));
        requestResize();
    }

    @VisibleForTesting
    static double getMaxHeight(double mainWindowHeight) {
        return Math.max(mainWindowHeight, Layout.MIN_WINDOW_HEIGHT) - 3 * Layout.PADDING_WINDOW;
    }

    @VisibleForTesting
    void requestResize() {
        UserThread.execute(this::resize);
    }

    private void resize() {
        if (stage != null && stage.isShowing()) {
            // The scroll pane itself would not consider that the texts wrap
            scrollPane.setPrefHeight(gridPane.prefHeight(width));
            stage.sizeToScene();
            layout();
        }
    }

    @Override
    protected void cleanup() {
        super.cleanup();

        if (mainWindowHeight != null) {
            mainWindowHeight.removeListener(mainWindowHeightListener);
        }
        gridPane.heightProperty().removeListener(contentHeightListener);
    }

    @Override
    protected void setupKeyHandler(Scene scene) {
        scene.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ESCAPE) {
                event.consume();
                doClose();
            }
        });
    }

    protected Label addLabel() {
        Label label = createLabel("");
        label.managedProperty().bind(label.textProperty().isNotEmpty());
        content.getChildren().add(label);
        return label;
    }

    protected static Label createLabel(String text) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.setMinHeight(Region.USE_PREF_SIZE);
        return label;
    }
}
