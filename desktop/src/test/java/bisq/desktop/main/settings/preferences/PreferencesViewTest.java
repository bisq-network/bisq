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

import bisq.desktop.components.TitledGroupBg;
import bisq.desktop.main.notices.NoticePresentation;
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
import bisq.core.user.Preferences;
import bisq.core.user.User;
import bisq.core.util.coin.CoinFormatter;

import bisq.common.config.Config;

import javafx.application.Platform;
import javafx.fxml.FXMLLoader;

import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

import javafx.geometry.Bounds;
import javafx.geometry.VPos;

import javafx.collections.FXCollections;

import java.lang.reflect.Field;

import java.net.URL;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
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

    // Runs headlessly without a display server so CI verifies the FXML column decoupling and
    // GridPane layout math on every platform.
    @Test
    void fxmlDecouplesLeftAndRightColumnsHeadlessly() throws Exception {
        PreferencesView view = createPreferencesView(true);
        loadFxml(view);

        GridPane root = view.getRoot();
        GridPane leftGridPane = getField(view, "leftGridPane");
        GridPane rightGridPane = getField(view, "rightGridPane");

        assertNotNull(root);
        assertNotNull(leftGridPane, "PreferencesView.fxml must inject leftGridPane");
        assertNotNull(rightGridPane, "PreferencesView.fxml must inject rightGridPane");
        assertNotEquals(leftGridPane, rightGridPane);
        assertSame(root, leftGridPane.getParent());
        assertSame(root, rightGridPane.getParent());

        assertEquals(3, root.getColumnConstraints().size());
        assertEquals(310.0, root.getColumnConstraints().get(0).getMinWidth());
        assertEquals(310.0, root.getColumnConstraints().get(0).getMaxWidth());
        assertEquals(30.0, root.getColumnConstraints().get(1).getMinWidth());
        assertEquals(Priority.ALWAYS, root.getColumnConstraints().get(2).getHgrow());
        assertEquals(605.0, root.getColumnConstraints().get(2).getMinWidth());

        assertEquals(0, GridPane.getColumnIndex(leftGridPane));
        assertEquals(0, GridPane.getRowIndex(leftGridPane));
        assertEquals(VPos.TOP, GridPane.getValignment(leftGridPane));
        assertEquals(Boolean.FALSE, GridPane.isFillHeight(leftGridPane));
        assertEquals(1, leftGridPane.getColumnConstraints().size());
        assertEquals(310.0, leftGridPane.getColumnConstraints().get(0).getMaxWidth());

        assertEquals(2, GridPane.getColumnIndex(rightGridPane));
        assertEquals(0, GridPane.getRowIndex(rightGridPane));
        assertEquals(VPos.TOP, GridPane.getValignment(rightGridPane));
        assertEquals(Boolean.FALSE, GridPane.isFillHeight(rightGridPane));
        assertEquals(2, rightGridPane.getColumnConstraints().size());
        for (ColumnConstraints column : rightGridPane.getColumnConstraints()) {
            assertEquals(Priority.ALWAYS, column.getHgrow());
            assertEquals(300.0, column.getMinWidth());
            assertEquals(50.0, column.getPercentWidth());
        }

        // Simulate 13 compact left-column rows alongside a tall 342 px right-column list block.
        List<Region> leftRows = new ArrayList<>();
        for (int row = 0; row < 13; row++) {
            Region item = fixedRegion(310, 40);
            leftGridPane.add(item, 0, row);
            leftRows.add(item);
        }
        Region rightLeftList = fixedRegion(300, 342);
        Region rightRightList = fixedRegion(300, 342);
        rightGridPane.add(rightLeftList, 0, 2);
        rightGridPane.add(rightRightList, 1, 2);

        root.resize(1200, root.prefHeight(1200));
        root.layout();

        for (int row = 1; row < leftRows.size(); row++) {
            double gap = leftRows.get(row).getBoundsInParent().getMinY()
                    - leftRows.get(row - 1).getBoundsInParent().getMaxY();
            assertEquals(leftGridPane.getVgap(), gap, 0.5,
                    "Right-column height must not stretch left-column row " + row);
        }
        assertEquals(rightLeftList.getWidth(), rightRightList.getWidth(), 1.0,
                "Right-column currency lists should split width evenly");
    }

    @Test
    void initializedViewKeepsLeftColumnRowsCompactAndRightSectionsSeparate() throws Exception {
        Assumptions.assumeTrue(isFxToolkitAvailable(),
                "JavaFX toolkit requires a display server on headless Linux");

        runOnFxThread(() -> {
            PreferencesView view = createPreferencesView(false);
            loadFxml(view);

            GridPane root = view.getRoot();
            ScrollPane scrollPane = new ScrollPane(root);
            scrollPane.setFitToWidth(true);
            Scene scene = new Scene(scrollPane, 1200, 800);
            CssTheme.loadSceneStyles(scene, CssTheme.CSS_THEME_LIGHT, false);
            scrollPane.applyCss();
            scrollPane.layout();
            root.applyCss();
            root.layout();

            GridPane leftGridPane = getField(view, "leftGridPane");
            GridPane rightGridPane = getField(view, "rightGridPane");
            Node coldStorage = getField(view, "coldStorageReminderThresholdInputTextField");
            ToggleButton avoidStandbyMode = getField(view, "avoidStandbyMode");
            ToggleButton useBitcoinUrisToggle = getField(view, "useBitcoinUrisToggle");
            ToggleButton useBisqWalletForFundingToggle = getField(view, "useBisqWalletForFundingToggle");
            ToggleButton showOwnOffers = getField(view, "showOwnOffersInOfferBook");
            ToggleButton daoToggle = getField(view, "processBurningManAccountingDataToggleButton");
            TitledGroupBg daoOptionsTitledGroupBg = getField(view, "daoOptionsTitledGroupBg");
            Node autoConfirmToggle = getField(view, "autoConfirmXmrToggle");
            Node autoConfServiceAddr = getField(view, "autoConfServiceAddressTf");
            Node tradeLimitToggle = getField(view, "tradeLimitToggle");
            ComboBox<?> preferredTradeCurrency = getField(view, "preferredTradeCurrencyComboBox");
            ListView<?> fiatCurrenciesListView = getField(view, "fiatCurrenciesListView");
            ListView<?> cryptoCurrenciesListView = getField(view, "cryptoCurrenciesListView");
            ComboBox<?> fiatCurrenciesComboBox = getField(view, "fiatCurrenciesComboBox");
            ComboBox<?> cryptoCurrenciesComboBox = getField(view, "cryptoCurrenciesComboBox");

            assertSame(leftGridPane, nearestGridPane(coldStorage));
            assertSame(leftGridPane, nearestGridPane(useBitcoinUrisToggle));
            assertSame(leftGridPane, nearestGridPane(useBisqWalletForFundingToggle));
            assertSame(leftGridPane, nearestGridPane(showOwnOffers));
            assertSame(leftGridPane, nearestGridPane(daoToggle));
            assertSame(leftGridPane, daoOptionsTitledGroupBg.getParent());
            assertEquals(1, GridPane.getColumnSpan(daoOptionsTitledGroupBg));
            if (avoidStandbyMode != null) {
                assertSame(leftGridPane, nearestGridPane(avoidStandbyMode));
            }

            assertSame(rightGridPane, nearestGridPane(preferredTradeCurrency));
            assertSame(rightGridPane, nearestGridPane(fiatCurrenciesListView));
            assertSame(rightGridPane, nearestGridPane(cryptoCurrenciesListView));
            assertSame(rightGridPane, nearestGridPane(fiatCurrenciesComboBox));
            assertSame(rightGridPane, nearestGridPane(cryptoCurrenciesComboBox));
            assertSame(rightGridPane, nearestGridPane(autoConfirmToggle).getParent());
            assertSame(rightGridPane, nearestGridPane(tradeLimitToggle).getParent());

            Integer fiatRowSpan = GridPane.getRowSpan(fiatCurrenciesListView.getParent());
            Integer cryptoRowSpan = GridPane.getRowSpan(cryptoCurrenciesListView.getParent());
            assertTrue(fiatRowSpan == null || fiatRowSpan == 1,
                    "Fiat currencies container must not span multiple rows");
            assertTrue(cryptoRowSpan == null || cryptoRowSpan == 1,
                    "Crypto currencies container must not span multiple rows");

            Separator separator = root.getChildren().stream()
                    .filter(Separator.class::isInstance)
                    .map(Separator.class::cast)
                    .findFirst()
                    .orElse(null);
            assertNotNull(separator);
            assertEquals(1, GridPane.getColumnIndex(separator));
            assertTrue(separator.getBoundsInParent().getHeight() >= leftGridPane.getHeight() - 1.0,
                    "Vertical separator should span the full height of the left column");

            // Verify left-column toggle gaps are compact (before the fix, row 11 had ~46-49 px
            // empty gaps above and below it caused by the 6-row ListView span on the right).
            Bounds coldBounds = sceneBounds(coldStorage);
            Bounds urisBounds = sceneBounds(useBitcoinUrisToggle);
            Bounds fundingBounds = sceneBounds(useBisqWalletForFundingToggle);
            if (avoidStandbyMode != null) {
                Bounds standbyBounds = sceneBounds(avoidStandbyMode);
                assertTrue(standbyBounds.getMinY() - coldBounds.getMaxY() <= 10.0,
                        "Unexpected vertical gap above avoidStandbyMode");
                assertTrue(urisBounds.getMinY() - standbyBounds.getMaxY() <= 10.0,
                        "Unexpected vertical gap between avoidStandbyMode and useBitcoinUrisToggle");
            } else {
                assertTrue(urisBounds.getMinY() - coldBounds.getMaxY() <= 10.0,
                        "Unexpected vertical gap above useBitcoinUrisToggle");
            }
            assertTrue(fundingBounds.getMinY() - urisBounds.getMaxY() <= 10.0,
                    "Unexpected vertical gap between useBitcoinUrisToggle and useBisqWalletForFundingToggle");

            // Verify right-column sections are stacked cleanly without overlap and with balanced widths.
            Bounds autoConfEnd = sceneBounds(autoConfServiceAddr);
            Bounds tradeLimitBounds = sceneBounds(tradeLimitToggle);
            Bounds prefCurrencyBounds = sceneBounds(preferredTradeCurrency);
            Bounds fiatListBounds = sceneBounds(fiatCurrenciesListView);
            Bounds cryptoListBounds = sceneBounds(cryptoCurrenciesListView);

            assertTrue(tradeLimitBounds.getMinY() - autoConfEnd.getMaxY() >= Layout.GROUP_DISTANCE,
                    "Trade limits section must stay separated below Auto-Confirm XMR");
            assertTrue(prefCurrencyBounds.getMinY() - tradeLimitBounds.getMaxY() >= Layout.GROUP_DISTANCE,
                    "Display currencies section must stay separated below Trade Limits");
            assertEquals(10 * Layout.LIST_ROW_HEIGHT + 2, fiatListBounds.getHeight(), 1.0);
            assertEquals(10 * Layout.LIST_ROW_HEIGHT + 2, cryptoListBounds.getHeight(), 1.0);
            // Crypto list has a 20 px left margin inside its 50% column.
            assertEquals(fiatListBounds.getWidth(), cryptoListBounds.getWidth() + 20.0, 2.0,
                    "Fiat and crypto currency lists should share right-side width evenly");
        });
    }

    private PreferencesView createPreferencesView(boolean skipInitialize) {
        Preferences preferences = mock(Preferences.class);
        when(preferences.getFiatCurrenciesAsObservable()).thenReturn(FXCollections.observableArrayList());
        when(preferences.getCryptoCurrenciesAsObservable()).thenReturn(FXCollections.observableArrayList());
        when(preferences.getTradeCurrenciesAsObservable()).thenReturn(FXCollections.observableArrayList());
        when(preferences.isProcessBurningManAccountingData()).thenReturn(false);
        when(preferences.getBsqAverageTrimThreshold()).thenReturn(0.05);

        FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
        when(filterPolicyService.isAutoConfDisabled()).thenReturn(false);

        PreferencesViewModel model = mock(PreferencesViewModel.class);
        FeeService feeService = mock(FeeService.class);
        AssetService assetService = mock(AssetService.class);
        OfferFilterService offerFilterService = mock(OfferFilterService.class);
        NoticePresentation noticePresentation = mock(NoticePresentation.class);
        DaoFacade daoFacade = mock(DaoFacade.class);
        Config config = mock(Config.class);
        User user = mock(User.class);
        BurningManAccountingService burningManAccountingService = mock(BurningManAccountingService.class);
        CoinFormatter formatter = mock(CoinFormatter.class);

        if (skipInitialize) {
            return new PreferencesView(model, preferences, feeService, assetService, offerFilterService,
                    filterPolicyService, noticePresentation, daoFacade, config, user,
                    burningManAccountingService, formatter, false, "", "", Config.UNSPECIFIED_PORT) {
                @Override
                protected void prepareInitialize() {
                }

                @Override
                public void initialize() {
                }
            };
        }

        return new PreferencesView(model, preferences, feeService, assetService, offerFilterService,
                filterPolicyService, noticePresentation, daoFacade, config, user,
                burningManAccountingService, formatter, false, "", "", Config.UNSPECIFIED_PORT) {
            @Override
            protected void activate() {
            }

            @Override
            protected void deactivate() {
            }
        };
    }

    private static void loadFxml(PreferencesView view) throws Exception {
        URL fxmlUrl = Objects.requireNonNull(
                PreferencesView.class.getResource("PreferencesView.fxml"),
                "PreferencesView.fxml must be on classpath");
        FXMLLoader loader = new FXMLLoader(fxmlUrl);
        loader.setControllerFactory(type -> view);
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
    private static <T> T getField(Object target, String name) throws ReflectiveOperationException {
        Field field = PreferencesView.class.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(target);
    }
}
