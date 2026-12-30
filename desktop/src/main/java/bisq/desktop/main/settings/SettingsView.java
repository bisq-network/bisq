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

package bisq.desktop.main.settings;

import bisq.desktop.Navigation;
import bisq.desktop.common.view.ActivatableView;
import bisq.desktop.common.view.CachingViewLoader;
import bisq.desktop.common.view.FxmlView;
import bisq.desktop.common.view.View;
import bisq.desktop.common.view.ViewLoader;
import bisq.desktop.common.view.ViewPath;
import bisq.desktop.main.MainView;
import bisq.desktop.main.presentation.SettingsPresentation;
import bisq.desktop.main.settings.about.AboutView;
import bisq.desktop.main.settings.currencies.CurrencySettingsView;
import bisq.desktop.main.settings.dao.DaoSettingsView;
import bisq.desktop.main.settings.network.NetworkSettingsView;
import bisq.desktop.main.settings.preferences.PreferencesView;
import bisq.desktop.main.settings.trading.TradingSettingsView;
import bisq.desktop.main.settings.wallet.WalletSettingsView;

import bisq.core.locale.Res;
import bisq.core.user.Preferences;

import javax.inject.Inject;

import javafx.application.Platform;
import javafx.fxml.FXML;

import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;

import javafx.beans.value.ChangeListener;

@FxmlView
public class SettingsView extends ActivatableView<TabPane, Void> {
    @FXML
    Tab generalTab, currenciesTab, tradingTab, walletTab, daoTab, networkTab, aboutTab;
    private final ViewLoader viewLoader;
    private final Navigation navigation;
    private final Preferences preferences;
    private Tab selectedTab;
    private Navigation.Listener navigationListener;
    private ChangeListener<Tab> tabChangeListener;

    @Inject
    public SettingsView(CachingViewLoader viewLoader, Navigation navigation, Preferences preferences) {
        this.viewLoader = viewLoader;
        this.navigation = navigation;
        this.preferences = preferences;
    }

    @Override
    public void initialize() {
        generalTab.setText(Res.get("settings.tab.general").toUpperCase());
        currenciesTab.setText(Res.get("settings.tab.currencies").toUpperCase());
        tradingTab.setText(Res.get("settings.tab.trading").toUpperCase());
        walletTab.setText(Res.get("settings.tab.wallet").toUpperCase());
        daoTab.setText(Res.get("settings.tab.dao").toUpperCase());
        networkTab.setText(Res.get("settings.tab.network").toUpperCase());
        aboutTab.setText(Res.get("settings.tab.about").toUpperCase());

        navigationListener = (viewPath, data) -> {
            if (viewPath.size() == 3 && viewPath.indexOf(SettingsView.class) == 1) {
                loadView(viewPath.tip());
            }
        };

        tabChangeListener = (ov, oldValue, newValue) -> {
            if (newValue != null && newValue != selectedTab) {
                navigationToTabContent(newValue);
            }
        };
    }

    private void navigationToTabContent(Tab newValue) {
        if (newValue == generalTab)
            navigation.navigateTo(MainView.class, SettingsView.class, PreferencesView.class);
        else if (newValue == currenciesTab)
            navigation.navigateTo(MainView.class, SettingsView.class, CurrencySettingsView.class);
        else if (newValue == tradingTab)
            navigation.navigateTo(MainView.class, SettingsView.class, TradingSettingsView.class);
        else if (newValue == walletTab)
            navigation.navigateTo(MainView.class, SettingsView.class, WalletSettingsView.class);
        else if (newValue == daoTab)
            navigation.navigateTo(MainView.class, SettingsView.class, DaoSettingsView.class);
        else if (newValue == networkTab)
            navigation.navigateTo(MainView.class, SettingsView.class, NetworkSettingsView.class);
        else if (newValue == aboutTab)
            navigation.navigateTo(MainView.class, SettingsView.class, AboutView.class);
        else
            navigation.navigateTo(MainView.class, SettingsView.class, PreferencesView.class);
    }

    @Override
    protected void activate() {
        // Hide new badge if user saw this section
        preferences.dontShowAgain(SettingsPresentation.SETTINGS_BADGE_KEY, true);

        root.getSelectionModel().selectedItemProperty().addListener(tabChangeListener);
        navigation.addListener(navigationListener);

        ViewPath currentPath = navigation.getCurrentPath();
        if (currentPath != null && currentPath.size() == 3 && currentPath.get(1) == SettingsView.class) {
            loadView(currentPath.tip());
        } else {
            // Navigation announces Settings before the destination of a direct link.
            // Restore the last tab only if no destination arrived in this event.
            Platform.runLater(() -> {
                if (root.getScene() != null && selectedTab == null) {
                    navigationToTabContent(root.getSelectionModel().getSelectedItem());
                }
            });
        }
    }

    @Override
    protected void deactivate() {
        root.getSelectionModel().selectedItemProperty().removeListener(tabChangeListener);
        navigation.removeListener(navigationListener);
        resetSelectedTab();
    }

    private void loadView(Class<? extends View> viewClass) {
        View view = viewLoader.load(viewClass);
        final Tab tab = tabForView(view);

        if (selectedTab != null && selectedTab != tab) {
            resetSelectedTab();
        }
        selectedTab = tab;

        if (tab.getContent() instanceof ScrollPane) {
            ((ScrollPane) tab.getContent()).setContent(view.getRoot());
        } else {
            tab.setContent(view.getRoot());
        }
        root.getSelectionModel().select(tab);
    }

    private Tab tabForView(View view) {
        if (view instanceof PreferencesView) return generalTab;
        if (view instanceof CurrencySettingsView) return currenciesTab;
        if (view instanceof TradingSettingsView) return tradingTab;
        if (view instanceof WalletSettingsView) return walletTab;
        if (view instanceof DaoSettingsView) return daoTab;
        if (view instanceof NetworkSettingsView) return networkTab;
        if (view instanceof AboutView) return aboutTab;
        throw new IllegalArgumentException("Navigation to " + view.getClass() + " is not supported");
    }

    private void resetSelectedTab() {
        if (selectedTab != null && selectedTab.getContent() != null) {
            if (selectedTab.getContent() instanceof ScrollPane) {
                ((ScrollPane) selectedTab.getContent()).setContent(null);
            } else {
                selectedTab.setContent(null);
            }
        }
        selectedTab = null;
    }
}
