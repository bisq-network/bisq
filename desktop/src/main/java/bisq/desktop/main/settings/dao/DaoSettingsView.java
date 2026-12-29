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

package bisq.desktop.main.settings.dao;

import bisq.desktop.app.BisqApp;
import bisq.desktop.common.view.ActivatableView;
import bisq.desktop.common.view.FxmlView;
import bisq.desktop.components.AutoTooltipButton;
import bisq.desktop.components.AutoTooltipSlideToggleButton;
import bisq.desktop.components.InputTextField;
import bisq.desktop.components.PasswordTextField;
import bisq.desktop.components.TitledGroupBg;
import bisq.desktop.main.overlays.popups.Popup;
import bisq.desktop.util.GUIUtil;
import bisq.desktop.util.Layout;

import bisq.core.dao.DaoFacade;
import bisq.core.dao.burningman.accounting.BurningManAccountingService;
import bisq.core.locale.Res;
import bisq.core.user.DontShowAgainLookup;
import bisq.core.user.Preferences;
import bisq.core.util.FormattingUtils;
import bisq.core.util.ParsingUtils;
import bisq.core.util.validation.InputValidator;

import bisq.common.UserThread;
import bisq.common.app.DevEnv;
import bisq.common.config.Config;

import javax.inject.Inject;
import javax.inject.Named;

import javafx.fxml.FXML;

import javafx.scene.control.Button;
import javafx.scene.control.Separator;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import javafx.geometry.HPos;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;

import javafx.beans.value.ChangeListener;

import java.math.BigDecimal;

import java.util.concurrent.TimeUnit;

import static bisq.desktop.util.FormBuilder.addButton;
import static bisq.desktop.util.FormBuilder.addInputTextField;
import static bisq.desktop.util.FormBuilder.addSlideToggleButton;
import static bisq.desktop.util.FormBuilder.addTitledGroupBg;
import static com.google.common.base.Preconditions.checkArgument;

@FxmlView
public class DaoSettingsView extends ActivatableView<GridPane, Void> {
    private final Preferences preferences;
    private final DaoFacade daoFacade;
    private final BurningManAccountingService burningManAccountingService;
    private final boolean isBmFullNodeFromOptions;
    private final boolean daoFullModeFromOptionsSet;

    @FXML
    private GridPane leftGridPane, rightGridPane;

    private InputTextField bsqAverageTrimThresholdTextField, bsqOfferPriceRangeFactorTextField;
    private InputTextField rpcUserTextField, blockNotifyPortTextField;
    private PasswordTextField rpcPwTextField;
    private ToggleButton fullModeDaoMonitorToggleButton, isDaoFullNodeToggleButton;
    private ToggleButton processBurningManAccountingDataToggleButton, isFullBMAccountingDataNodeToggleButton;
    private Button resyncDaoFromResourcesButton, resyncDaoFromGenesisButton;
    private Button resyncBMAccFromResourcesButton, resyncBMAccFromScratchButton;
    private TitledGroupBg daoFullNodeTitledGroupBg, burningManTitledGroupBg;
    private VBox rpcFieldsBox, bmControlsBox;

    private ChangeListener<String> bsqAverageTrimThresholdListener, bsqOfferPriceRangeFactorListener;
    private ChangeListener<String> rpcUserListener, rpcPwListener, blockNotifyPortListener;
    private ChangeListener<Boolean> bsqAverageTrimThresholdFocusedListener, bsqOfferPriceRangeFactorFocusedListener;

    private int leftGridRow = 0;
    private int rightGridRow = 0;

    @Inject
    public DaoSettingsView(Preferences preferences,
                           DaoFacade daoFacade,
                           Config config,
                           BurningManAccountingService burningManAccountingService,
                           @Named(Config.IS_BM_FULL_NODE) boolean isBmFullNodeFromOptions,
                           @Named(Config.RPC_USER) String rpcUser,
                           @Named(Config.RPC_PASSWORD) String rpcPassword,
                           @Named(Config.RPC_BLOCK_NOTIFICATION_PORT) int rpcBlockNotificationPort) {
        this.preferences = preferences;
        this.daoFacade = daoFacade;
        this.burningManAccountingService = burningManAccountingService;
        this.isBmFullNodeFromOptions = isBmFullNodeFromOptions;
        this.daoFullModeFromOptionsSet = config.fullDaoNodeOptionSetExplicitly &&
                rpcUser != null && !rpcUser.isEmpty() &&
                rpcPassword != null && !rpcPassword.isEmpty() &&
                rpcBlockNotificationPort > Config.UNSPECIFIED_PORT;
    }

    @Override
    public void initialize() {
        initializeBsqPricing();
        initializeDaoStateOptions();
        initializeSeparator();
        initializeDaoFullNode();
        initializeBurningManAccounting();
    }

    @Override
    protected void activate() {
        bsqAverageTrimThresholdTextField.setText(FormattingUtils.formatToPercentWithSymbol(
                preferences.getBsqAverageTrimThreshold()));
        bsqAverageTrimThresholdTextField.textProperty().addListener(bsqAverageTrimThresholdListener);
        bsqAverageTrimThresholdTextField.focusedProperty().addListener(bsqAverageTrimThresholdFocusedListener);

        bsqOfferPriceRangeFactorTextField.setText(formatFactor(preferences.getBsqOfferPriceRangeFactor()));
        bsqOfferPriceRangeFactorTextField.textProperty().addListener(bsqOfferPriceRangeFactorListener);
        bsqOfferPriceRangeFactorTextField.focusedProperty().addListener(bsqOfferPriceRangeFactorFocusedListener);

        fullModeDaoMonitorToggleButton.setSelected(preferences.isUseFullModeDaoMonitor());
        fullModeDaoMonitorToggleButton.setOnAction(e -> {
            preferences.setUseFullModeDaoMonitor(fullModeDaoMonitorToggleButton.isSelected());
            if (fullModeDaoMonitorToggleButton.isSelected()) {
                String key = "fullModeDaoMonitor";
                if (DontShowAgainLookup.showAgain(key)) {
                    if (DevEnv.isIgnorePopupsInDevMode()) {
                        return;
                    }
                    new Popup().information(Res.get("setting.preferences.dao.fullModeDaoMonitor.popup"))
                            .width(1000)
                            .dontShowAgainId(key)
                            .closeButtonText(Res.get("shared.iUnderstand"))
                            .show();
                }
            }
        });

        resyncDaoFromResourcesButton.setOnAction(e -> {
            try {
                daoFacade.removeAndBackupAllDaoData();
                new Popup().attention(Res.get("setting.preferences.dao.resyncFromResources.popup"))
                        .useShutDownButton()
                        .hideCloseButton()
                        .show();
            } catch (Throwable t) {
                log.error(t.toString(), t);
                new Popup().error(t.toString()).show();
            }
        });

        resyncDaoFromGenesisButton.setOnAction(e ->
                new Popup().attention(Res.get("setting.preferences.dao.resyncFromGenesis.popup"))
                        .actionButtonText(Res.get("setting.preferences.dao.resyncFromGenesis.resync"))
                        .onAction(() -> daoFacade.resyncDaoStateFromGenesis(BisqApp.getShutDownHandler()))
                        .closeButtonText(Res.get("shared.cancel"))
                        .show());

        boolean isDaoModeEnabled = isDaoModeEnabled();
        isDaoFullNodeToggleButton.setSelected(isDaoModeEnabled);

        String rpcUser = preferences.getRpcUser();
        String rpcPw = preferences.getRpcPw();
        int blockNotifyPort = preferences.getBlockNotifyPort();
        boolean rpcDataFromPrefSet = rpcUser != null && !rpcUser.isEmpty() &&
                rpcPw != null && !rpcPw.isEmpty() &&
                blockNotifyPort > 0;
        if (!daoFullModeFromOptionsSet && !rpcDataFromPrefSet) {
            log.warn("You have full DAO node selected but have not provided the rpc username, password and " +
                    "block notify port. We reset daoFullNode to false");
            isDaoFullNodeToggleButton.setSelected(false);
        }
        rpcUserTextField.setText(rpcUser);
        rpcPwTextField.setText(rpcPw);
        blockNotifyPortTextField.setText(blockNotifyPort > 0 ? String.valueOf(blockNotifyPort) : "");
        updateDaoFields();

        isDaoFullNodeToggleButton.setOnAction(e -> {
            String key = "daoFullModeInfoShown";
            if (isDaoFullNodeToggleButton.isSelected() && preferences.showAgain(key)) {
                String url = "https://bisq.network/docs/dao-full-node";
                new Popup().backgroundInfo(Res.get("setting.preferences.dao.fullNodeInfo", url))
                        .onAction(() -> GUIUtil.openWebPage(url))
                        .actionButtonText(Res.get("setting.preferences.dao.fullNodeInfo.ok"))
                        .closeButtonText(Res.get("setting.preferences.dao.fullNodeInfo.cancel"))
                        .onClose(() -> UserThread.execute(() -> {
                            isDaoFullNodeToggleButton.setSelected(false);
                            updateDaoFields();
                        }))
                        .dontShowAgainId(key)
                        .width(800)
                        .show();
            }
            updateDaoFields();
        });

        rpcUserTextField.textProperty().addListener(rpcUserListener);
        rpcPwTextField.textProperty().addListener(rpcPwListener);
        blockNotifyPortTextField.textProperty().addListener(blockNotifyPortListener);

        boolean processBmAccounting = preferences.isProcessBurningManAccountingData();
        processBurningManAccountingDataToggleButton.setSelected(processBmAccounting);
        updateBurningManFields(processBmAccounting);
        processBurningManAccountingDataToggleButton.setOnAction(e -> {
            boolean selected = processBurningManAccountingDataToggleButton.isSelected();
            if (selected != preferences.isProcessBurningManAccountingData()) {
                new Popup().information(Res.get("settings.net.needRestart"))
                        .actionButtonText(Res.get("shared.applyAndShutDown"))
                        .onAction(() -> {
                            preferences.setProcessBurningManAccountingData(selected);
                            UserThread.runAfter(BisqApp.getShutDownHandler(), 500, TimeUnit.MILLISECONDS);
                        })
                        .closeButtonText(Res.get("shared.cancel"))
                        .onClose(() -> processBurningManAccountingDataToggleButton.setSelected(!selected))
                        .show();
            }
        });

        boolean isFullBMAccountingNode = (isBmFullNodeFromOptions || preferences.isFullBMAccountingNode()) && isDaoModeEnabled;
        preferences.setFullBMAccountingNode(isFullBMAccountingNode);
        isFullBMAccountingDataNodeToggleButton.setSelected(isFullBMAccountingNode);
        isFullBMAccountingDataNodeToggleButton.setOnAction(e -> {
            if (isFullBMAccountingDataNodeToggleButton.isSelected()) {
                if (isDaoModeEnabled()) {
                    new Popup().attention(Res.get("setting.preferences.dao.useFullBMAccountingNode.enabledDaoMode.popup"))
                            .actionButtonText(Res.get("shared.yes"))
                            .onAction(() -> {
                                preferences.setFullBMAccountingNode(true);
                                UserThread.runAfter(BisqApp.getShutDownHandler(), 500, TimeUnit.MILLISECONDS);
                            })
                            .closeButtonText(Res.get("shared.cancel"))
                            .onClose(() -> isFullBMAccountingDataNodeToggleButton.setSelected(false))
                            .show();
                } else {
                    new Popup().attention(Res.get("setting.preferences.dao.useFullBMAccountingNode.noDaoMode.popup"))
                            .actionButtonText(Res.get("shared.ok"))
                            .onAction(() -> isFullBMAccountingDataNodeToggleButton.setSelected(false))
                            .onClose(() -> isFullBMAccountingDataNodeToggleButton.setSelected(false))
                            .show();
                }
            } else {
                preferences.setFullBMAccountingNode(false);
            }
        });

        resyncBMAccFromScratchButton.setOnAction(e ->
                new Popup().attention(Res.get("setting.preferences.dao.resyncBMAccFromScratch.popup"))
                        .actionButtonText(Res.get("setting.preferences.dao.resyncBMAccFromScratch.resync"))
                        .onAction(() -> burningManAccountingService.resyncAccountingDataFromScratch(BisqApp.getShutDownHandler()))
                        .closeButtonText(Res.get("shared.cancel"))
                        .show());

        resyncBMAccFromResourcesButton.setOnAction(e ->
                new Popup().attention(Res.get("setting.preferences.dao.resyncBMAccFromResources.popup"))
                        .actionButtonText(Res.get("setting.preferences.dao.resyncBMAccFromResources.resync"))
                        .onAction(() -> {
                            burningManAccountingService.resyncAccountingDataFromResources();
                            UserThread.runAfter(BisqApp.getShutDownHandler(), 500, TimeUnit.MILLISECONDS);
                        })
                        .closeButtonText(Res.get("shared.cancel"))
                        .show());
    }

    @Override
    protected void deactivate() {
        bsqAverageTrimThresholdTextField.textProperty().removeListener(bsqAverageTrimThresholdListener);
        bsqAverageTrimThresholdTextField.focusedProperty().removeListener(bsqAverageTrimThresholdFocusedListener);
        bsqOfferPriceRangeFactorTextField.textProperty().removeListener(bsqOfferPriceRangeFactorListener);
        bsqOfferPriceRangeFactorTextField.focusedProperty().removeListener(bsqOfferPriceRangeFactorFocusedListener);
        fullModeDaoMonitorToggleButton.setOnAction(null);
        resyncDaoFromResourcesButton.setOnAction(null);
        resyncDaoFromGenesisButton.setOnAction(null);
        isDaoFullNodeToggleButton.setOnAction(null);
        rpcUserTextField.textProperty().removeListener(rpcUserListener);
        rpcPwTextField.textProperty().removeListener(rpcPwListener);
        blockNotifyPortTextField.textProperty().removeListener(blockNotifyPortListener);
        processBurningManAccountingDataToggleButton.setOnAction(null);
        isFullBMAccountingDataNodeToggleButton.setOnAction(null);
        resyncBMAccFromScratchButton.setOnAction(null);
        resyncBMAccFromResourcesButton.setOnAction(null);
    }

    private void initializeBsqPricing() {
        TitledGroupBg titledGroupBg = addTitledGroupBg(leftGridPane, leftGridRow, 2,
                Res.get("setting.preferences.group.bsqPricing"));
        GridPane.setColumnSpan(titledGroupBg, 1);

        bsqAverageTrimThresholdTextField = addInputTextField(leftGridPane, leftGridRow,
                Res.get("setting.preferences.bsqAverageTrimThreshold"), Layout.FIRST_ROW_DISTANCE);
        bsqAverageTrimThresholdTextField.setText(FormattingUtils.formatToPercentWithSymbol(
                preferences.getBsqAverageTrimThreshold()));

        bsqAverageTrimThresholdListener = (observable, oldValue, newValue) -> {
            try {
                double value = ParsingUtils.parsePercentStringToDouble(newValue);
                double maxValue = 0.49;
                checkArgument(value >= 0, "Input must be positive");
                if (value <= maxValue) {
                    preferences.setBsqAverageTrimThreshold(value);
                } else {
                    new Popup().warning(Res.get("setting.preferences.deviationToLarge",
                            maxValue * 100)).show();
                    UserThread.runAfter(() -> bsqAverageTrimThresholdTextField.setText(
                            FormattingUtils.formatToPercentWithSymbol(preferences.getBsqAverageTrimThreshold())),
                            100, TimeUnit.MILLISECONDS);
                }
            } catch (NumberFormatException t) {
                log.error("Exception: {}", t.toString());
                UserThread.runAfter(() -> bsqAverageTrimThresholdTextField.setText(
                        FormattingUtils.formatToPercentWithSymbol(preferences.getBsqAverageTrimThreshold())),
                        100, TimeUnit.MILLISECONDS);
            }
        };
        bsqAverageTrimThresholdFocusedListener = (observable1, oldValue1, newValue1) -> {
            if (oldValue1 && !newValue1) {
                UserThread.runAfter(() -> bsqAverageTrimThresholdTextField.setText(
                        FormattingUtils.formatToPercentWithSymbol(preferences.getBsqAverageTrimThreshold())),
                        100, TimeUnit.MILLISECONDS);
            }
        };

        bsqOfferPriceRangeFactorTextField = addInputTextField(leftGridPane, ++leftGridRow,
                Res.get("setting.preferences.bsqOfferPriceRangeFactor"));
        bsqOfferPriceRangeFactorTextField.setValidator(new InputValidator() {
            @Override
            public ValidationResult validate(String input) {
                ValidationResult result = validateIfNotEmpty(input);
                if (!result.isValid) {
                    return result;
                }
                double factor;
                try {
                    factor = ParsingUtils.parseNumberStringToDouble(input);
                } catch (NumberFormatException e) {
                    return new ValidationResult(false, Res.get("validation.NaN"));
                }
                if (!(factor > 1)) {
                    return new ValidationResult(false, Res.get("validation.inputTooSmall", 1));
                }
                if (factor > Preferences.MAX_BSQ_OFFER_PRICE_RANGE_FACTOR) {
                    return new ValidationResult(false, Res.get("validation.inputTooLarge",
                            formatFactor(Preferences.MAX_BSQ_OFFER_PRICE_RANGE_FACTOR)));
                }
                return result;
            }
        });
        bsqOfferPriceRangeFactorListener = (observable, oldValue, newValue) -> {
            if (!newValue.equals(oldValue) &&
                    bsqOfferPriceRangeFactorTextField.getValidator().validate(newValue).isValid) {
                preferences.setBsqOfferPriceRangeFactor(ParsingUtils.parseNumberStringToDouble(newValue));
            }
        };
        // Shows the stored factor, also when the last input was invalid and was not stored
        bsqOfferPriceRangeFactorFocusedListener = (observable, oldValue, newValue) -> {
            if (oldValue && !newValue) {
                UserThread.runAfter(() -> bsqOfferPriceRangeFactorTextField.setText(formatFactor(
                        preferences.getBsqOfferPriceRangeFactor())), 100, TimeUnit.MILLISECONDS);
            }
        };
    }

    private void initializeDaoStateOptions() {
        TitledGroupBg titledGroupBg = addTitledGroupBg(leftGridPane, ++leftGridRow, 3,
                Res.get("setting.preferences.group.daoState"), Layout.GROUP_DISTANCE);
        GridPane.setColumnSpan(titledGroupBg, 1);

        fullModeDaoMonitorToggleButton = addSlideToggleButton(leftGridPane, leftGridRow,
                Res.get("setting.preferences.dao.fullModeDaoMonitor"), Layout.FIRST_ROW_AND_GROUP_DISTANCE);

        resyncDaoFromResourcesButton = addButton(leftGridPane, ++leftGridRow,
                Res.get("setting.preferences.dao.resyncFromResources.label"), Layout.COMPACT_FIRST_ROW_DISTANCE);
        resyncDaoFromResourcesButton.getStyleClass().add("compact-button");
        resyncDaoFromResourcesButton.setMaxWidth(Double.MAX_VALUE);
        GridPane.setHgrow(resyncDaoFromResourcesButton, Priority.ALWAYS);

        resyncDaoFromGenesisButton = addButton(leftGridPane, ++leftGridRow,
                Res.get("setting.preferences.dao.resyncFromGenesis.label"), 0);
        resyncDaoFromGenesisButton.getStyleClass().add("compact-button");
        resyncDaoFromGenesisButton.setMaxWidth(Double.MAX_VALUE);
        GridPane.setHgrow(resyncDaoFromGenesisButton, Priority.ALWAYS);
    }

    private void initializeSeparator() {
        final Separator separator = new Separator(Orientation.VERTICAL);
        separator.setPadding(new Insets(0, 10, 0, 10));
        GridPane.setColumnIndex(separator, 1);
        GridPane.setHalignment(separator, HPos.CENTER);
        GridPane.setRowIndex(separator, 0);
        GridPane.setRowSpan(separator, GridPane.REMAINING);
        root.getChildren().add(separator);
    }

    private void initializeDaoFullNode() {
        GridPane daoFullNodeGrid = createFullWidthSectionGrid();
        rightGridPane.add(daoFullNodeGrid, 0, rightGridRow++);

        daoFullNodeTitledGroupBg = addTitledGroupBg(daoFullNodeGrid, 0, 1,
                Res.get("setting.preferences.group.daoFullNode"), 0);
        GridPane.setColumnSpan(daoFullNodeTitledGroupBg, 1);

        isDaoFullNodeToggleButton = addSlideToggleButton(daoFullNodeGrid, 0,
                Res.get("setting.preferences.dao.isDaoFullNode"), Layout.FIRST_ROW_DISTANCE);

        rpcUserTextField = new InputTextField();
        rpcUserTextField.setLabelFloat(true);
        rpcUserTextField.setPromptText(Res.get("setting.preferences.dao.rpcUser"));

        rpcPwTextField = new PasswordTextField();
        rpcPwTextField.setPromptText(Res.get("setting.preferences.dao.rpcPw"));
        rpcPwTextField.setMaxWidth(Double.MAX_VALUE);
        VBox.setMargin(rpcPwTextField, new Insets(Layout.FLOATING_LABEL_DISTANCE, 0, 0, 0));

        blockNotifyPortTextField = new InputTextField();
        blockNotifyPortTextField.setLabelFloat(true);
        blockNotifyPortTextField.setPromptText(Res.get("setting.preferences.dao.blockNotifyPort"));
        VBox.setMargin(blockNotifyPortTextField, new Insets(Layout.FLOATING_LABEL_DISTANCE, 0, 0, 0));

        rpcFieldsBox = new VBox(Layout.GRID_GAP, rpcUserTextField, rpcPwTextField, blockNotifyPortTextField);
        rpcFieldsBox.setVisible(false);
        rpcFieldsBox.setManaged(false);
        GridPane.setMargin(rpcFieldsBox, new Insets(Layout.FLOATING_LABEL_DISTANCE, 0, 0, 0));
        daoFullNodeGrid.add(rpcFieldsBox, 0, 1);

        rpcUserListener = (observable, oldValue, newValue) -> preferences.setRpcUser(rpcUserTextField.getText());
        rpcPwListener = (observable, oldValue, newValue) -> preferences.setRpcPw(rpcPwTextField.getText());
        blockNotifyPortListener = (observable, oldValue, newValue) -> {
            try {
                int port = Integer.parseInt(blockNotifyPortTextField.getText());
                preferences.setBlockNotifyPort(port);
            } catch (Throwable ignore) {
                log.warn("Invalid input for blockNotifyPort: {}", blockNotifyPortTextField.getText());
            }
        };
    }

    private void initializeBurningManAccounting() {
        GridPane burningManGrid = createFullWidthSectionGrid();
        rightGridPane.add(burningManGrid, 0, rightGridRow++);
        GridPane.setMargin(burningManGrid, new Insets(Layout.GROUP_DISTANCE, 0, 0, 0));

        boolean enabled = preferences.isProcessBurningManAccountingData();
        burningManTitledGroupBg = addTitledGroupBg(burningManGrid, 0, enabled ? 2 : 1,
                Res.get("setting.preferences.group.burningManAccounting"), 0);
        GridPane.setColumnSpan(burningManTitledGroupBg, 1);

        processBurningManAccountingDataToggleButton = addSlideToggleButton(burningManGrid, 0,
                Res.get("setting.preferences.dao.processBurningManAccountingData"), Layout.FIRST_ROW_DISTANCE);

        isFullBMAccountingDataNodeToggleButton = new AutoTooltipSlideToggleButton();
        isFullBMAccountingDataNodeToggleButton.setText(Res.get("setting.preferences.dao.isFullBMAccountingNode"));

        resyncBMAccFromResourcesButton = new AutoTooltipButton(Res.get("setting.preferences.dao.resyncBMAccFromResources"));
        resyncBMAccFromResourcesButton.getStyleClass().add("compact-button");
        resyncBMAccFromResourcesButton.setMaxWidth(Double.MAX_VALUE);
        VBox.setMargin(resyncBMAccFromResourcesButton, new Insets(Layout.COMPACT_FIRST_ROW_DISTANCE, 0, 0, 0));

        resyncBMAccFromScratchButton = new AutoTooltipButton(Res.get("setting.preferences.dao.resyncBMAccFromScratch"));
        resyncBMAccFromScratchButton.getStyleClass().add("compact-button");
        resyncBMAccFromScratchButton.setMaxWidth(Double.MAX_VALUE);

        bmControlsBox = new VBox(Layout.GRID_GAP,
                isFullBMAccountingDataNodeToggleButton,
                resyncBMAccFromResourcesButton,
                resyncBMAccFromScratchButton);
        bmControlsBox.setVisible(enabled);
        bmControlsBox.setManaged(enabled);
        burningManGrid.add(bmControlsBox, 0, 1);
    }

    private static String formatFactor(double factor) {
        return BigDecimal.valueOf(factor).stripTrailingZeros().toPlainString();
    }

    private boolean isDaoModeEnabled() {
        String rpcUser = preferences.getRpcUser();
        String rpcPw = preferences.getRpcPw();
        int blockNotifyPort = preferences.getBlockNotifyPort();
        boolean rpcDataFromPrefSet = rpcUser != null && !rpcUser.isEmpty() &&
                rpcPw != null && !rpcPw.isEmpty() &&
                blockNotifyPort > 0;
        boolean daoFullModeFromPrefSet = rpcDataFromPrefSet && preferences.isDaoFullNode();
        return daoFullModeFromPrefSet || daoFullModeFromOptionsSet;
    }

    private void updateDaoFields() {
        boolean isDaoFullNode = isDaoFullNodeToggleButton.isSelected();
        GridPane.setRowSpan(daoFullNodeTitledGroupBg, isDaoFullNode ? 2 : 1);
        rpcFieldsBox.setVisible(isDaoFullNode);
        rpcFieldsBox.setManaged(isDaoFullNode);
        preferences.setDaoFullNode(isDaoFullNode);
        if (!isDaoFullNode) {
            rpcUserTextField.clear();
            rpcPwTextField.clear();
            blockNotifyPortTextField.clear();
            preferences.setFullBMAccountingNode(false);
            isFullBMAccountingDataNodeToggleButton.setSelected(false);
        }

        isDaoFullNodeToggleButton.setDisable(daoFullModeFromOptionsSet);
        rpcUserTextField.setDisable(daoFullModeFromOptionsSet);
        rpcPwTextField.setDisable(daoFullModeFromOptionsSet);
        blockNotifyPortTextField.setDisable(daoFullModeFromOptionsSet);
    }

    private void updateBurningManFields(boolean enabled) {
        GridPane.setRowSpan(burningManTitledGroupBg, enabled ? 2 : 1);
        bmControlsBox.setVisible(enabled);
        bmControlsBox.setManaged(enabled);
    }

    private static GridPane createFullWidthSectionGrid() {
        GridPane gridPane = new GridPane();
        gridPane.setHgap(Layout.GRID_GAP);
        gridPane.setVgap(Layout.GRID_GAP);
        ColumnConstraints column = new ColumnConstraints();
        column.setHgrow(Priority.ALWAYS);
        column.setHalignment(HPos.LEFT);
        gridPane.getColumnConstraints().add(column);
        GridPane.setHgrow(gridPane, Priority.ALWAYS);
        return gridPane;
    }
}
