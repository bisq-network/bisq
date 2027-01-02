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

package bisq.desktop.main.settings.preferences;

import bisq.desktop.common.view.ActivatableViewAndModel;
import bisq.desktop.common.view.FxmlView;
import bisq.desktop.components.InputTextField;
import bisq.desktop.components.TitledGroupBg;
import bisq.desktop.main.securityadvisory.ActiveSecurityAdvisoriesWindow;
import bisq.desktop.main.securityadvisory.SecurityAdvisoryPresentation;
import bisq.desktop.main.overlays.popups.Popup;
import bisq.desktop.util.GUIUtil;
import bisq.desktop.util.Layout;

import bisq.core.locale.Country;
import bisq.core.locale.CountryUtil;
import bisq.core.locale.LanguageUtil;
import bisq.core.locale.Res;
import bisq.core.user.DontShowAgainLookup;
import bisq.core.user.Preferences;
import bisq.core.util.validation.IntegerValidator;
import bisq.core.util.validation.RegexValidator;
import bisq.core.util.validation.RegexValidatorFactory;

import bisq.common.app.DevEnv;
import bisq.common.util.Utilities;

import javax.inject.Inject;
import javax.inject.Provider;

import org.apache.commons.lang3.StringUtils;

import javafx.fxml.FXML;

import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Separator;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;

import javafx.geometry.HPos;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;

import javafx.beans.value.ChangeListener;

import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import javafx.util.StringConverter;

import java.util.Arrays;

import static bisq.desktop.util.FormBuilder.addButton;
import static bisq.desktop.util.FormBuilder.addComboBox;
import static bisq.desktop.util.FormBuilder.addInputTextField;
import static bisq.desktop.util.FormBuilder.addSlideToggleButton;
import static bisq.desktop.util.FormBuilder.addTitledGroupBg;

@FxmlView
public class PreferencesView extends ActivatableViewAndModel<GridPane, PreferencesViewModel> {
    private final Preferences preferences;
    private final SecurityAdvisoryPresentation securityAdvisoryPresentation;
    private final Provider<ActiveSecurityAdvisoriesWindow> activeSecurityAdvisoriesWindow;
    private final boolean displayStandbyModeFeature;

    @FXML
    private GridPane leftGridPane, rightGridPane;

    private ComboBox<String> userLanguageComboBox;
    private ComboBox<Country> userCountryComboBox;
    private ToggleButton useDarkMode, useAnimations, avoidStandbyMode, notifyOnPreReleaseToggle;
    private Button resetDontShowAgainButton, securityAdvisoriesButton, activeSecurityAdvisoriesButton;
    private InputTextField clearDataAfterDaysInputTextField, ignoreTradersListInputTextField;

    private ObservableList<String> languageCodes;
    private ObservableList<Country> countries;
    private ChangeListener<String> clearDataAfterDaysListener, ignoreTradersListListener;
    private int leftGridRow = 0;
    private int rightGridRow = 0;

    @Inject
    public PreferencesView(PreferencesViewModel model,
                           Preferences preferences,
                           SecurityAdvisoryPresentation securityAdvisoryPresentation,
                           Provider<ActiveSecurityAdvisoriesWindow> activeSecurityAdvisoriesWindow) {
        super(model);
        this.preferences = preferences;
        this.securityAdvisoryPresentation = securityAdvisoryPresentation;
        this.activeSecurityAdvisoriesWindow = activeSecurityAdvisoriesWindow;
        this.displayStandbyModeFeature = Utilities.isLinux() || Utilities.isOSX() || Utilities.isWindows();
    }

    @Override
    public void initialize() {
        languageCodes = FXCollections.observableArrayList(LanguageUtil.getUserLanguageCodes());
        countries = FXCollections.observableArrayList(CountryUtil.getAllCountries());

        initializeLanguageAndAppearance();
        initializeSystemAndUpdates();
        initializeSeparator();
        initializePrivacyAndSafety();
    }

    @Override
    protected void activate() {
        String key = "sensitiveDataRemovalInfo";
        if (DontShowAgainLookup.showAgain(key) &&
                preferences.getClearDataAfterDays() == Preferences.CLEAR_DATA_AFTER_DAYS_INITIAL) {
            if (DevEnv.isIgnorePopupsInDevMode()) {
                preferences.setClearDataAfterDays(Preferences.CLEAR_DATA_AFTER_DAYS_DEFAULT);
                clearDataAfterDaysInputTextField.setText(String.valueOf(preferences.getClearDataAfterDays()));
            } else {
                new Popup()
                        .headLine(Res.get("setting.info.headline"))
                        .backgroundInfo(Res.get("settings.preferences.sensitiveDataRemoval.msg"))
                        .actionButtonText(Res.get("shared.iUnderstand"))
                        .onAction(() -> {
                            DontShowAgainLookup.dontShowAgain(key, true);
                            // user has acknowledged, enable the feature with a reasonable default value
                            preferences.setClearDataAfterDays(Preferences.CLEAR_DATA_AFTER_DAYS_DEFAULT);
                            clearDataAfterDaysInputTextField.setText(String.valueOf(preferences.getClearDataAfterDays()));
                        })
                        .closeButtonText(Res.get("shared.cancel"))
                        .show();
            }
        }

        userLanguageComboBox.setItems(languageCodes);
        userLanguageComboBox.getSelectionModel().select(preferences.getUserLanguage());
        userLanguageComboBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(String code) {
                return LanguageUtil.getDisplayName(code);
            }

            @Override
            public String fromString(String string) {
                return null;
            }
        });
        userLanguageComboBox.setOnAction(e -> {
            String selectedItem = userLanguageComboBox.getSelectionModel().getSelectedItem();
            if (selectedItem != null) {
                preferences.setUserLanguage(selectedItem);
                new Popup().information(Res.get("settings.preferences.languageChange"))
                        .closeButtonText(Res.get("shared.ok"))
                        .show();

                if (model.needsSupportLanguageWarning()) {
                    new Popup().warning(Res.get("settings.preferences.supportLanguageWarning",
                                    model.getMediationLanguages(),
                                    model.getArbitrationLanguages()))
                            .closeButtonText(Res.get("shared.ok"))
                            .show();
                }
            }
        });

        userCountryComboBox.setItems(countries);
        userCountryComboBox.getSelectionModel().select(preferences.getUserCountry());
        userCountryComboBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(Country country) {
                return CountryUtil.getNameByCode(country.code);
            }

            @Override
            public Country fromString(String string) {
                return null;
            }
        });
        userCountryComboBox.setOnAction(e -> {
            Country country = userCountryComboBox.getSelectionModel().getSelectedItem();
            if (country != null) {
                preferences.setUserCountry(country);
            }
        });

        useDarkMode.setSelected(preferences.getCssTheme() == 1);
        useDarkMode.setOnAction(e -> preferences.setCssTheme(useDarkMode.isSelected()));

        useAnimations.setSelected(preferences.isUseAnimations());
        useAnimations.setOnAction(e -> preferences.setUseAnimations(useAnimations.isSelected()));

        // We use opposite property (useStandbyMode) in preferences to have the default value (false) set as we want it,
        // so users who update gets set avoidStandbyMode=true (useStandbyMode=false)
        if (displayStandbyModeFeature) {
            avoidStandbyMode.setSelected(!preferences.isUseStandbyMode());
            avoidStandbyMode.setOnAction(e -> preferences.setUseStandbyMode(!avoidStandbyMode.isSelected()));
        } else {
            preferences.setUseStandbyMode(false);
        }

        notifyOnPreReleaseToggle.setSelected(preferences.isNotifyOnPreRelease());
        notifyOnPreReleaseToggle.setOnAction(e -> preferences.setNotifyOnPreRelease(notifyOnPreReleaseToggle.isSelected()));

        resetDontShowAgainButton.setOnAction(e -> preferences.resetDontShowAgain());

        clearDataAfterDaysInputTextField.setText(String.valueOf(preferences.getClearDataAfterDays()));
        clearDataAfterDaysInputTextField.textProperty().addListener(clearDataAfterDaysListener);

        ignoreTradersListInputTextField.setText(String.join(", ", preferences.getIgnoreTradersList()));
        ignoreTradersListInputTextField.textProperty().addListener(ignoreTradersListListener);

        securityAdvisoriesButton.setOnAction(e -> securityAdvisoryPresentation.showAllChoices());
        activeSecurityAdvisoriesButton.setOnAction(e -> activeSecurityAdvisoriesWindow.get().show());
    }

    @Override
    protected void deactivate() {
        userLanguageComboBox.setOnAction(null);
        userCountryComboBox.setOnAction(null);
        useDarkMode.setOnAction(null);
        useAnimations.setOnAction(null);
        if (displayStandbyModeFeature) {
            avoidStandbyMode.setOnAction(null);
        }
        notifyOnPreReleaseToggle.setOnAction(null);
        resetDontShowAgainButton.setOnAction(null);
        clearDataAfterDaysInputTextField.textProperty().removeListener(clearDataAfterDaysListener);
        ignoreTradersListInputTextField.textProperty().removeListener(ignoreTradersListListener);
        securityAdvisoriesButton.setOnAction(null);
        activeSecurityAdvisoriesButton.setOnAction(null);
    }

    private void initializeLanguageAndAppearance() {
        TitledGroupBg titledGroupBg = addTitledGroupBg(leftGridPane, leftGridRow, 4,
                Res.get("setting.preferences.group.languageAndAppearance"));
        GridPane.setColumnSpan(titledGroupBg, 1);

        userLanguageComboBox = addComboBox(leftGridPane, leftGridRow,
                Res.get("shared.language"), Layout.FIRST_ROW_DISTANCE);
        userCountryComboBox = addComboBox(leftGridPane, ++leftGridRow,
                Res.get("shared.country"));
        userCountryComboBox.setButtonCell(GUIUtil.getComboBoxButtonCell(Res.get("shared.country"),
                userCountryComboBox, false));
        useDarkMode = addSlideToggleButton(leftGridPane, ++leftGridRow,
                Res.get("setting.preferences.useDarkMode"), Layout.COMPACT_FIRST_ROW_DISTANCE);
        useAnimations = addSlideToggleButton(leftGridPane, ++leftGridRow,
                Res.get("setting.preferences.useAnimations"));
    }

    private void initializeSystemAndUpdates() {
        int rowSpan = displayStandbyModeFeature ? 3 : 2;
        TitledGroupBg titledGroupBg = addTitledGroupBg(leftGridPane, ++leftGridRow, rowSpan,
                Res.get("setting.preferences.group.systemAndUpdates"), Layout.GROUP_DISTANCE);
        GridPane.setColumnSpan(titledGroupBg, 1);

        if (displayStandbyModeFeature) {
            // AvoidStandbyModeService feature works only on OSX & Windows
            avoidStandbyMode = addSlideToggleButton(leftGridPane, leftGridRow,
                    Res.get("setting.preferences.avoidStandbyMode"), Layout.FIRST_ROW_AND_GROUP_DISTANCE);
            notifyOnPreReleaseToggle = addSlideToggleButton(leftGridPane, ++leftGridRow,
                    Res.get("setting.preferences.notifyOnPreRelease"));
        } else {
            notifyOnPreReleaseToggle = addSlideToggleButton(leftGridPane, leftGridRow,
                    Res.get("setting.preferences.notifyOnPreRelease"), Layout.FIRST_ROW_AND_GROUP_DISTANCE);
        }

        resetDontShowAgainButton = addButton(leftGridPane, ++leftGridRow,
                Res.get("setting.preferences.resetAllFlags"), Layout.COMPACT_FIRST_ROW_DISTANCE);
        resetDontShowAgainButton.getStyleClass().add("compact-button");
        resetDontShowAgainButton.setMaxWidth(Double.MAX_VALUE);
        GridPane.setHgrow(resetDontShowAgainButton, Priority.ALWAYS);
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

    private void initializePrivacyAndSafety() {
        TitledGroupBg titledGroupBg = addTitledGroupBg(rightGridPane, rightGridRow, 4,
                Res.get("setting.preferences.group.privacyAndSafety"));
        GridPane.setColumnSpan(titledGroupBg, 1);

        clearDataAfterDaysInputTextField = addInputTextField(rightGridPane, rightGridRow,
                Res.get("setting.preferences.clearDataAfterDays"), Layout.FIRST_ROW_DISTANCE);
        IntegerValidator clearDataAfterDaysValidator = new IntegerValidator();
        clearDataAfterDaysValidator.setMinValue(1);
        clearDataAfterDaysValidator.setMaxValue(Preferences.CLEAR_DATA_AFTER_DAYS_INITIAL);
        clearDataAfterDaysInputTextField.setValidator(clearDataAfterDaysValidator);
        clearDataAfterDaysListener = (observable, oldValue, newValue) -> {
            try {
                int value = Integer.parseInt(newValue);
                if (!newValue.equals(oldValue)) {
                    preferences.setClearDataAfterDays(value);
                }
            } catch (Throwable ignore) {
            }
        };

        ignoreTradersListInputTextField = addInputTextField(rightGridPane, ++rightGridRow,
                Res.get("setting.preferences.ignorePeers"));
        RegexValidator regexValidator = RegexValidatorFactory.addressRegexValidator();
        ignoreTradersListInputTextField.setValidator(regexValidator);
        ignoreTradersListInputTextField.setErrorMessage(Res.get("validation.invalidAddressList"));
        ignoreTradersListListener = (observable, oldValue, newValue) -> {
            if (regexValidator.validate(newValue).isValid && !newValue.equals(oldValue)) {
                preferences.setIgnoreTradersList(Arrays.asList(StringUtils.deleteWhitespace(newValue).split(",")));
            }
        };

        securityAdvisoriesButton = addButton(rightGridPane, ++rightGridRow,
                Res.get("setting.preferences.notices"), Layout.FIRST_ROW_DISTANCE);
        securityAdvisoriesButton.getStyleClass().add("compact-button");
        securityAdvisoriesButton.setMaxWidth(Double.MAX_VALUE);
        GridPane.setHgrow(securityAdvisoriesButton, Priority.ALWAYS);

        activeSecurityAdvisoriesButton = addButton(rightGridPane, ++rightGridRow,
                Res.get("setting.preferences.activeNotices"));
        activeSecurityAdvisoriesButton.getStyleClass().add("compact-button");
        activeSecurityAdvisoriesButton.setMaxWidth(Double.MAX_VALUE);
        GridPane.setHgrow(activeSecurityAdvisoriesButton, Priority.ALWAYS);
    }
}
