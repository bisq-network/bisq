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

package bisq.desktop.main.market.trades;

import bisq.desktop.Navigation;
import bisq.desktop.common.model.ActivatableViewModel;
import bisq.desktop.main.MainView;
import bisq.desktop.main.settings.SettingsView;
import bisq.desktop.main.settings.currencies.CurrencySettingsView;
import bisq.desktop.util.CurrencyList;
import bisq.desktop.util.CurrencyListItem;
import bisq.desktop.util.GUIUtil;

import bisq.core.locale.CryptoCurrency;
import bisq.core.locale.CurrencyUtil;
import bisq.core.locale.GlobalSettings;
import bisq.core.locale.TradeCurrency;
import bisq.core.payment.stablecoin.StableCoinPaymentRail;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.trade.statistics.TradeStatistics3;
import bisq.core.trade.statistics.TradeStatisticsManager;
import bisq.core.user.Preferences;

import bisq.common.UserThread;
import bisq.common.util.CompletableFutureUtils;

import com.google.inject.Inject;

import javafx.scene.chart.XYChart;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;

import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.SetChangeListener;

import javafx.util.Pair;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

import javax.annotation.Nullable;

class TradesChartsViewModel extends ActivatableViewModel {
    static final int MAX_TICKS = 90;
    private static final int TAB_INDEX = 2;

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Enum
    ///////////////////////////////////////////////////////////////////////////////////////////

    // NOTE: For the code to work correctly, order must be from biggest to smallest duration:
    public enum TickUnit {
        YEAR,
        MONTH,
        WEEK,
        DAY,
        HOUR,
        MINUTE_10
    }

    // The payment methods of the trades of a currency which has stablecoins
    public enum PaymentMethodGroup {
        FIAT_AND_STABLECOINS,
        FIAT_ONLY,
        STABLECOINS_ONLY;

        boolean matches(String paymentMethodId) {
            boolean isStableCoin = StableCoinPaymentRail.find(paymentMethodId).isPresent();
            switch (this) {
                case FIAT_ONLY:
                    return !isStableCoin;
                case STABLECOINS_ONLY:
                    return isStableCoin;
                default:
                    return true;
            }
        }
    }

    private final TradeStatisticsManager tradeStatisticsManager;
    final Preferences preferences;
    private final PriceFeedService priceFeedService;
    private final Navigation navigation;

    private final SetChangeListener<TradeStatistics3> setChangeListener;
    final ObjectProperty<TradeCurrency> selectedTradeCurrencyProperty = new SimpleObjectProperty<>();
    final BooleanProperty showAllTradeCurrenciesProperty = new SimpleBooleanProperty(false);
    // Applies only to a single currency which has stablecoins, see getAppliedPaymentMethodGroup
    final ObjectProperty<PaymentMethodGroup> paymentMethodGroupProperty =
            new SimpleObjectProperty<>(PaymentMethodGroup.FIAT_AND_STABLECOINS);
    private final CurrencyList currencyListItems;
    private final CurrencyListItem showAllCurrencyListItem = new CurrencyListItem(new CryptoCurrency(GUIUtil.SHOW_ALL_FLAG, ""), -1);
    final ObservableList<TradeStatistics3> tradeStatisticsByCurrency = FXCollections.observableArrayList();
    final ObservableList<XYChart.Data<Number, Number>> priceItems = FXCollections.observableArrayList();
    final ObservableList<XYChart.Data<Number, Number>> volumeItems = FXCollections.observableArrayList();
    final ObservableList<XYChart.Data<Number, Number>> volumeInUsdItems = FXCollections.observableArrayList();
    private final List<Pair<Date, Set<TradeStatistics3>>> itemsPerInterval = new ArrayList<>();

    TickUnit tickUnit;
    private int selectedTabIndex;
    final Map<TickUnit, Map<Long, Long>> usdAveragePriceMapsPerTickUnit = new HashMap<>();
    private boolean fillTradeCurrenciesOnActivateCalled;
    private volatile boolean deactivateCalled;
    // Each async refilter and chart calculation takes a generation when it starts
    // on the user thread and applies its result only if the generation is still
    // current, so a result of a request that was superseded by a newer currency,
    // tick unit or trade statistics change is dropped instead of overwriting the
    // newer one. Both counters are read and written only on the user thread.
    private int refilterGeneration;
    private int chartGeneration;
    private int usdGeneration;


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor, lifecycle
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    TradesChartsViewModel(TradeStatisticsManager tradeStatisticsManager, Preferences preferences,
                          PriceFeedService priceFeedService, Navigation navigation) {
        this.tradeStatisticsManager = tradeStatisticsManager;
        this.preferences = preferences;
        this.priceFeedService = priceFeedService;
        this.navigation = navigation;

        setChangeListener = change -> {
            applyAsyncTradeStatisticsAndChartData("setChangeListener");
            fillTradeCurrencies();
        };

        String tradeChartsScreenCurrencyCode = preferences.getTradeChartsScreenCurrencyCode();
        showAllTradeCurrenciesProperty.set(isShowAllEntry(tradeChartsScreenCurrencyCode));

        TradeCurrency tradeCurrency = CurrencyUtil.getTradeCurrency(tradeChartsScreenCurrencyCode)
                .orElse(GlobalSettings.getDefaultTradeCurrency());
        selectedTradeCurrencyProperty.set(tradeCurrency);

        tickUnit = TickUnit.values()[preferences.getTradeStatisticsTickUnitIndex()];

        currencyListItems = new CurrencyList(this.preferences);
    }

    @Override
    protected void activate() {
        long ts = System.currentTimeMillis();
        deactivateCalled = false;

        tradeStatisticsManager.getObservableTradeStatisticsSet().addListener(setChangeListener);
        if (!fillTradeCurrenciesOnActivateCalled) {
            fillTradeCurrencies();
            fillTradeCurrenciesOnActivateCalled = true;
        }
        syncPriceFeedCurrency();
        setMarketPriceFeedCurrency();

        List<CompletableFuture<Boolean>> allFutures = new ArrayList<>();
        CompletableFuture<Boolean> task1Done = new CompletableFuture<>();
        allFutures.add(task1Done);
        CompletableFuture<Boolean> task2Done = new CompletableFuture<>();
        allFutures.add(task2Done);
        CompletableFutureUtils.allOf(allFutures)
                .whenComplete((res, throwable) -> {
                    if (deactivateCalled) {
                        return;
                    }
                    if (throwable != null) {
                        log.error(throwable.toString());
                        return;
                    }
                    // Both tasks completed: recompute the chart. Call it unconditionally - it reads
                    // the latest tradeStatisticsByCurrency and chartGeneration drops superseded
                    // results, so gating on task2 would only drop this corrective recompute.
                    UserThread.execute(this::applyAsyncChartData);
                });

        // We call applyAsyncUsdAveragePriceMapsPerTickUnit and applyAsyncTradeStatisticsForCurrency
        // in parallel for better performance
        applyAsyncUsdAveragePriceMapsPerTickUnit(task1Done);
        applyAsyncTradeStatisticsForCurrency(getCurrencyCode(), task2Done);

        log.debug("activate took {}", System.currentTimeMillis() - ts);
    }

    @Override
    protected void deactivate() {
        deactivateCalled = true;
        // Bump the generations so any in-flight refilter, chart, or USD-map result is dropped at
        // publish time instead of repopulating the model after the cleanup below runs.
        ++refilterGeneration;
        ++chartGeneration;
        ++usdGeneration;
        tradeStatisticsManager.getObservableTradeStatisticsSet().removeListener(setChangeListener);

        // We want to avoid to trigger listeners in the view so we delay a bit. Deactivate on model is called before
        // deactivate on view.
        UserThread.execute(() -> {
            usdAveragePriceMapsPerTickUnit.clear();
            tradeStatisticsByCurrency.clear();
            priceItems.clear();
            volumeItems.clear();
            volumeInUsdItems.clear();
            itemsPerInterval.clear();
        });
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Async calls
    ///////////////////////////////////////////////////////////////////////////////////////////

    private void applyAsyncUsdAveragePriceMapsPerTickUnit(CompletableFuture<Boolean> completeFuture) {
        long ts = System.currentTimeMillis();
        int generation = ++usdGeneration;
        ChartCalculations.getUsdAveragePriceMapsPerTickUnit(tradeStatisticsManager.getNavigableTradeStatisticsSet())
                .whenComplete((usdAveragePriceMapsPerTickUnit, throwable) -> {
                    if (deactivateCalled) {
                        return;
                    }
                    if (throwable != null) {
                        log.error("Error at applyAsyncUsdAveragePriceMapsPerTickUnit. {}", throwable.toString());
                        completeFuture.completeExceptionally(throwable);
                        return;
                    }
                    UserThread.execute(() -> {
                        if (generation != usdGeneration) {
                            // A later activation superseded this result; drop it instead of
                            // repopulating the model.
                            completeFuture.complete(false);
                            return;
                        }
                        this.usdAveragePriceMapsPerTickUnit.clear();
                        this.usdAveragePriceMapsPerTickUnit.putAll(usdAveragePriceMapsPerTickUnit);
                        log.debug("applyAsyncUsdAveragePriceMapsPerTickUnit took {}", System.currentTimeMillis() - ts);
                        completeFuture.complete(true);
                    });
                });
    }

    private CompletableFuture<Boolean> applyAsyncTradeStatisticsForCurrency(String currencyCode) {
        return applyAsyncTradeStatisticsForCurrency(currencyCode, null);
    }

    private CompletableFuture<Boolean> applyAsyncTradeStatisticsForCurrency(String currencyCode,
                                                                            @Nullable CompletableFuture<Boolean> completeFuture) {
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        long ts = System.currentTimeMillis();
        int generation = ++refilterGeneration;
        ChartCalculations.getTradeStatisticsForCurrency(tradeStatisticsManager.getObservableTradeStatisticsSet(),
                        currencyCode,
                        showAllTradeCurrenciesProperty.get(),
                        getAppliedPaymentMethodGroup())
                .whenComplete((list, throwable) -> {
                    if (deactivateCalled) {
                        return;
                    }
                    if (throwable != null) {
                        log.error("Error at applyAsyncTradeStatisticsForCurrency. {}", throwable.toString());
                        future.completeExceptionally(throwable);
                        if (completeFuture != null) {
                            completeFuture.completeExceptionally(throwable);
                        }
                        return;
                    }

                    UserThread.execute(() -> {
                        if (generation != refilterGeneration) {
                            // A newer refilter superseded this one, so we drop the
                            // stale result and complete the futures with false so
                            // callers do not run a chart update for it.
                            if (completeFuture != null) {
                                completeFuture.complete(false);
                            }
                            future.complete(false);
                            return;
                        }
                        tradeStatisticsByCurrency.setAll(list);
                        log.debug("applyAsyncTradeStatisticsForCurrency took {}", System.currentTimeMillis() - ts);
                        if (completeFuture != null) {
                            completeFuture.complete(true);
                        }
                        future.complete(true);
                    });
                });
        return future;
    }

    private void applyAsyncChartData() {
        long ts = System.currentTimeMillis();
        int generation = ++chartGeneration;
        ChartCalculations.getUpdateChartResult(new ArrayList<>(tradeStatisticsByCurrency),
                        tickUnit,
                        usdAveragePriceMapsPerTickUnit,
                        getCurrencyCode())
                .whenComplete((updateChartResult, throwable) -> {
                    if (deactivateCalled) {
                        return;
                    }
                    if (throwable != null) {
                        log.error("Error at applyAsyncChartData. {}", throwable.toString());
                        return;
                    }
                    UserThread.execute(() -> {
                        if (generation != chartGeneration) {
                            // A newer chart calculation superseded this one.
                            return;
                        }
                        itemsPerInterval.clear();
                        itemsPerInterval.addAll(updateChartResult.getItemsPerInterval());

                        priceItems.setAll(updateChartResult.getPriceItems());
                        volumeItems.setAll(updateChartResult.getVolumeItems());
                        volumeInUsdItems.setAll(updateChartResult.getVolumeInUsdItems());
                        log.debug("applyAsyncChartData took {}", System.currentTimeMillis() - ts);
                    });
                });
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // UI actions
    ///////////////////////////////////////////////////////////////////////////////////////////

    void onSetTradeCurrency(TradeCurrency tradeCurrency) {
        if (tradeCurrency != null) {
            String code = tradeCurrency.getCode();

            if (isEditEntry(code)) {
                navigation.navigateTo(MainView.class, SettingsView.class, CurrencySettingsView.class);
                return;
            }

            boolean showAllEntry = isShowAllEntry(code);
            if (showAllEntry || !code.equals(getCurrencyCode())) {
                paymentMethodGroupProperty.set(PaymentMethodGroup.FIAT_AND_STABLECOINS);
            }
            showAllTradeCurrenciesProperty.set(showAllEntry);
            if (showAllEntry) {
                priceFeedService.setCurrencyCode(GlobalSettings.getDefaultTradeCurrency().getCode());
            } else {
                selectedTradeCurrencyProperty.set(tradeCurrency);
                priceFeedService.setCurrencyCode(code);

            }
            preferences.setTradeChartsScreenCurrencyCode(code);

            applyAsyncTradeStatisticsAndChartData("onSetTradeCurrency");
        }
    }

    void onSetPaymentMethodGroup(PaymentMethodGroup paymentMethodGroup) {
        if (paymentMethodGroup != null && paymentMethodGroup != paymentMethodGroupProperty.get()) {
            paymentMethodGroupProperty.set(paymentMethodGroup);
            applyAsyncTradeStatisticsAndChartData("onSetPaymentMethodGroup");
        }
    }

    private void applyAsyncTradeStatisticsAndChartData(String caller) {
        applyAsyncTradeStatisticsForCurrency(getCurrencyCode())
                .whenComplete((result, throwable) -> {
                    if (deactivateCalled) {
                        return;
                    }
                    if (throwable != null) {
                        log.error("Error at {}/applyAsyncTradeStatisticsForCurrency. {}", caller, throwable.toString());
                        return;
                    }
                    if (Boolean.TRUE.equals(result)) {
                        applyAsyncChartData();
                    }
                });
    }

    void setTickUnit(TickUnit tickUnit) {
        this.tickUnit = tickUnit;
        preferences.setTradeStatisticsTickUnitIndex(tickUnit.ordinal());
        applyAsyncChartData();
    }

    void setSelectedTabIndex(int selectedTabIndex) {
        this.selectedTabIndex = selectedTabIndex;
        syncPriceFeedCurrency();
        setMarketPriceFeedCurrency();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Getters
    ///////////////////////////////////////////////////////////////////////////////////////////

    public String getCurrencyCode() {
        return selectedTradeCurrencyProperty.get() != null
                ? selectedTradeCurrencyProperty.get().getCode()
                : "";
    }

    // The trades of a currency can be filtered by their payment methods only if the currency has stablecoins
    boolean isPaymentMethodGroupAvailable() {
        return !showAllTradeCurrenciesProperty.get() && hasStableCoins(getCurrencyCode());
    }

    PaymentMethodGroup getAppliedPaymentMethodGroup() {
        return isPaymentMethodGroupAvailable() ? paymentMethodGroupProperty.get() : PaymentMethodGroup.FIAT_AND_STABLECOINS;
    }

    static boolean hasStableCoins(String currencyCode) {
        return Arrays.stream(StableCoinPaymentRail.values())
                .anyMatch(rail -> rail.getStableCoin().getPegCurrencyCode().equals(currencyCode));
    }

    public ObservableList<CurrencyListItem> getCurrencyListItems() {
        return currencyListItems.getObservableList();
    }

    public Optional<CurrencyListItem> getSelectedCurrencyListItem() {
        return currencyListItems.getObservableList().stream().filter(e -> e.tradeCurrency.equals(selectedTradeCurrencyProperty.get())).findAny();
    }

    long getTimeFromTickIndex(int tickIndex) {
        return ChartCalculations.getTimeFromTickIndex(tickIndex, itemsPerInterval);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Private
    ///////////////////////////////////////////////////////////////////////////////////////////

    private void fillTradeCurrencies() {
        // Don't use a set as we need all entries
        List<TradeCurrency> tradeCurrencyList = tradeStatisticsManager.getNavigableTradeStatisticsSet().parallelStream()
                .flatMap(e -> CurrencyUtil.getTradeCurrency(e.getCurrency()).stream())
                .collect(Collectors.toList());
        currencyListItems.updateWithCurrencies(tradeCurrencyList, showAllCurrencyListItem);
    }

    private void setMarketPriceFeedCurrency() {
        if (selectedTabIndex == TAB_INDEX) {
            if (showAllTradeCurrenciesProperty.get())
                priceFeedService.setCurrencyCode(GlobalSettings.getDefaultTradeCurrency().getCode());
            else
                priceFeedService.setCurrencyCode(getCurrencyCode());
        }
    }

    private void syncPriceFeedCurrency() {
        if (selectedTabIndex == TAB_INDEX)
            priceFeedService.setCurrencyCode(getCurrencyCode());
    }

    private boolean isShowAllEntry(@Nullable String id) {
        return id != null && id.equals(GUIUtil.SHOW_ALL_FLAG);
    }

    private boolean isEditEntry(@Nullable String id) {
        return id != null && id.equals(GUIUtil.EDIT_FLAG);
    }
}
