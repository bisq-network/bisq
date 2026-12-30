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

package bisq.desktop.main.settings.trading;

import bisq.desktop.common.view.ActivatableView;
import bisq.desktop.common.view.FxmlView;
import bisq.desktop.components.AutoTooltipSlideToggleButton;
import bisq.desktop.components.InputTextField;
import bisq.desktop.components.TitledGroupBg;
import bisq.desktop.main.overlays.popups.Popup;
import bisq.desktop.util.Layout;
import bisq.desktop.util.validation.BtcValidator;

import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.offer.OfferFilterService;
import bisq.core.payment.PaymentAccount;
import bisq.core.payment.TradeLimits;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.user.AutoConfirmSettings;
import bisq.core.user.Preferences;
import bisq.core.user.User;
import bisq.core.util.FormattingUtils;
import bisq.core.util.ParsingUtils;
import bisq.core.util.coin.CoinFormatter;
import bisq.core.util.validation.IntegerValidator;
import bisq.core.util.validation.RegexValidator;
import bisq.core.util.validation.RegexValidatorFactory;

import bisq.common.UserThread;
import bisq.common.app.DevEnv;

import org.bitcoinj.core.Coin;

import javax.inject.Inject;
import javax.inject.Named;

import org.apache.commons.lang3.StringUtils;

import javafx.fxml.FXML;

import javafx.scene.control.Separator;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;

import javafx.geometry.HPos;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;

import javafx.beans.value.ChangeListener;

import javafx.util.Duration;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static bisq.desktop.util.FormBuilder.addInputTextField;
import static bisq.desktop.util.FormBuilder.addSlideToggleButton;
import static bisq.desktop.util.FormBuilder.addTitledGroupBg;
import static com.google.common.base.Preconditions.checkNotNull;

@FxmlView
public class TradingSettingsView extends ActivatableView<GridPane, Void> {
    private final Preferences preferences;
    private final OfferFilterService offerFilterService;
    private final FilterPolicyService filterPolicyService;
    private final User user;
    private final CoinFormatter formatter;

    @FXML
    private GridPane leftGridPane, rightGridPane;

    private ToggleButton showOwnOffersInOfferBook, hideNonAccountPaymentMethodsToggle, sortMarketCurrenciesNumerically;
    private ToggleButton useBisqWalletForFundingToggle, denyApiTakerToggle, tradeLimitToggle, autoConfirmXmrToggle;
    private InputTextField deviationInputTextField, tradeLimitTf;
    private InputTextField autoConfRequiredConfirmationsTf, autoConfTradeLimitTf, autoConfServiceAddressTf;

    private ChangeListener<String> deviationListener, userDefinedTradeLimitListener;
    private ChangeListener<String> autoConfTradeLimitListener, autoConfServiceAddressListener;
    private ChangeListener<Boolean> deviationFocusedListener;
    private ChangeListener<Boolean> autoConfRequiredConfirmationsFocusOutListener, autoConfServiceAddressFocusOutListener;
    private Runnable filterChangeListener;

    private int leftGridRow = 0;
    private int rightGridRow = 0;

    @Inject
    public TradingSettingsView(Preferences preferences,
                               OfferFilterService offerFilterService,
                               FilterPolicyService filterPolicyService,
                               User user,
                               @Named(FormattingUtils.BTC_FORMATTER_KEY) CoinFormatter formatter) {
        this.preferences = preferences;
        this.offerFilterService = offerFilterService;
        this.filterPolicyService = filterPolicyService;
        this.user = user;
        this.formatter = formatter;
    }

    @Override
    public void initialize() {
        initializeOfferBookOptions();
        initializeTradeRules();
        initializeSeparator();
        initializeTradeLimitOptions();
        initializeAutoConfirmOptions();
    }

    @Override
    protected void activate() {
        showOwnOffersInOfferBook.setSelected(preferences.isShowOwnOffersInOfferBook());
        showOwnOffersInOfferBook.setOnAction(e ->
                preferences.setShowOwnOffersInOfferBook(showOwnOffersInOfferBook.isSelected()));

        boolean disableToggle = false;
        if (user.getPaymentAccounts() != null) {
            Set<PaymentMethod> supportedPaymentMethods = user.getPaymentAccounts().stream()
                    .map(PaymentAccount::getPaymentMethod).collect(Collectors.toSet());
            disableToggle = supportedPaymentMethods.isEmpty();
        }
        hideNonAccountPaymentMethodsToggle.setSelected(preferences.isHideNonAccountPaymentMethods() && !disableToggle);
        hideNonAccountPaymentMethodsToggle.setOnAction(e ->
                preferences.setHideNonAccountPaymentMethods(hideNonAccountPaymentMethodsToggle.isSelected()));
        hideNonAccountPaymentMethodsToggle.setDisable(disableToggle);

        sortMarketCurrenciesNumerically.setSelected(preferences.isSortMarketCurrenciesNumerically());
        sortMarketCurrenciesNumerically.setOnAction(e ->
                preferences.setSortMarketCurrenciesNumerically(sortMarketCurrenciesNumerically.isSelected()));

        deviationInputTextField.setText(getFormattedPersistedDeviation());
        deviationInputTextField.textProperty().addListener(deviationListener);
        deviationInputTextField.focusedProperty().addListener(deviationFocusedListener);

        useBisqWalletForFundingToggle.setSelected(preferences.isUseBisqWalletFunding());
        useBisqWalletForFundingToggle.setOnAction(e ->
                preferences.setUseBisqWalletFunding(useBisqWalletForFundingToggle.isSelected()));

        denyApiTakerToggle.setSelected(preferences.isDenyApiTaker());
        denyApiTakerToggle.setOnAction(e -> preferences.setDenyApiTaker(denyApiTakerToggle.isSelected()));

        tradeLimitToggle.setSelected(preferences.isUserHasRaisedTradeLimit());
        tradeLimitTf.setEditable(preferences.isUserHasRaisedTradeLimit());
        tradeLimitTf.setText(formatter.formatCoin(Coin.valueOf(preferences.getUserDefinedTradeLimit())));
        tradeLimitTf.textProperty().addListener(userDefinedTradeLimitListener);
        tradeLimitToggle.setOnAction(e -> {
            if (tradeLimitToggle.isSelected()) {
                new Popup()
                        .information(Res.get("setting.preferences.tradeLimitBlurb"))
                        .width(800)
                        .show();
            } else {
                // no increased limits, resetting back to default
                tradeLimitTf.setText(Coin.valueOf(Preferences.INITIAL_TRADE_LIMIT).toPlainString());
            }
            preferences.setUserHasRaisedTradeLimit(tradeLimitToggle.isSelected());
            tradeLimitTf.setEditable(tradeLimitToggle.isSelected());
        });

        preferences.findAutoConfirmSettings("XMR").ifPresent(autoConfirmSettings -> {
            autoConfirmXmrToggle.setSelected(autoConfirmSettings.isEnabled());
            autoConfRequiredConfirmationsTf.setText(String.valueOf(autoConfirmSettings.getRequiredConfirmations()));
            autoConfTradeLimitTf.setText(formatter.formatCoin(Coin.valueOf(autoConfirmSettings.getTradeLimit())));
            autoConfServiceAddressTf.setText(String.join(", ", autoConfirmSettings.getServiceAddresses()));
            autoConfRequiredConfirmationsTf.focusedProperty().addListener(autoConfRequiredConfirmationsFocusOutListener);
            autoConfTradeLimitTf.textProperty().addListener(autoConfTradeLimitListener);
            autoConfServiceAddressTf.textProperty().addListener(autoConfServiceAddressListener);
            autoConfServiceAddressTf.focusedProperty().addListener(autoConfServiceAddressFocusOutListener);
            autoConfirmXmrToggle.setOnAction(e ->
                    preferences.setAutoConfEnabled(autoConfirmSettings.getCurrencyCode(), autoConfirmXmrToggle.isSelected()));
            filterPolicyService.addListener(filterChangeListener);
            // The view is cached, so it has missed the changes while it was closed
            filterChangeListener.run();
        });
    }

    @Override
    protected void deactivate() {
        showOwnOffersInOfferBook.setOnAction(null);
        hideNonAccountPaymentMethodsToggle.setOnAction(null);
        sortMarketCurrenciesNumerically.setOnAction(null);
        deviationInputTextField.textProperty().removeListener(deviationListener);
        deviationInputTextField.focusedProperty().removeListener(deviationFocusedListener);
        useBisqWalletForFundingToggle.setOnAction(null);
        denyApiTakerToggle.setOnAction(null);
        tradeLimitToggle.setOnAction(null);
        tradeLimitTf.textProperty().removeListener(userDefinedTradeLimitListener);

        preferences.findAutoConfirmSettings("XMR").ifPresent(autoConfirmSettings -> {
            autoConfirmXmrToggle.setOnAction(null);
            autoConfTradeLimitTf.textProperty().removeListener(autoConfTradeLimitListener);
            autoConfServiceAddressTf.textProperty().removeListener(autoConfServiceAddressListener);
            autoConfServiceAddressTf.focusedProperty().removeListener(autoConfServiceAddressFocusOutListener);
            autoConfRequiredConfirmationsTf.focusedProperty().removeListener(autoConfRequiredConfirmationsFocusOutListener);
            // A tab switch can detach the field before JavaFX transfers focus.
            if (autoConfRequiredConfirmationsTf.isFocused()) {
                applyRequiredConfirmations();
            }
            filterPolicyService.removeListener(filterChangeListener);
        });
    }

    private void initializeOfferBookOptions() {
        TitledGroupBg titledGroupBg = addTitledGroupBg(leftGridPane, leftGridRow, 3,
                Res.get("setting.preferences.group.offerBook"));
        GridPane.setColumnSpan(titledGroupBg, 1);

        showOwnOffersInOfferBook = addSlideToggleButton(leftGridPane, leftGridRow,
                Res.get("setting.preferences.showOwnOffers"), Layout.FIRST_ROW_DISTANCE);
        hideNonAccountPaymentMethodsToggle = addSlideToggleButton(leftGridPane, ++leftGridRow,
                Res.get("setting.preferences.onlyShowPaymentMethodsFromAccount"));
        sortMarketCurrenciesNumerically = addSlideToggleButton(leftGridPane, ++leftGridRow,
                Res.get("setting.preferences.sortWithNumOffers"));
    }

    private void initializeTradeRules() {
        TitledGroupBg titledGroupBg = addTitledGroupBg(leftGridPane, ++leftGridRow, 3,
                Res.get("setting.preferences.group.tradeRules"), Layout.GROUP_DISTANCE);
        GridPane.setColumnSpan(titledGroupBg, 1);

        deviationInputTextField = addInputTextField(leftGridPane, leftGridRow,
                Res.get("setting.preferences.deviation"), Layout.FIRST_ROW_AND_GROUP_DISTANCE);
        deviationListener = (observable, oldValue, newValue) -> {
            try {
                double value = ParsingUtils.parsePercentStringToDouble(newValue);
                double maxDeviation = Preferences.MAX_PRICE_DISTANCE;
                if (value <= maxDeviation) {
                    preferences.setMaxPriceDistanceInPercent(value);
                } else {
                    new Popup().warning(Res.get("setting.preferences.deviationToLarge", maxDeviation * 100)).show();
                    UserThread.runAfter(() -> deviationInputTextField.setText(getFormattedPersistedDeviation()),
                            100, TimeUnit.MILLISECONDS);
                }
            } catch (NumberFormatException t) {
                log.error("Exception at parseDouble deviation: {}", t.toString());
                UserThread.runAfter(() -> deviationInputTextField.setText(getFormattedPersistedDeviation()),
                        100, TimeUnit.MILLISECONDS);
            }
        };
        deviationFocusedListener = (observable1, oldValue1, newValue1) -> {
            if (oldValue1 && !newValue1) {
                UserThread.runAfter(() -> deviationInputTextField.setText(getFormattedPersistedDeviation()),
                        100, TimeUnit.MILLISECONDS);
            }
        };

        useBisqWalletForFundingToggle = addSlideToggleButton(leftGridPane, ++leftGridRow,
                Res.get("setting.preferences.useBisqWalletForFunding"), Layout.COMPACT_FIRST_ROW_DISTANCE);
        Tooltip tooltip = new Tooltip(Res.get("setting.preferences.useBisqWalletForFunding.tooltip"));
        tooltip.setShowDuration(Duration.millis(8000));
        tooltip.setShowDelay(Duration.millis(300));
        tooltip.setHideDelay(Duration.millis(0));
        Tooltip.install(useBisqWalletForFundingToggle, tooltip);

        denyApiTakerToggle = addSlideToggleButton(leftGridPane, ++leftGridRow,
                Res.get("setting.preferences.denyApiTaker"));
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

    private void initializeTradeLimitOptions() {
        GridPane tradeLimitGridPane = createFullWidthSectionGrid();
        rightGridPane.add(tradeLimitGridPane, 0, rightGridRow++);
        TitledGroupBg titledGroupBg = addTitledGroupBg(tradeLimitGridPane, 0, 1,
                Res.get("setting.preferences.tradeLimits"), 0);
        GridPane.setColumnSpan(titledGroupBg, 1);

        tradeLimitToggle = new AutoTooltipSlideToggleButton();
        tradeLimitToggle.setText(Res.get("setting.preferences.tradeLimitsEnabled"));
        tradeLimitTf = new InputTextField();
        tradeLimitTf.setLabelFloat(true);
        tradeLimitTf.setPromptText(Res.get("setting.preferences.tradeLimitMax"));
        tradeLimitTf.setPrefWidth(200);

        HBox hBox = new HBox(12, tradeLimitToggle, tradeLimitTf);
        hBox.setAlignment(Pos.CENTER_LEFT);
        tradeLimitGridPane.add(hBox, 0, 0);
        GridPane.setHgrow(hBox, Priority.ALWAYS);
        GridPane.setMargin(hBox, new Insets(Layout.FIRST_ROW_DISTANCE, 0, 0, 0));

        BtcValidator btcValidator = new BtcValidator(formatter);
        btcValidator.setMinValue(Coin.valueOf(Preferences.INITIAL_TRADE_LIMIT));
        TradeLimits tradeLimits = TradeLimits.getINSTANCE();
        checkNotNull(tradeLimits, "tradeLimits must not be null");
        btcValidator.setMaxValue(tradeLimits.getMaxTradeLimitFromDaoParam());
        tradeLimitTf.setValidator(btcValidator);

        userDefinedTradeLimitListener = (observable, oldValue, newValue) -> {
            if (!newValue.equals(oldValue) && tradeLimitTf.getValidator().validate(newValue).isValid) {
                Coin amountAsCoin = ParsingUtils.parseToCoin(newValue, formatter);
                preferences.setUserDefinedTradeLimit(amountAsCoin.value);
                offerFilterService.resetTradeLimitCache();
            }
        };
    }

    private void initializeAutoConfirmOptions() {
        GridPane autoConfirmGridPane = createFullWidthSectionGrid();
        rightGridPane.add(autoConfirmGridPane, 0, rightGridRow++);
        GridPane.setMargin(autoConfirmGridPane, new Insets(Layout.GROUP_DISTANCE, 0, 0, 0));

        TitledGroupBg titledGroupBg = addTitledGroupBg(autoConfirmGridPane, 0, 4,
                Res.get("setting.preferences.autoConfirmXMR"), 0);
        GridPane.setColumnSpan(titledGroupBg, 1);

        int localRowIndex = 0;
        autoConfirmXmrToggle = addSlideToggleButton(autoConfirmGridPane, localRowIndex,
                Res.get("setting.preferences.autoConfirmEnabled"), Layout.FIRST_ROW_DISTANCE);

        autoConfRequiredConfirmationsTf = addInputTextField(autoConfirmGridPane, ++localRowIndex,
                Res.get("setting.preferences.autoConfirmRequiredConfirmations"));
        autoConfRequiredConfirmationsTf.setValidator(new IntegerValidator(
                AutoConfirmSettings.MIN_REQUIRED_CONFIRMATIONS,
                DevEnv.isDevMode() ? 100000000 : 1000));

        autoConfTradeLimitTf = addInputTextField(autoConfirmGridPane, ++localRowIndex,
                Res.get("setting.preferences.autoConfirmMaxTradeSize"));
        autoConfTradeLimitTf.setValidator(new BtcValidator(formatter));

        autoConfServiceAddressTf = addInputTextField(autoConfirmGridPane, ++localRowIndex,
                Res.get("setting.preferences.autoConfirmServiceAddresses"));
        GridPane.setHgrow(autoConfServiceAddressTf, Priority.ALWAYS);

        autoConfServiceAddressListener = (observable, oldValue, newValue) -> {
            if (!newValue.equals(oldValue)) {
                RegexValidator onionRegex = RegexValidatorFactory.onionAddressRegexValidator();
                RegexValidator localhostRegex = RegexValidatorFactory.localhostAddressRegexValidator();
                RegexValidator localnetRegex = RegexValidatorFactory.localnetAddressRegexValidator();

                List<String> serviceAddressesRaw = Arrays.asList(StringUtils.deleteWhitespace(newValue).split(","));

                // revert to default service providers when user empties the list
                if (serviceAddressesRaw.size() == 1 && serviceAddressesRaw.get(0).isEmpty()) {
                    serviceAddressesRaw = preferences.getDefaultXmrTxProofServices();
                }

                // we must always communicate with XMR explorer API securely
                // if *.onion hostname, we use Tor normally
                // if localhost, LAN address, or *.local FQDN we use HTTP without Tor
                // otherwise we enforce https:// for any clearnet FQDN hostname
                List<String> serviceAddressesParsed = new ArrayList<>();
                serviceAddressesRaw.forEach((addr) -> {
                    addr = addr.replaceAll("http://", "").replaceAll("https://", "");
                    if (onionRegex.validate(addr).isValid) {
                        log.info("Using Tor for onion hostname: {}", addr);
                        serviceAddressesParsed.add(addr);
                    } else if (localhostRegex.validate(addr).isValid) {
                        log.info("Using HTTP without Tor for Loopback address: {}", addr);
                        serviceAddressesParsed.add("http://" + addr);
                    } else if (localnetRegex.validate(addr).isValid) {
                        log.info("Using HTTP without Tor for LAN address: {}", addr);
                        serviceAddressesParsed.add("http://" + addr);
                    } else {
                        log.info("Using HTTPS with Tor for Clearnet address: {}", addr);
                        serviceAddressesParsed.add("https://" + addr);
                    }
                });

                preferences.setAutoConfServiceAddresses("XMR", serviceAddressesParsed);
            }
        };

        autoConfTradeLimitListener = (observable, oldValue, newValue) -> {
            if (!newValue.equals(oldValue) && autoConfTradeLimitTf.getValidator().validate(newValue).isValid) {
                Coin amountAsCoin = ParsingUtils.parseToCoin(newValue, formatter);
                preferences.setAutoConfTradeLimit("XMR", amountAsCoin.value);
            }
        };

        autoConfServiceAddressFocusOutListener = (observable, oldValue, newValue) -> {
            if (oldValue && !newValue) {
                log.info("Service address focus out, check and re-display default option");
                if (autoConfServiceAddressTf.getText().isEmpty()) {
                    preferences.findAutoConfirmSettings("XMR").ifPresent(autoConfirmSettings -> {
                        List<String> serviceAddresses = autoConfirmSettings.getServiceAddresses();
                        autoConfServiceAddressTf.setText(String.join(", ", serviceAddresses));
                    });
                }
            }
        };

        // We use a focus out handler to not update the data during entering text as that might lead to lower than
        // intended numbers which could be lead in the worst case to auto completion as number of confirmations is
        // reached. E.g. user had value 10 and wants to change it to 15 and deletes the 0, so current value would be 1.
        // If the service result just comes in at that moment the service might be considered complete as 1 is at that
        // moment used. We read the data just in time to make changes more flexible, otherwise user would need to
        // restart to apply changes from the number of confirmations settings.
        // Other fields like service addresses and limits are not affected and are taken at service start and cannot be
        // changed for already started services.
        autoConfRequiredConfirmationsFocusOutListener = (observable, oldValue, newValue) -> {
            if (oldValue && !newValue) {
                applyRequiredConfirmations();
            }
        };

        filterChangeListener = () -> autoConfirmGridPane.setDisable(filterPolicyService.isAutoConfDisabled());
        autoConfirmGridPane.setDisable(filterPolicyService.isAutoConfDisabled());
    }

    private void applyRequiredConfirmations() {
        String txt = autoConfRequiredConfirmationsTf.getText();
        if (autoConfRequiredConfirmationsTf.getValidator().validate(txt).isValid) {
            int requiredConfirmations = Integer.parseInt(txt);
            preferences.setAutoConfRequiredConfirmations("XMR", requiredConfirmations);
        } else {
            preferences.findAutoConfirmSettings("XMR")
                    .ifPresent(e -> autoConfRequiredConfirmationsTf
                            .setText(String.valueOf(e.getRequiredConfirmations())));
        }
    }

    private String getFormattedPersistedDeviation() {
        return FormattingUtils.formatToPercentWithSymbol(preferences.getMaxPriceDistanceInPercent());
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
