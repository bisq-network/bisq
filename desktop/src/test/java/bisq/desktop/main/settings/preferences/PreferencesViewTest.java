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

import bisq.desktop.Navigation;
import bisq.desktop.common.view.CachingViewLoader;
import bisq.desktop.main.MainView;
import bisq.desktop.main.market.MarketView;
import bisq.desktop.main.securityadvisory.ActiveSecurityAdvisoriesWindow;
import bisq.desktop.main.securityadvisory.SecurityAdvisoryPresentation;
import bisq.desktop.main.settings.SettingsView;
import bisq.desktop.main.settings.about.AboutView;
import bisq.desktop.main.settings.currencies.CurrencySettingsView;
import bisq.desktop.main.settings.dao.DaoSettingsView;
import bisq.desktop.main.settings.trading.TradingSettingsView;
import bisq.desktop.main.settings.wallet.WalletSettingsView;
import bisq.desktop.util.CssTheme;
import bisq.desktop.util.Layout;

import bisq.core.dao.DaoFacade;
import bisq.core.dao.burningman.accounting.BurningManAccountingService;
import bisq.core.dao.governance.asset.AssetService;
import bisq.core.dao.governance.param.Param;
import bisq.core.dao.governance.period.PeriodService;
import bisq.core.dao.state.DaoStateService;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.offer.OfferFilterService;
import bisq.core.payment.TradeLimits;
import bisq.core.provider.fee.FeeService;
import bisq.core.user.DontShowAgainLookup;
import bisq.core.user.AutoConfirmSettings;
import bisq.core.user.BlockChainExplorer;
import bisq.core.user.Preferences;
import bisq.core.user.User;
import bisq.core.util.coin.CoinFormatter;

import bisq.common.config.Config;
import bisq.common.persistence.PersistenceManager;

import org.bitcoinj.core.Coin;

import javafx.application.Platform;
import javafx.fxml.FXMLLoader;

import javafx.stage.Stage;

import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

import javafx.geometry.Bounds;
import javafx.geometry.VPos;

import javafx.beans.property.SimpleIntegerProperty;

import javafx.collections.FXCollections;

import java.lang.reflect.Field;

import java.net.URL;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PreferencesViewTest {
    private static volatile Boolean fxToolkitAvailable;
    private TradeLimits previousTradeLimits;

    @BeforeAll
    static void setUpClass() {
        Res.setup();
    }

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        previousTradeLimits = TradeLimits.getINSTANCE();
        DaoStateService daoStateService = mock(DaoStateService.class);
        PeriodService periodService = mock(PeriodService.class);
        when(daoStateService.getParamValueAsCoin(any(Param.class), anyInt())).thenReturn(TradeLimits.MAX_TRADE_AMOUNT);
        new TradeLimits(daoStateService, periodService);
    }

    @AfterEach
    void tearDown() throws ReflectiveOperationException {
        Field instanceField = TradeLimits.class.getDeclaredField("INSTANCE");
        instanceField.setAccessible(true);
        instanceField.set(null, previousTradeLimits);
    }

    // Runs headlessly without a display server so CI verifies the two-column decoupling
    // and GridPane layout math on every platform.
    @Test
    void fxmlDecouplesLeftAndRightColumnsHeadlessly() throws Exception {
        PreferencesView view = createGeneralView(true);
        loadFxml(PreferencesView.class, "PreferencesView.fxml", view);

        GridPane root = view.getRoot();
        GridPane leftGridPane = getField(PreferencesView.class, view, "leftGridPane");
        GridPane rightGridPane = getField(PreferencesView.class, view, "rightGridPane");

        assertTwoColumnLayout(root, leftGridPane, rightGridPane);

        List<Region> leftRows = new ArrayList<>();
        for (int row = 0; row < 6; row++) {
            Region item = fixedRegion(360, 40);
            leftGridPane.add(item, 0, row);
            leftRows.add(item);
        }
        Region rightTall = fixedRegion(360, 342);
        rightGridPane.add(rightTall, 0, 0);

        root.resize(1020, root.prefHeight(1020));
        root.layout();

        for (int row = 1; row < leftRows.size(); row++) {
            double gap = leftRows.get(row).getBoundsInParent().getMinY()
                    - leftRows.get(row - 1).getBoundsInParent().getMaxY();
            assertEquals(leftGridPane.getVgap(), gap, 0.5,
                    "Right-column height must not stretch left-column row " + row);
        }
        assertEquals(leftGridPane.getWidth(), rightGridPane.getWidth(), 1.0,
                "Balanced two-column settings tabs should split width evenly");
    }

    @Test
    void theButtonOpensTheActiveSecurityAdvisories() throws Exception {
        Assumptions.assumeTrue(isFxToolkitAvailable(), "JavaFX toolkit is not available");
        runOnFxThread(() -> {
            ActiveSecurityAdvisoriesWindow window = mock(ActiveSecurityAdvisoriesWindow.class);
            PreferencesViewModel model = mock(PreferencesViewModel.class, RETURNS_DEEP_STUBS);
            PreferencesView view = new PreferencesView(model, mockPreferences(), mock(SecurityAdvisoryPresentation.class), () -> window);
            loadFxml(PreferencesView.class, "PreferencesView.fxml", view);
            Button button = view.getRoot().lookupAll(".button").stream()
                    .map(Button.class::cast)
                    .filter(each -> Res.get("setting.preferences.activeNotices").equalsIgnoreCase(each.getText()))
                    .findFirst()
                    .orElseThrow();

            try (var ignored = mockStatic(DontShowAgainLookup.class)) {
                view.activate();
            }
            button.fire();
            verify(window).show();

            view.deactivate();
            button.fire();
            verify(window).show();
        });
    }

    @Test
    void currencySettingsFxmlSplitsColumnsEvenlyHeadlessly() throws Exception {
        CurrencySettingsView view = createCurrencyView(true);
        loadFxml(CurrencySettingsView.class, "CurrencySettingsView.fxml", view);

        GridPane root = view.getRoot();
        assertEquals(2, root.getColumnConstraints().size());
        for (ColumnConstraints column : root.getColumnConstraints()) {
            assertEquals(Priority.ALWAYS, column.getHgrow());
            assertEquals(300.0, column.getMinWidth());
            assertEquals(50.0, column.getPercentWidth());
        }
    }

    @Test
    void allSettingsTabsLoadAndLayoutCleanly() throws Exception {
        Assumptions.assumeTrue(isFxToolkitAvailable(),
                "JavaFX toolkit requires a display server on headless Linux");

        runOnFxThread(() -> {
            Preferences preferences = mockPreferences();

            // 1. General tab
            PreferencesView generalView = createGeneralView(false);
            loadFxml(PreferencesView.class, "PreferencesView.fxml", generalView);
            layoutInScrollPane(generalView.getRoot(), 1020, 680);

            GridPane generalLeft = getField(PreferencesView.class, generalView, "leftGridPane");
            GridPane generalRight = getField(PreferencesView.class, generalView, "rightGridPane");
            ToggleButton avoidStandby = getField(PreferencesView.class, generalView, "avoidStandbyMode");
            ToggleButton preRelease = getField(PreferencesView.class, generalView, "notifyOnPreReleaseToggle");
            Node clearData = getField(PreferencesView.class, generalView, "clearDataAfterDaysInputTextField");
            assertSame(generalLeft, nearestGridPane(preRelease));
            assertSame(generalRight, nearestGridPane(clearData));
            if (avoidStandby != null) {
                assertSame(generalLeft, nearestGridPane(avoidStandby));
                assertTrue(sceneBounds(preRelease).getMinY() - sceneBounds(avoidStandby).getMaxY() <= 10.0,
                        "Compact gap between avoidStandbyMode and notifyOnPreReleaseToggle");
            }
            assertEquals(generalLeft.getWidth(), generalRight.getWidth(), 2.0);
            assertSeparatorSpansHeight(generalView.getRoot(), generalLeft);

            // 2. Currencies tab
            CurrencySettingsView currencyView = createCurrencyView(false);
            loadFxml(CurrencySettingsView.class, "CurrencySettingsView.fxml", currencyView);
            layoutInScrollPane(currencyView.getRoot(), 1020, 680);

            ListView<?> fiatList = getField(CurrencySettingsView.class, currencyView, "fiatCurrenciesListView");
            ListView<?> cryptoList = getField(CurrencySettingsView.class, currencyView, "cryptoCurrenciesListView");
            Bounds fiatBounds = sceneBounds(fiatList);
            Bounds cryptoBounds = sceneBounds(cryptoList);
            assertEquals(fiatBounds.getMinY(), cryptoBounds.getMinY(), 1.0,
                    "Fiat and altcoin lists should align vertically");
            assertEquals(fiatBounds.getWidth(), cryptoBounds.getWidth(), 2.0,
                    "Fiat and altcoin lists should have equal width");
            assertEquals(10 * Layout.LIST_ROW_HEIGHT + 2, fiatBounds.getHeight(), 1.0);

            // 3. Trading tab
            TradingSettingsView tradingView = createTradingView(preferences);
            loadFxml(TradingSettingsView.class, "TradingSettingsView.fxml", tradingView);
            layoutInScrollPane(tradingView.getRoot(), 1020, 680);

            GridPane tradingLeft = getField(TradingSettingsView.class, tradingView, "leftGridPane");
            GridPane tradingRight = getField(TradingSettingsView.class, tradingView, "rightGridPane");
            Node tradeLimitToggle = getField(TradingSettingsView.class, tradingView, "tradeLimitToggle");
            Node autoConfirmToggle = getField(TradingSettingsView.class, tradingView, "autoConfirmXmrToggle");
            assertTrue(sceneBounds(autoConfirmToggle).getMinY() - sceneBounds(tradeLimitToggle).getMaxY() >= Layout.GROUP_DISTANCE,
                    "Auto-confirm section must stay separated below Trade Limits");
            assertEquals(tradingLeft.getWidth(), tradingRight.getWidth(), 2.0);

            // 4. Wallet tab
            WalletSettingsView walletView = createWalletView(preferences);
            loadFxml(WalletSettingsView.class, "WalletSettingsView.fxml", walletView);
            layoutInScrollPane(walletView.getRoot(), 1020, 680);

            GridPane walletLeft = getField(WalletSettingsView.class, walletView, "leftGridPane");
            GridPane walletRight = getField(WalletSettingsView.class, walletView, "rightGridPane");
            assertEquals(walletLeft.getWidth(), walletRight.getWidth(), 2.0);

            // 5. DAO tab (collapsed & expanded)
            DaoSettingsView daoView = createDaoView(preferences);
            loadFxml(DaoSettingsView.class, "DaoSettingsView.fxml", daoView);
            layoutInScrollPane(daoView.getRoot(), 1020, 680);

            Preferences expandedPrefs = mockPreferences();
            when(expandedPrefs.isProcessBurningManAccountingData()).thenReturn(true);
            when(expandedPrefs.isDaoFullNode()).thenReturn(true);
            when(expandedPrefs.getRpcUser()).thenReturn("bisqdao");
            when(expandedPrefs.getRpcPw()).thenReturn("secret");
            when(expandedPrefs.getBlockNotifyPort()).thenReturn(5122);
            when(expandedPrefs.getBsqOfferPriceRangeFactor()).thenReturn(2.0);
            DaoSettingsView daoExpanded = new DaoSettingsView(expandedPrefs, mock(DaoFacade.class), mock(Config.class),
                    mock(BurningManAccountingService.class), false, "", "", Config.UNSPECIFIED_PORT);
            loadFxml(DaoSettingsView.class, "DaoSettingsView.fxml", daoExpanded);
            layoutInScrollPane(daoExpanded.getRoot(), 1020, 680);
            Node rpcUserField = getField(DaoSettingsView.class, daoExpanded, "rpcUserTextField");
            Node rpcPwField = getField(DaoSettingsView.class, daoExpanded, "rpcPwTextField");
            assertEquals(sceneBounds(rpcUserField).getWidth(), sceneBounds(rpcPwField).getWidth(), 1.0,
                    "RPC password field should match RPC username width");

            GridPane daoLeft = getField(DaoSettingsView.class, daoView, "leftGridPane");
            GridPane daoRight = getField(DaoSettingsView.class, daoView, "rightGridPane");
            Node daoFullNodeToggle = getField(DaoSettingsView.class, daoView, "isDaoFullNodeToggleButton");
            Node bmToggle = getField(DaoSettingsView.class, daoView, "processBurningManAccountingDataToggleButton");
            assertTrue(sceneBounds(bmToggle).getMinY() - sceneBounds(daoFullNodeToggle).getMaxY() >= Layout.GROUP_DISTANCE,
                    "Burningman section must stay separated below DAO full node");
            assertEquals(daoLeft.getWidth(), daoRight.getWidth(), 2.0);

            // 6. About tab
            AboutView aboutView = new AboutView(preferences);
            loadFxml(AboutView.class, "AboutView.fxml", aboutView);
            layoutInScrollPane(aboutView.getRoot(), 1020, 680);

            GridPane aboutLeft = getField(AboutView.class, aboutView, "leftGridPane");
            GridPane aboutRight = getField(AboutView.class, aboutView, "rightGridPane");
            assertEquals(aboutLeft.getWidth(), aboutRight.getWidth(), 2.0);

            // 7. SettingsView TabPane (all 7 tabs present)
            SettingsView settingsView = new SettingsView(null, null, preferences);
            loadFxml(SettingsView.class, "SettingsView.fxml", settingsView);
            TabPane tabPane = settingsView.getRoot();
            assertEquals(7, tabPane.getTabs().size());
        });
    }

    @Test
    void switchingSettingsTabsCommitsFocusedEdits() throws Exception {
        Assumptions.assumeTrue(isFxToolkitAvailable(), "JavaFX requires a display server");

        Preferences preferences = mockPreferences();
        when(preferences.findAutoConfirmSettings("XMR")).thenReturn(Optional.of(
                new AutoConfirmSettings(true, 5, AutoConfirmSettings.DEFAULT_XMR_TRADE_LIMIT, List.of(), "XMR")));
        when(preferences.isUseCustomWithdrawalTxFee()).thenReturn(true);
        when(preferences.getWithdrawalTxFeeInVbytes()).thenReturn(8L);
        FeeService feeService = mock(FeeService.class);
        when(feeService.getTxFeePerVbyte()).thenReturn(Coin.valueOf(10));
        when(feeService.feeUpdateCounterProperty()).thenReturn(new SimpleIntegerProperty());

        CachingViewLoader loader = mock(CachingViewLoader.class);
        Navigation navigation = createNavigation();
        SettingsView settings = new SettingsView(loader, navigation, preferences);
        TradingSettingsView trading = new TradingSettingsView(preferences, mock(OfferFilterService.class),
                mock(FilterPolicyService.class), mock(User.class), mock(CoinFormatter.class));
        WalletSettingsView wallet = new WalletSettingsView(preferences, feeService, mock(CoinFormatter.class));
        when(loader.load(TradingSettingsView.class)).thenReturn(trading);
        when(loader.load(WalletSettingsView.class)).thenReturn(wallet);

        runOnFxThread(() -> {
            loadFxml(TradingSettingsView.class, "TradingSettingsView.fxml", trading);
            loadFxml(WalletSettingsView.class, "WalletSettingsView.fxml", wallet);
            loadFxml(SettingsView.class, "SettingsView.fxml", settings);
            navigation.navigateTo(MainView.class, SettingsView.class, TradingSettingsView.class);

            // CI may deny window activation. Let JavaFX manage focus within an already focused window.
            Stage stage = spy(Stage.class);
            when(stage.isFocused()).thenReturn(true);
            stage.setScene(new Scene(settings.getRoot(), 1020, 680));
            settings.getRoot().applyCss();
            settings.getRoot().layout();

            TextField confirmations = getField(TradingSettingsView.class, trading, "autoConfRequiredConfirmationsTf");
            confirmations.requestFocus();
            assertTrue(confirmations.isFocused());
            confirmations.setText("12");
            verify(preferences, never()).setAutoConfRequiredConfirmations(any(), anyInt());
            navigation.navigateTo(MainView.class, SettingsView.class, WalletSettingsView.class);
            settings.getRoot().applyCss();
            settings.getRoot().layout();

            TextField fee = getField(WalletSettingsView.class, wallet, "transactionFeeInputTextField");
            fee.requestFocus();
            assertTrue(fee.isFocused());
            fee.setText("17");
            verify(preferences, never()).setWithdrawalTxFeeInVbytes(17L);
            navigation.navigateTo(MainView.class, SettingsView.class, TradingSettingsView.class);
        });

        assertAll(() -> verify(preferences).setAutoConfRequiredConfirmations("XMR", 12),
                () -> verify(preferences).setWithdrawalTxFeeInVbytes(17L));
    }

    @Test
    void feeUpdatesFollowTheCurrentWalletModeAcrossTabVisits() throws Exception {
        Assumptions.assumeTrue(isFxToolkitAvailable(), "JavaFX requires a display server");

        runOnFxThread(() -> {
            Preferences preferences = mockPreferences();
            FeeService feeService = mock(FeeService.class);
            SimpleIntegerProperty updates = new SimpleIntegerProperty();
            when(feeService.feeUpdateCounterProperty()).thenReturn(updates);
            when(feeService.getTxFeePerVbyte()).thenReturn(Coin.valueOf(10));

            WalletSettingsView wallet = new WalletSettingsView(preferences, feeService, mock(CoinFormatter.class));
            loadFxml(WalletSettingsView.class, "WalletSettingsView.fxml", wallet);
            StackPane content = new StackPane(wallet.getRoot());
            new Scene(content);
            ToggleButton custom = getField(WalletSettingsView.class, wallet, "useCustomFee");
            TextField fee = getField(WalletSettingsView.class, wallet, "transactionFeeInputTextField");
            assertEquals("10", fee.getText());

            custom.setSelected(true);
            fee.setText("17");
            when(feeService.getTxFeePerVbyte()).thenReturn(Coin.valueOf(12));
            updates.set(1);
            String customText = fee.getText();

            content.getChildren().clear();
            when(preferences.isUseCustomWithdrawalTxFee()).thenReturn(true);
            when(preferences.getWithdrawalTxFeeInVbytes()).thenReturn(17L);
            content.getChildren().add(wallet.getRoot());
            custom.setSelected(false);
            assertEquals("12", fee.getText());
            when(feeService.getTxFeePerVbyte()).thenReturn(Coin.valueOf(14));
            updates.set(2);
            String automaticText = fee.getText();

            content.getChildren().clear();
            when(feeService.getTxFeePerVbyte()).thenReturn(Coin.valueOf(16));
            updates.set(3);
            assertAll(() -> assertEquals("17", customText),
                    () -> assertEquals("14", automaticText),
                    () -> assertEquals(automaticText, fee.getText()),
                    () -> verify(preferences).setUseCustomWithdrawalTxFee(true),
                    () -> verify(preferences).setUseCustomWithdrawalTxFee(false));
        });
    }

    @Test
    void directSettingsLinksSkipTheLastTabButMenuVisitsRestoreIt() throws Exception {
        Assumptions.assumeTrue(isFxToolkitAvailable(), "JavaFX requires a display server");

        Navigation navigation = createNavigation();
        CachingViewLoader loader = mock(CachingViewLoader.class);
        Preferences preferences = mockPreferences();
        SettingsView settings = new SettingsView(loader, navigation, preferences);
        PreferencesView general = createGeneralView(false);
        TradingSettingsView trading = createTradingView(preferences);
        when(loader.load(PreferencesView.class)).thenReturn(general);
        when(loader.load(TradingSettingsView.class)).thenReturn(trading);
        List<String> visits = new ArrayList<>();

        runOnFxThread(() -> {
            loadFxml(PreferencesView.class, "PreferencesView.fxml", general);
            loadFxml(TradingSettingsView.class, "TradingSettingsView.fxml", trading);
            loadFxml(SettingsView.class, "SettingsView.fxml", settings);
            recordVisits(general.getRoot(), "General", visits);
            recordVisits(trading.getRoot(), "Trading", visits);

            // MainView attaches Settings as soon as Navigation announces the parent path.
            StackPane content = new StackPane();
            new Scene(content, 1020, 680);
            navigation.addListener((path, data) -> {
                if (path.size() == 2) {
                    if (path.tip() == SettingsView.class) {
                        content.getChildren().setAll(settings.getRoot());
                    } else {
                        content.getChildren().clear();
                    }
                }
            });
            navigation.navigateTo(MainView.class, SettingsView.class);
        });

        runOnFxThread(() -> {
            settings.getRoot().applyCss();
            settings.getRoot().layout();
            assertSame(PreferencesView.class, navigation.getCurrentPath().tip());
            assertEquals(List.of("General"), visits);
            navigation.navigateTo(MainView.class, MarketView.class);
            navigation.navigateTo(MainView.class, SettingsView.class, TradingSettingsView.class);
        });

        runOnFxThread(() -> {
            settings.getRoot().applyCss();
            settings.getRoot().layout();
            assertSame(TradingSettingsView.class, navigation.getCurrentPath().tip());
            assertEquals(List.of("General", "Trading"), visits);
            navigation.navigateTo(MainView.class, MarketView.class);
            navigation.navigateTo(MainView.class, SettingsView.class);
        });

        runOnFxThread(() -> {
            assertSame(TradingSettingsView.class, navigation.getCurrentPath().tip());
            assertEquals(List.of("General", "Trading", "Trading"), visits);
            navigation.navigateTo(MainView.class, MarketView.class);
            navigation.navigateTo(MainView.class, SettingsView.class);
            navigation.navigateTo(MainView.class, MarketView.class);
        });

        runOnFxThread(() -> {
            assertSame(MarketView.class, navigation.getCurrentPath().tip());
            assertEquals(List.of("General", "Trading", "Trading"), visits);
        });
    }

    private static void recordVisits(Node root, String tab, List<String> visits) {
        root.sceneProperty().addListener((observable, oldScene, scene) -> {
            if (scene != null) {
                visits.add(tab);
            }
        });
    }

    private static void assertTwoColumnLayout(GridPane root, GridPane leftGridPane, GridPane rightGridPane) {
        assertNotNull(root);
        assertNotNull(leftGridPane);
        assertNotNull(rightGridPane);
        assertNotEquals(leftGridPane, rightGridPane);
        assertSame(root, leftGridPane.getParent());
        assertSame(root, rightGridPane.getParent());

        assertEquals(3, root.getColumnConstraints().size());
        assertEquals(Priority.ALWAYS, root.getColumnConstraints().get(0).getHgrow());
        assertEquals(30.0, root.getColumnConstraints().get(1).getMinWidth());
        assertEquals(30.0, root.getColumnConstraints().get(1).getMaxWidth());
        assertEquals(Priority.ALWAYS, root.getColumnConstraints().get(2).getHgrow());

        assertEquals(0, GridPane.getColumnIndex(leftGridPane));
        assertEquals(0, GridPane.getRowIndex(leftGridPane));
        assertEquals(VPos.TOP, GridPane.getValignment(leftGridPane));
        assertEquals(Boolean.FALSE, GridPane.isFillHeight(leftGridPane));

        assertEquals(2, GridPane.getColumnIndex(rightGridPane));
        assertEquals(0, GridPane.getRowIndex(rightGridPane));
        assertEquals(VPos.TOP, GridPane.getValignment(rightGridPane));
        assertEquals(Boolean.FALSE, GridPane.isFillHeight(rightGridPane));
    }

    private static void assertSeparatorSpansHeight(GridPane root, GridPane leftGridPane) {
        Separator separator = root.getChildren().stream()
                .filter(Separator.class::isInstance)
                .map(Separator.class::cast)
                .findFirst()
                .orElse(null);
        assertNotNull(separator);
        assertEquals(1, GridPane.getColumnIndex(separator));
        assertTrue(separator.getBoundsInParent().getHeight() >= leftGridPane.getHeight() - 1.0);
    }

    private static void layoutInScrollPane(GridPane root, double width, double height) {
        ScrollPane scrollPane = new ScrollPane(root);
        scrollPane.setFitToWidth(true);
        Scene scene = new Scene(scrollPane, width, height);
        CssTheme.loadSceneStyles(scene, CssTheme.CSS_THEME_LIGHT, false);
        scrollPane.applyCss();
        scrollPane.layout();
        root.applyCss();
        root.layout();
    }

    @SuppressWarnings("unchecked")
    private static Navigation createNavigation() {
        return new Navigation(mock(PersistenceManager.class));
    }

    private Preferences mockPreferences() {
        Preferences preferences = mock(Preferences.class);
        when(preferences.getFiatCurrenciesAsObservable()).thenReturn(FXCollections.observableArrayList());
        when(preferences.getCryptoCurrenciesAsObservable()).thenReturn(FXCollections.observableArrayList());
        when(preferences.getTradeCurrenciesAsObservable()).thenReturn(FXCollections.observableArrayList());
        when(preferences.getBlockChainExplorer()).thenReturn(mock(BlockChainExplorer.class));
        when(preferences.getBsqBlockChainExplorer()).thenReturn(mock(BlockChainExplorer.class));
        when(preferences.isProcessBurningManAccountingData()).thenReturn(false);
        when(preferences.getBsqAverageTrimThreshold()).thenReturn(0.05);
        return preferences;
    }

    private PreferencesView createGeneralView(boolean skipInitialize) {
        Preferences preferences = mockPreferences();
        PreferencesViewModel model = mock(PreferencesViewModel.class);
        SecurityAdvisoryPresentation securityAdvisoryPresentation = mock(SecurityAdvisoryPresentation.class);
        ActiveSecurityAdvisoriesWindow activeSecurityAdvisoriesWindow = mock(ActiveSecurityAdvisoriesWindow.class);
        if (skipInitialize) {
            return new PreferencesView(model, preferences, securityAdvisoryPresentation, () -> activeSecurityAdvisoriesWindow) {
                @Override
                protected void prepareInitialize() {
                }

                @Override
                public void initialize() {
                }
            };
        }
        return new PreferencesView(model, preferences, securityAdvisoryPresentation, () -> activeSecurityAdvisoriesWindow) {
            @Override
            protected void activate() {
            }

            @Override
            protected void deactivate() {
            }
        };
    }

    private CurrencySettingsView createCurrencyView(boolean skipInitialize) {
        Preferences preferences = mockPreferences();
        AssetService assetService = mock(AssetService.class);
        FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
        if (skipInitialize) {
            return new CurrencySettingsView(preferences, assetService, filterPolicyService) {
                @Override
                protected void prepareInitialize() {
                }

                @Override
                public void initialize() {
                }
            };
        }
        return new CurrencySettingsView(preferences, assetService, filterPolicyService) {
            @Override
            protected void activate() {
            }

            @Override
            protected void deactivate() {
            }
        };
    }

    private TradingSettingsView createTradingView(Preferences preferences) {
        FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
        when(filterPolicyService.isAutoConfDisabled()).thenReturn(false);
        return new TradingSettingsView(preferences, mock(OfferFilterService.class), filterPolicyService,
                mock(User.class), mock(CoinFormatter.class)) {
            @Override
            protected void activate() {
            }

            @Override
            protected void deactivate() {
            }
        };
    }

    private WalletSettingsView createWalletView(Preferences preferences) {
        return new WalletSettingsView(preferences, mock(FeeService.class), mock(CoinFormatter.class)) {
            @Override
            protected void activate() {
            }

            @Override
            protected void deactivate() {
            }
        };
    }

    private DaoSettingsView createDaoView(Preferences preferences) {
        return new DaoSettingsView(preferences, mock(DaoFacade.class), mock(Config.class),
                mock(BurningManAccountingService.class), false, "", "", Config.UNSPECIFIED_PORT) {
            @Override
            protected void activate() {
            }

            @Override
            protected void deactivate() {
            }
        };
    }

    private static void loadFxml(Class<?> viewClass, String fxmlName, Object controller) throws Exception {
        URL fxmlUrl = Objects.requireNonNull(
                viewClass.getResource(fxmlName),
                fxmlName + " must be on classpath");
        FXMLLoader loader = new FXMLLoader(fxmlUrl);
        loader.setControllerFactory(type -> controller);
        loader.load();
    }

    private static Region fixedRegion(double width, double height) {
        Region region = new Region();
        region.setMinSize(width, height);
        region.setPrefSize(width, height);
        region.setMaxSize(Double.MAX_VALUE, height);
        return region;
    }

    private static boolean isFxToolkitAvailable() {
        if (fxToolkitAvailable != null) {
            return fxToolkitAvailable;
        }
        CountDownLatch latch = new CountDownLatch(1);
        try {
            Platform.startup(latch::countDown);
            fxToolkitAvailable = latch.await(10, TimeUnit.SECONDS);
        } catch (IllegalStateException alreadyStarted) {
            fxToolkitAvailable = true;
        } catch (Throwable unavailable) {
            fxToolkitAvailable = false;
        }
        return fxToolkitAvailable;
    }

    @FunctionalInterface
    private interface FxRunnable {
        void run() throws Exception;
    }

    private static void runOnFxThread(FxRunnable runnable) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Throwable> error = new AtomicReference<>();
        Platform.runLater(() -> {
            try {
                runnable.run();
            } catch (Throwable t) {
                error.set(t);
            } finally {
                latch.countDown();
            }
        });
        assertTrue(latch.await(10, TimeUnit.SECONDS));
        if (error.get() != null) {
            if (error.get() instanceof Exception e) {
                throw e;
            }
            if (error.get() instanceof Error e) {
                throw e;
            }
            throw new RuntimeException(error.get());
        }
    }

    private static Bounds sceneBounds(Node node) {
        return node.localToScene(node.getBoundsInLocal());
    }

    private static GridPane nearestGridPane(Node node) {
        Parent parent = node.getParent();
        while (parent != null) {
            if (parent instanceof GridPane gridPane) {
                return gridPane;
            }
            parent = parent.getParent();
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static <T> T getField(Class<?> owner, Object target, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(target);
    }
}
