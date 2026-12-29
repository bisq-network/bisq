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

package bisq.desktop.main.settings.wallet;

import bisq.desktop.common.view.ActivatableView;
import bisq.desktop.common.view.FxmlView;
import bisq.desktop.components.InputTextField;
import bisq.desktop.components.TitledGroupBg;
import bisq.desktop.main.overlays.popups.Popup;
import bisq.desktop.main.overlays.windows.EditCustomExplorerWindow;
import bisq.desktop.util.Layout;
import bisq.desktop.util.validation.BtcValidator;

import bisq.core.btc.wallet.Restrictions;
import bisq.core.locale.Res;
import bisq.core.provider.fee.FeeService;
import bisq.core.user.Preferences;
import bisq.core.util.FormattingUtils;
import bisq.core.util.ParsingUtils;
import bisq.core.util.coin.CoinFormatter;
import bisq.core.util.validation.IntegerValidator;

import bisq.common.util.Tuple2;
import bisq.common.util.Tuple3;

import org.bitcoinj.core.Coin;

import javax.inject.Inject;
import javax.inject.Named;

import javafx.fxml.FXML;

import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

import javafx.geometry.HPos;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;

import javafx.beans.value.ChangeListener;

import javafx.util.Duration;

import static bisq.desktop.util.FormBuilder.addInputTextField;
import static bisq.desktop.util.FormBuilder.addSlideToggleButton;
import static bisq.desktop.util.FormBuilder.addTextFieldWithEditButton;
import static bisq.desktop.util.FormBuilder.addTitledGroupBg;
import static bisq.desktop.util.FormBuilder.addTopLabelInputTextFieldSlideToggleButton;
import static com.google.common.base.Preconditions.checkArgument;

@FxmlView
public class WalletSettingsView extends ActivatableView<GridPane, Void> {
    private final Preferences preferences;
    private final FeeService feeService;
    private final CoinFormatter formatter;

    @FXML
    private GridPane leftGridPane, rightGridPane;

    private InputTextField transactionFeeInputTextField, ignoreDustThresholdInputTextField,
            coldStorageReminderThresholdInputTextField;
    private ToggleButton useCustomFee, useBitcoinUrisToggle;
    private TextField btcExplorerTextField, bsqExplorerTextField;
    private Button editCustomBtcExplorer, editCustomBsqExplorer;

    private ChangeListener<Boolean> useCustomFeeCheckboxListener, transactionFeeFocusedListener;
    private ChangeListener<Number> transactionFeeChangeListener;
    private ChangeListener<String> ignoreDustThresholdListener, coldStorageReminderThresholdListener;

    private int leftGridRow = 0;
    private int rightGridRow = 0;

    @Inject
    public WalletSettingsView(Preferences preferences,
                              FeeService feeService,
                              @Named(FormattingUtils.BTC_FORMATTER_KEY) CoinFormatter formatter) {
        this.preferences = preferences;
        this.feeService = feeService;
        this.formatter = formatter;
    }

    @Override
    public void initialize() {
        initializeWalletOptions();
        initializeSeparator();
        initializeBlockExplorers();
    }

    @Override
    protected void activate() {
        boolean useCustomWithdrawalTxFee = preferences.isUseCustomWithdrawalTxFee();
        useCustomFee.setSelected(useCustomWithdrawalTxFee);

        transactionFeeInputTextField.setEditable(useCustomWithdrawalTxFee);
        if (!useCustomWithdrawalTxFee) {
            transactionFeeInputTextField.setText(String.valueOf(feeService.getTxFeePerVbyte().value));
            feeService.feeUpdateCounterProperty().addListener(transactionFeeChangeListener);
        }
        transactionFeeInputTextField.setText(String.valueOf(getTxFeeForWithdrawalPerVbyte().value));
        transactionFeeInputTextField.focusedProperty().addListener(transactionFeeFocusedListener);
        useCustomFee.selectedProperty().addListener(useCustomFeeCheckboxListener);

        ignoreDustThresholdInputTextField.setText(String.valueOf(preferences.getIgnoreDustThreshold()));
        ignoreDustThresholdInputTextField.textProperty().addListener(ignoreDustThresholdListener);

        coldStorageReminderThresholdInputTextField.setText(formatter.formatCoin(
                Coin.valueOf(preferences.getColdStorageReminderThreshold())));
        coldStorageReminderThresholdInputTextField.textProperty().addListener(coldStorageReminderThresholdListener);

        useBitcoinUrisToggle.setSelected(preferences.isUseBitcoinUrisInQrCodes());
        useBitcoinUrisToggle.setOnAction(e ->
                preferences.setUseBitcoinUrisInQrCodes(useBitcoinUrisToggle.isSelected()));

        btcExplorerTextField.setText(preferences.getBlockChainExplorer().getName());
        bsqExplorerTextField.setText(preferences.getBsqBlockChainExplorer().getName());

        editCustomBtcExplorer.setOnAction(e -> {
            EditCustomExplorerWindow urlWindow = new EditCustomExplorerWindow("BTC",
                    preferences.getBlockChainExplorer(), preferences.getBlockChainExplorers());
            urlWindow
                    .actionButtonText(Res.get("shared.save"))
                    .onAction(() -> {
                        preferences.setBlockChainExplorer(urlWindow.getEditedBlockChainExplorer());
                        btcExplorerTextField.setText(preferences.getBlockChainExplorer().getName());
                    })
                    .closeButtonText(Res.get("shared.cancel"))
                    .onClose(urlWindow::hide)
                    .show();
        });

        editCustomBsqExplorer.setOnAction(e -> {
            EditCustomExplorerWindow urlWindow = new EditCustomExplorerWindow("BSQ",
                    preferences.getBsqBlockChainExplorer(), preferences.getBsqBlockChainExplorers());
            urlWindow
                    .actionButtonText(Res.get("shared.save"))
                    .onAction(() -> {
                        preferences.setBsqBlockChainExplorer(urlWindow.getEditedBlockChainExplorer());
                        bsqExplorerTextField.setText(preferences.getBsqBlockChainExplorer().getName());
                    })
                    .closeButtonText(Res.get("shared.cancel"))
                    .onClose(urlWindow::hide)
                    .show();
        });
    }

    @Override
    protected void deactivate() {
        transactionFeeInputTextField.focusedProperty().removeListener(transactionFeeFocusedListener);
        // A tab switch can detach the field before JavaFX transfers focus.
        if (transactionFeeInputTextField.isFocused() && transactionFeeInputTextField.isEditable()) {
            applyWithdrawalFee();
        }
        if (transactionFeeChangeListener != null) {
            feeService.feeUpdateCounterProperty().removeListener(transactionFeeChangeListener);
        }
        useCustomFee.selectedProperty().removeListener(useCustomFeeCheckboxListener);
        ignoreDustThresholdInputTextField.textProperty().removeListener(ignoreDustThresholdListener);
        coldStorageReminderThresholdInputTextField.textProperty().removeListener(coldStorageReminderThresholdListener);
        useBitcoinUrisToggle.setOnAction(null);
        editCustomBtcExplorer.setOnAction(null);
        editCustomBsqExplorer.setOnAction(null);
    }

    private void initializeWalletOptions() {
        TitledGroupBg titledGroupBg = addTitledGroupBg(leftGridPane, leftGridRow, 4,
                Res.get("setting.preferences.group.walletOptions"));
        GridPane.setColumnSpan(titledGroupBg, 1);

        Tuple3<Label, InputTextField, ToggleButton> tuple = addTopLabelInputTextFieldSlideToggleButton(
                leftGridPane, leftGridRow,
                Res.get("setting.preferences.txFee"),
                Res.get("setting.preferences.useCustomValue"));
        GridPane.setMargin(tuple.second.getParent(),
                new Insets(Layout.FIRST_ROW_DISTANCE + Layout.FLOATING_LABEL_DISTANCE, 0, 0, 0));
        transactionFeeInputTextField = tuple.second;
        useCustomFee = tuple.third;

        useCustomFeeCheckboxListener = (observable, oldValue, newValue) -> {
            preferences.setUseCustomWithdrawalTxFee(newValue);
            transactionFeeInputTextField.setEditable(newValue);
            if (!newValue) {
                transactionFeeInputTextField.setText(String.valueOf(feeService.getTxFeePerVbyte().value));
                try {
                    preferences.setWithdrawalTxFeeInVbytes(feeService.getTxFeePerVbyte().value);
                } catch (Exception e) {
                    log.error("Failed to update withdrawal tx fee", e);
                }
            }
            preferences.setUseCustomWithdrawalTxFee(newValue);
        };

        transactionFeeFocusedListener = (o, oldValue, newValue) -> {
            if (oldValue && !newValue) {
                applyWithdrawalFee();
            }
        };
        transactionFeeChangeListener = (observable, oldValue, newValue) ->
                transactionFeeInputTextField.setText(String.valueOf(feeService.getTxFeePerVbyte().value));

        ignoreDustThresholdInputTextField = addInputTextField(leftGridPane, ++leftGridRow,
                Res.get("setting.preferences.ignoreDustThreshold"));
        IntegerValidator validator = new IntegerValidator();
        validator.setMinValue((int) Restrictions.getMinNonDustOutput().value);
        validator.setMaxValue(2000);
        ignoreDustThresholdInputTextField.setValidator(validator);
        ignoreDustThresholdListener = (observable, oldValue, newValue) -> {
            try {
                int value = Integer.parseInt(newValue);
                checkArgument(value >= Restrictions.getMinNonDustOutput().value,
                        "Input must be at least " + Restrictions.getMinNonDustOutput().value);
                checkArgument(value <= 2000,
                        "Input must not be higher than 2000 Satoshis");
                if (!newValue.equals(oldValue)) {
                    preferences.setIgnoreDustThreshold(value);
                }
            } catch (Throwable ignore) {
            }
        };

        coldStorageReminderThresholdInputTextField = addInputTextField(leftGridPane, ++leftGridRow,
                Res.get("setting.preferences.coldStorageReminderThreshold"));
        BtcValidator coldStorageReminderThresholdValidator = new BtcValidator(formatter);
        coldStorageReminderThresholdValidator.setMaxValue(Coin.valueOf(Preferences.MAX_COLD_STORAGE_REMINDER_THRESHOLD));
        coldStorageReminderThresholdInputTextField.setValidator(coldStorageReminderThresholdValidator);
        coldStorageReminderThresholdListener = (observable, oldValue, newValue) -> {
            if (!newValue.equals(oldValue) &&
                    coldStorageReminderThresholdInputTextField.getValidator().validate(newValue).isValid) {
                Coin amountAsCoin = ParsingUtils.parseToCoin(newValue, formatter);
                preferences.setColdStorageReminderThreshold(amountAsCoin.value);
            }
        };

        useBitcoinUrisToggle = addSlideToggleButton(leftGridPane, ++leftGridRow,
                Res.get("setting.preferences.useBitcoinUris"), Layout.COMPACT_FIRST_ROW_DISTANCE);
        Tooltip tooltip = new Tooltip(Res.get("setting.preferences.useBitcoinUris.tooltip"));
        tooltip.setShowDuration(Duration.millis(8000));
        tooltip.setShowDelay(Duration.millis(300));
        tooltip.setHideDelay(Duration.millis(0));
        Tooltip.install(useBitcoinUrisToggle, tooltip);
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

    private void initializeBlockExplorers() {
        TitledGroupBg titledGroupBg = addTitledGroupBg(rightGridPane, rightGridRow, 2,
                Res.get("setting.preferences.group.blockExplorers"));
        GridPane.setColumnSpan(titledGroupBg, 1);

        Tuple2<TextField, Button> btcExp = addTextFieldWithEditButton(rightGridPane, rightGridRow,
                Res.get("setting.preferences.explorer"));
        btcExplorerTextField = btcExp.first;
        editCustomBtcExplorer = btcExp.second;
        btcExplorerTextField.setPrefWidth(Region.USE_COMPUTED_SIZE);
        HBox.setHgrow(btcExplorerTextField, Priority.ALWAYS);
        GridPane.setMargin(btcExplorerTextField.getParent().getParent(),
                new Insets(Layout.FIRST_ROW_DISTANCE + Layout.FLOATING_LABEL_DISTANCE, 0, 0, 0));

        Tuple2<TextField, Button> bsqExp = addTextFieldWithEditButton(rightGridPane, ++rightGridRow,
                Res.get("setting.preferences.explorer.bsq"));
        bsqExplorerTextField = bsqExp.first;
        editCustomBsqExplorer = bsqExp.second;
        bsqExplorerTextField.setPrefWidth(Region.USE_COMPUTED_SIZE);
        HBox.setHgrow(bsqExplorerTextField, Priority.ALWAYS);
    }

    private void applyWithdrawalFee() {
        String estimatedFee = String.valueOf(feeService.getTxFeePerVbyte().value);
        try {
            int withdrawalTxFeePerVbyte = Integer.parseInt(transactionFeeInputTextField.getText());
            final long minFeePerVbyte = feeService.getMinFeePerVByte();
            if (withdrawalTxFeePerVbyte < minFeePerVbyte) {
                new Popup().warning(Res.get("setting.preferences.txFeeMin", minFeePerVbyte)).show();
                transactionFeeInputTextField.setText(estimatedFee);
            } else if (withdrawalTxFeePerVbyte > 5000) {
                new Popup().warning(Res.get("setting.preferences.txFeeTooLarge")).show();
                transactionFeeInputTextField.setText(estimatedFee);
            } else {
                preferences.setWithdrawalTxFeeInVbytes(withdrawalTxFeePerVbyte);
            }
        } catch (NumberFormatException t) {
            log.error(t.toString());
            new Popup().warning(Res.get("validation.integerOnly")).show();
            transactionFeeInputTextField.setText(estimatedFee);
        } catch (Throwable t) {
            log.error(t.toString());
            new Popup().warning(Res.get("validation.inputError", t.getMessage())).show();
            transactionFeeInputTextField.setText(estimatedFee);
        }
    }

    private Coin getTxFeeForWithdrawalPerVbyte() {
        Coin fee = preferences.isUseCustomWithdrawalTxFee() ?
                Coin.valueOf(preferences.getWithdrawalTxFeeInVbytes()) :
                feeService.getTxFeePerVbyte();
        log.info("tx fee = {}", fee.toFriendlyString());
        return fee;
    }
}
