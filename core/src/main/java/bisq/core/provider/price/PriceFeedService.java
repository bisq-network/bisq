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

package bisq.core.provider.price;

import bisq.core.locale.CurrencyUtil;
import bisq.core.locale.TradeCurrency;
import bisq.core.monetary.Altcoin;
import bisq.core.monetary.Price;
import bisq.core.provider.PriceFeedNodeAddressProvider;
import bisq.core.provider.PriceHttpClient;
import bisq.core.provider.fee.FeeService;
import bisq.core.user.Preferences;

import bisq.network.http.HttpClient;

import bisq.common.Timer;
import bisq.common.UserThread;
import bisq.common.handlers.FaultHandler;
import bisq.common.util.MathUtils;

import com.google.inject.Inject;

import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.common.util.concurrent.SettableFuture;

import javafx.beans.property.IntegerProperty;
import javafx.beans.property.ReadOnlyIntegerProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;

import java.time.Instant;

import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.function.Consumer;

import lombok.extern.slf4j.Slf4j;

import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;

import static com.google.common.base.Preconditions.checkNotNull;

@Slf4j
public class PriceFeedService {
    private final HttpClient httpClient;
    private final PriceFeedNodeAddressProvider priceFeedNodeAddressProvider;
    private final Preferences preferences;
    private final FeeService feeService;

    private static final long PERIOD_SEC = 60;

    private final Map<String, MarketPrice> cache = new HashMap<>();
    @Nullable
    private PriceProvider priceProvider;
    @Nullable
    private Consumer<Double> priceConsumer;
    @Nullable
    private FaultHandler faultHandler;
    private String currencyCode;
    private final StringProperty currencyCodeProperty = new SimpleStringProperty();
    private final IntegerProperty updateCounter = new SimpleIntegerProperty(0);
    private long epochInMillisAtLastRequest;
    private long retryDelay = 1;
    private long requestTs;
    @Nullable
    private String baseUrlOfRespondingProvider;
    @Nullable
    private Timer requestTimer;
    @Nullable
    private Timer retryWithNewProviderTime;
    @Nullable
    private PriceRequest priceRequest;
    // After shutDown a callback queued before it can still schedule a retry and callers can still ask for prices,
    // so request checks it.
    private volatile boolean shutDownRequested;


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    public PriceFeedService(PriceHttpClient httpClient,
                            FeeService feeService,
                            @SuppressWarnings("SameParameterValue") PriceFeedNodeAddressProvider priceFeedNodeAddressProvider,
                            @SuppressWarnings("SameParameterValue") Preferences preferences) {
        this.httpClient = httpClient;
        this.priceFeedNodeAddressProvider = priceFeedNodeAddressProvider;
        this.preferences = preferences;
        this.feeService = feeService;

        // Do not use Guice for PriceProvider as we might create multiple instances.
        // Never construct a provider with an empty URL so startup succeeds even if all providers are excluded.
        String initialBaseUrl = priceFeedNodeAddressProvider.getBaseUrl();
        this.priceProvider = (initialBaseUrl == null || initialBaseUrl.isEmpty()) ?
                null :
                new PriceProvider(httpClient, initialBaseUrl);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // API
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void shutDown() {
        shutDownRequested = true;
        if (requestTimer != null) {
            requestTimer.stop();
            requestTimer = null;
        }
        if (retryWithNewProviderTime != null) {
            retryWithNewProviderTime.stop();
            retryWithNewProviderTime = null;
        }
        if (priceRequest != null) {
            priceRequest.shutDown();
        }
    }

    public void setCurrencyCodeOnInit() {
        if (getCurrencyCode() == null) {
            TradeCurrency preferredTradeCurrency = preferences.getPreferredTradeCurrency();
            String code = preferredTradeCurrency != null ? preferredTradeCurrency.getCode() : "USD";
            setCurrencyCode(code);
        }
    }

    public void startRequestingPrices() {
        request(true);
    }

    public boolean hasPrices() {
        return !cache.isEmpty();
    }

    public void requestPriceFeed(Consumer<Double> resultHandler, FaultHandler faultHandler) {
        this.priceConsumer = resultHandler;
        this.faultHandler = faultHandler;

        request(true);
    }

    public String getProviderNodeAddress() {
        return httpClient.getBaseUrl();
    }

    private void request(boolean repeatRequests) {
        if (shutDownRequested)
            return;

        // A ban of price relay nodes selects another node. A pending request still needs its provider, as its failure
        // starts a retry only if the provider is the current one.
        String baseUrl = priceFeedNodeAddressProvider.getBaseUrl();
        if (!httpClient.hasPendingRequest() && baseUrl != null && !baseUrl.isEmpty() &&
                (priceProvider == null || !baseUrl.equals(priceProvider.getBaseUrl())))
            priceProvider = new PriceProvider(httpClient, baseUrl);

        if (priceProvider == null) {
            log.warn("No price feed provider available, deferring price requests.");
            if (repeatRequests) {
                scheduleNextRequest();
            }
            return;
        }

        if (requestTs == 0)
            log.debug("request from provider {}",
                    priceFeedNodeAddressProvider.getBaseUrl());
        else
            log.debug("request from provider {} {} sec. after last request",
                    priceFeedNodeAddressProvider.getBaseUrl(),
                    (System.currentTimeMillis() - requestTs) / 1000d);

        requestTs = System.currentTimeMillis();

        baseUrlOfRespondingProvider = null;

        requestAllPrices(priceProvider, () -> {
            baseUrlOfRespondingProvider = priceProvider.getBaseUrl();

            // At applyPriceToConsumer we also check if price is not exceeding max. age for price data.
            boolean success = applyPriceToConsumer();
            if (success) {
                MarketPrice marketPrice = cache.get(currencyCode);
                if (marketPrice != null)
                    log.debug("Received new {} from provider {} after {} sec.",
                            marketPrice,
                            baseUrlOfRespondingProvider,
                            (System.currentTimeMillis() - requestTs) / 1000d);
                else
                    log.debug("Received new data from provider {} after {} sec. " +
                                    "Requested market price for currency {} was not provided. " +
                                    "That is expected if currency is not listed at provider.",
                            baseUrlOfRespondingProvider,
                            (System.currentTimeMillis() - requestTs) / 1000d,
                            currencyCode);
            } else {
                log.warn("applyPriceToConsumer was not successful. We retry with a new provider.");
                retryWithNewProvider();
            }
        }, (errorMessage, throwable) -> {
            if (throwable instanceof PriceRequestException) {
                String baseUrlOfFaultyRequest = ((PriceRequestException) throwable).priceProviderBaseUrl;
                String baseUrlOfCurrentRequest = priceProvider != null ? priceProvider.getBaseUrl() : "";
                if (baseUrlOfCurrentRequest.equals(baseUrlOfFaultyRequest)) {
                    log.warn("We received an error: baseUrlOfCurrentRequest={}, baseUrlOfFaultyRequest={}, error={}",
                            baseUrlOfCurrentRequest, baseUrlOfFaultyRequest, throwable.toString());
                    retryWithNewProvider();
                } else {
                    log.debug("We received an error from an earlier request. We have started a new request already so we ignore that error. " +
                                    "baseUrlOfCurrentRequest={}, baseUrlOfFaultyRequest={}",
                            baseUrlOfCurrentRequest, baseUrlOfFaultyRequest);
                }
            } else {
                log.warn("We received an error with throwable={}", throwable.toString());
                retryWithNewProvider();
            }

            if (faultHandler != null)
                faultHandler.handleFault(errorMessage, throwable);
        });

        if (repeatRequests) {
            scheduleNextRequest();
        }
    }

    private void scheduleNextRequest() {
        if (requestTimer != null)
            requestTimer.stop();

        long delay = PERIOD_SEC + new Random().nextInt(5);
        requestTimer = UserThread.runAfter(() -> {
            // If we have not received a result from the last request. We try a new provider.
            if (baseUrlOfRespondingProvider == null) {
                final String oldBaseUrl = priceProvider != null ? priceProvider.getBaseUrl() : "";
                setNewPriceProvider();
                String newBaseUrl = priceProvider != null ? priceProvider.getBaseUrl() : "";
                log.warn("We did not received a response from provider {}. " +
                        "We select the new provider {} and use that for a new request.", oldBaseUrl, newBaseUrl);
            }
            request(true);
        }, delay);
    }

    private void retryWithNewProvider() {
        // We increase retry delay each time until we reach PERIOD_SEC to not exceed requests.

        if (retryWithNewProviderTime != null) {
            // If we have a retry timer already running we keep the old one and return.
            return;
        }

        retryWithNewProviderTime = UserThread.runAfter(() -> {
            retryDelay = Math.min(retryDelay + 5, PERIOD_SEC);

            String oldBaseUrl = priceProvider != null ? priceProvider.getBaseUrl() : "";
            setNewPriceProvider();
            String newBaseUrl = priceProvider != null ? priceProvider.getBaseUrl() : "";
            log.warn("We received an error at the request from provider {}. " +
                    "We select the new provider {} and use that for a new request. retryDelay was {} sec.", oldBaseUrl, newBaseUrl, retryDelay);

            request(true);
            retryWithNewProviderTime = null;
        }, retryDelay);
    }

    private void setNewPriceProvider() {
        priceFeedNodeAddressProvider.selectNextProviderBaseUrl();
        String nextBaseUrl = priceFeedNodeAddressProvider.getBaseUrl();
        if (nextBaseUrl != null && !nextBaseUrl.isEmpty())
            priceProvider = new PriceProvider(httpClient, nextBaseUrl);
        else
            log.warn("We cannot create a new priceProvider because new base url is empty.");
    }

    @Nullable
    public MarketPrice getMarketPrice(String currencyCode) {
        return cache.getOrDefault(currencyCode, null);
    }

    // Notifies the listeners once for all prices. A node can receive many trade statistics at once, and a listener
    // can be costly, as the pass of the offer book over all offers.
    public void setBisqMarketPrices(Map<String, Price> priceByCurrencyCode) {
        boolean applied = false;
        for (Map.Entry<String, Price> entry : priceByCurrencyCode.entrySet()) {
            applied |= applyPriceToCache(entry.getKey(), entry.getValue());
        }
        if (applied) {
            updateCounter.set(updateCounter.get() + 1);
        }
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Setter
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void setCurrencyCode(String currencyCode) {
        if (this.currencyCode == null || !this.currencyCode.equals(currencyCode)) {
            this.currencyCode = currencyCode;
            currencyCodeProperty.set(currencyCode);
            if (priceConsumer != null)
                applyPriceToConsumer();
        }
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Getter
    ///////////////////////////////////////////////////////////////////////////////////////////

    public String getCurrencyCode() {
        return currencyCode;
    }

    public StringProperty currencyCodeProperty() {
        return currencyCodeProperty;
    }

    public ReadOnlyIntegerProperty updateCounterProperty() {
        return updateCounter;
    }

    public Date getLastRequestTimeStamp() {
        return new Date(epochInMillisAtLastRequest);
    }

    public void applyInitialBisqMarketPrice(Map<String, Price> priceByCurrencyCode) {
        priceByCurrencyCode.forEach(this::applyPriceToCache);
        updateCounter.set(updateCounter.get() + 1);
    }

    private boolean applyPriceToCache(String currencyCode, Price price) {
        if (!cache.containsKey(currencyCode) || !cache.get(currencyCode).isExternallyProvidedPrice()) {
            cache.put(currencyCode, new MarketPrice(currencyCode,
                    MathUtils.scaleDownByPowerOf10(price.getValue(), CurrencyUtil.isCryptoCurrency(currencyCode) ? 8 : 4),
                    0,
                    false));
            return true;
        }
        return false;
    }

    public Optional<Price> getBsqPrice() {
        MarketPrice bsqMarketPrice = getMarketPrice("BSQ");
        if (bsqMarketPrice != null) {
            long bsqPriceAsLong = MathUtils.roundDoubleToLong(MathUtils.scaleUpByPowerOf10(bsqMarketPrice.getPrice(), Altcoin.SMALLEST_UNIT_EXPONENT));
            return Optional.of(Price.valueOf("BSQ", bsqPriceAsLong));
        } else {
            return Optional.empty();
        }
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Private
    ///////////////////////////////////////////////////////////////////////////////////////////

    private boolean applyPriceToConsumer() {
        boolean result = false;
        String errorMessage = null;
        if (currencyCode != null) {
            String baseUrl = priceProvider != null ? priceProvider.getBaseUrl() : "";
            if (cache.containsKey(currencyCode)) {
                try {
                    MarketPrice marketPrice = cache.get(currencyCode);
                    if (marketPrice.isExternallyProvidedPrice()) {
                        if (marketPrice.isRecentPriceAvailable()) {
                            if (priceConsumer != null)
                                priceConsumer.accept(marketPrice.getPrice());
                            result = true;
                        } else {
                            errorMessage = "Price for currency " + currencyCode + " is outdated by " +
                                    (Instant.now().getEpochSecond() - marketPrice.getTimestampSec()) / 60 + " minutes. " +
                                    "Max. allowed age of price is " + MarketPrice.MARKET_PRICE_MAX_AGE_SEC / 60 + " minutes. " +
                                    "priceProvider=" + baseUrl + ". " +
                                    "marketPrice= " + marketPrice;
                        }
                    } else {
                        if (baseUrlOfRespondingProvider == null)
                            log.debug("Market price for currency " + currencyCode + " was not delivered by provider " +
                                    baseUrl + ". That is expected at startup.");
                        else
                            log.debug("Market price for currency " + currencyCode + " is not provided by the provider " +
                                    baseUrl + ". That is expected for currencies not listed at providers.");
                        result = true;
                    }
                } catch (Throwable t) {
                    errorMessage = "Exception at applyPriceToConsumer for currency " + currencyCode +
                            ". priceProvider=" + baseUrl + ". Exception=" + t;
                }
            } else {
                log.debug("We don't have a price for currency " + currencyCode + ". priceProvider=" + baseUrl +
                        ". That is expected for currencies not listed at providers.");
                result = true;
            }
        } else {
            errorMessage = "We don't have a currency yet set. That should never happen";
        }

        if (errorMessage != null) {
            log.warn(errorMessage);
            if (faultHandler != null)
                faultHandler.handleFault(errorMessage, new PriceRequestException(errorMessage));
        }
        updateCounter.set(updateCounter.get() + 1);

        return result;
    }

    private void requestAllPrices(PriceProvider provider, Runnable resultHandler, FaultHandler faultHandler) {
        if (httpClient.hasPendingRequest()) {
            log.debug("We have a pending request open. This is expected when we got repeated calls. We ignore that request. httpClient {}", httpClient);
            return;
        }

        priceRequest = new PriceRequest();
        SettableFuture<PricenodeDto> future = priceRequest.requestAllPrices(provider);
        Futures.addCallback(future, new FutureCallback<>() {
            @Override
            public void onSuccess(@Nullable PricenodeDto result) {
                UserThread.execute(() -> {
                    checkNotNull(result, "Result must not be null at requestAllPrices");
                    // Each currency rate has a different timestamp, depending on when
                    // the priceNode aggregate rate was calculated
                    // However, the request timestamp is when the pricenode was queried
                    epochInMillisAtLastRequest = System.currentTimeMillis();
                    result.getData().forEach(p ->
                            cache.put(p.currencyCode, new MarketPrice(p.currencyCode, p.price, p.timestampSec, true)));
                    if (result.getBitcoinFeesTs() > 0) {
                        feeService.updateFeeInfo(result.getBitcoinFeeInfo().btcTxFee, result.getBitcoinFeeInfo().btcMinTxFee);
                    }
                    resultHandler.run();
                });
            }

            @Override
            public void onFailure(@NotNull Throwable throwable) {
                UserThread.execute(() -> faultHandler.handleFault("Could not load marketPrices", throwable));
            }
        }, MoreExecutors.directExecutor());
    }
}
