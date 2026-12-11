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

package bisq.core.offer.bisq_v1;

import bisq.core.locale.CurrencyUtil;
import bisq.core.locale.Res;
import bisq.core.monetary.Altcoin;
import bisq.core.monetary.Price;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferDirection;
import bisq.core.offer.OpenOffer;
import bisq.core.offer.OpenOfferManager;
import bisq.core.provider.mempool.FeeValidationStatus;
import bisq.core.provider.mempool.MempoolService;
import bisq.core.provider.price.MarketPrice;
import bisq.core.provider.price.PriceFeedService;

import bisq.network.p2p.BootstrapListener;
import bisq.network.p2p.P2PService;

import bisq.common.util.MathUtils;

import org.bitcoinj.utils.Fiat;

import javax.inject.Inject;
import javax.inject.Singleton;

import javafx.beans.property.IntegerProperty;
import javafx.beans.property.SimpleIntegerProperty;

import javafx.collections.ListChangeListener;

import com.google.common.annotations.VisibleForTesting;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import lombok.extern.slf4j.Slf4j;

import static bisq.common.util.MathUtils.roundDoubleToLong;
import static bisq.common.util.MathUtils.scaleUpByPowerOf10;


@Slf4j
@Singleton
public class TriggerPriceService {
    // A check of the fee transaction of an own offer which gives no verdict is made again, but not before this time
    // after the start of the last check. During an outage of the block explorers a lookup takes minutes.
    @VisibleForTesting
    static final long FEE_CHECK_RETRY_DELAY_MS = TimeUnit.MINUTES.toMillis(10);

    private final P2PService p2PService;
    private final OpenOfferManager openOfferManager;
    private final MempoolService mempoolService;
    private final PriceFeedService priceFeedService;
    private final Map<String, Set<OpenOffer>> openOffersByCurrency = new HashMap<>();
    private final LongSupplier clock;
    private final Set<String> offerIdsWithFeeCheckOnItsWay = new HashSet<>();
    private final Map<String, Long> lastFeeCheckStartByOfferId = new HashMap<>();
    private Consumer<String> offerDisabledHandler;
    public final IntegerProperty updateCounter = new SimpleIntegerProperty(0);

    @Inject
    public TriggerPriceService(P2PService p2PService,
                               OpenOfferManager openOfferManager,
                               MempoolService mempoolService,
                               PriceFeedService priceFeedService) {
        this(p2PService, openOfferManager, mempoolService, priceFeedService, System::currentTimeMillis);
    }

    @VisibleForTesting
    TriggerPriceService(P2PService p2PService,
                        OpenOfferManager openOfferManager,
                        MempoolService mempoolService,
                        PriceFeedService priceFeedService,
                        LongSupplier clock) {
        this.p2PService = p2PService;
        this.openOfferManager = openOfferManager;
        this.mempoolService = mempoolService;
        this.priceFeedService = priceFeedService;
        this.clock = clock;
    }

    public void onAllServicesInitialized(Consumer<String> offerDisabledHandler) {
        this.offerDisabledHandler = offerDisabledHandler;
        if (p2PService.isBootstrapped()) {
            onBootstrapComplete();
        } else {
            p2PService.addP2PServiceListener(new BootstrapListener() {
                @Override
                public void onDataReceived() {
                    onBootstrapComplete();
                }
            });
        }
    }

    private void onBootstrapComplete() {
        openOfferManager.getObservableList().addListener((ListChangeListener<OpenOffer>) c -> {
            c.next();
            if (c.wasAdded()) {
                onAddedOpenOffers(c.getAddedSubList());
            }
            if (c.wasRemoved()) {
                onRemovedOpenOffers(c.getRemoved());
            }
        });
        onAddedOpenOffers(openOfferManager.getObservableList());

        priceFeedService.updateCounterProperty().addListener((observable, oldValue, newValue) -> onPriceFeedChanged(false));
        onPriceFeedChanged(true);
    }

    // Only the trigger price needs a market price. The check of the fee tx is also made for an offer in a currency
    // for which the price feed has no price.
    private void onPriceFeedChanged(boolean bootstrapping) {
        openOffersByCurrency.forEach((currencyCode, openOffers) -> {
            MarketPrice marketPrice = priceFeedService.getMarketPrice(currencyCode);
            openOffers.stream()
                    .filter(openOffer -> !openOffer.isDeactivated())
                    .forEach(openOffer -> {
                        if (marketPrice != null) {
                            checkPriceThreshold(marketPrice, openOffer);
                        }
                        if (!bootstrapping) {
                            maybeCheckOfferFee(openOffer);
                        }
                    });
        });
    }

    public static boolean wasTriggered(MarketPrice marketPrice, OpenOffer openOffer) {
        Price price = openOffer.getOffer().getPrice();
        // Only a recent price from the price feed triggers an offer, not a price derived from trade statistics
        if (price == null || marketPrice == null || !marketPrice.isRecentExternalPriceAvailable()) {
            return false;
        }

        String currencyCode = openOffer.getOffer().getCurrencyCode();
        boolean cryptoCurrency = CurrencyUtil.isCryptoCurrency(currencyCode);
        int smallestUnitExponent = cryptoCurrency ?
                Altcoin.SMALLEST_UNIT_EXPONENT :
                Fiat.SMALLEST_UNIT_EXPONENT;
        long marketPriceAsLong = roundDoubleToLong(
                scaleUpByPowerOf10(marketPrice.getPrice(), smallestUnitExponent));
        long triggerPrice = openOffer.getTriggerPrice();
        if (triggerPrice <= 0) {
            return false;
        }

        OfferDirection direction = openOffer.getOffer().getDirection();
        boolean isSellOffer = direction == OfferDirection.SELL;
        boolean condition = isSellOffer && !cryptoCurrency || !isSellOffer && cryptoCurrency;
        return condition ?
                marketPriceAsLong < triggerPrice :
                marketPriceAsLong > triggerPrice;
    }

    private void checkPriceThreshold(MarketPrice marketPrice, OpenOffer openOffer) {
        Offer offer = openOffer.getOffer();
        if (offer.isBsqSwapOffer()) {
            return;
        }

        if (wasTriggered(marketPrice, openOffer)) {
            String currencyCode = offer.getCurrencyCode();
            int smallestUnitExponent = CurrencyUtil.isCryptoCurrency(currencyCode) ?
                    Altcoin.SMALLEST_UNIT_EXPONENT :
                    Fiat.SMALLEST_UNIT_EXPONENT;
            long triggerPrice = openOffer.getTriggerPrice();

            log.info("Market price exceeded the trigger price of the open offer.\n" +
                            "We deactivate the open offer with ID {}.\nCurrency: {};\nOffer direction: {};\n" +
                            "Market price: {};\nTrigger price: {}",
                    offer.getShortId(),
                    currencyCode,
                    offer.getDirection(),
                    marketPrice.getPrice(),
                    MathUtils.scaleDownByPowerOf10(triggerPrice, smallestUnitExponent)
            );
            deactivateOpenOffer(openOffer, Res.get("openOffer.triggered", openOffer.getOffer().getShortId()));
        }
    }

    private void maybeCheckOfferFee(OpenOffer openOffer) {
        Offer offer = openOffer.getOffer();
        if (offer.isBsqSwapOffer()) {
            return;
        }

        // check the offer fee if it has not been done before
        if (openOffer.getState() != OpenOffer.State.AVAILABLE ||
                openOffer.getFeeValidationStatus() != FeeValidationStatus.NOT_CHECKED_YET) {
            return;
        }

        String offerId = offer.getId();
        long now = clock.getAsLong();
        Long lastFeeCheckStart = lastFeeCheckStartByOfferId.get(offerId);
        if (offerIdsWithFeeCheckOnItsWay.contains(offerId) ||
                lastFeeCheckStart != null && now - lastFeeCheckStart < FEE_CHECK_RETRY_DELAY_MS) {
            return;
        }

        OfferPayload offerPayload = offer.getOfferPayload().orElseThrow();
        if (!mempoolService.canCheckOwnOfferFee(offerPayload)) {
            return;
        }

        offerIdsWithFeeCheckOnItsWay.add(offerId);
        lastFeeCheckStartByOfferId.put(offerId, now);
        try {
            startFeeCheck(openOffer, offerPayload);
        } catch (RuntimeException e) {
            // No result will come
            offerIdsWithFeeCheckOnItsWay.remove(offerId);
            throw e;
        }
    }

    private void startFeeCheck(OpenOffer openOffer, OfferPayload offerPayload) {
        Offer offer = openOffer.getOffer();
        String offerId = offer.getId();
        mempoolService.validateOfferMakerTx(offerPayload, (txValidator -> {
            offerIdsWithFeeCheckOnItsWay.remove(offerId);
            if (!openOfferManager.getObservableList().contains(openOffer)) {
                lastFeeCheckStartByOfferId.remove(offerId);
                return;
            }
            FeeValidationStatus status = txValidator.getStatus();
            if (isNoVerdictOnOwnFeeTx(status)) {
                log.info("The check of the fee tx of own offer {} gave no verdict ({}). It is made again later.",
                        offer.getShortId(), status.name());
                return;
            }

            lastFeeCheckStartByOfferId.remove(offerId);
            if (status.fail()) {
                if (openOffer.getState() != OpenOffer.State.AVAILABLE) {
                    return;
                }
                openOffer.setFeeValidationStatus(status);
                deactivateOpenOffer(openOffer, Res.get("openOffer.deactivated.feeValidationIssue",
                        openOffer.getOffer().getShortId(), openOffer.getFeeValidationStatus()));
            } else {
                openOffer.setFeeValidationStatus(status);
            }
        }));
    }

    // No block explorer was reached, or the node could not evaluate the answer. The node of the maker created the
    // fee tx itself, so that says nothing against it. A taker refuses the offer on the same result.
    private static boolean isNoVerdictOnOwnFeeTx(FeeValidationStatus status) {
        return status == FeeValidationStatus.NACK_TX_LOOKUP_UNREACHABLE ||
                status == FeeValidationStatus.NACK_JSON_ERROR;
    }

    private void deactivateOpenOffer(OpenOffer openOffer, String message) {
        openOfferManager.deactivateOpenOffer(openOffer, () -> { }, errorMessage -> { });
        log.info(message);
        if (offerDisabledHandler != null) {
            offerDisabledHandler.accept(message);   // shows notification on screen
        }
        // tells the UI layer (Open Offers View) to update its contents
        updateCounter.set(updateCounter.get() + 1);
    }

    private void onAddedOpenOffers(List<? extends OpenOffer> openOffers) {
        openOffers.forEach(openOffer -> {
            String currencyCode = openOffer.getOffer().getCurrencyCode();
            openOffersByCurrency.putIfAbsent(currencyCode, new HashSet<>());
            openOffersByCurrency.get(currencyCode).add(openOffer);

            MarketPrice marketPrice = priceFeedService.getMarketPrice(openOffer.getOffer().getCurrencyCode());
            if (marketPrice != null) {
                checkPriceThreshold(marketPrice, openOffer);
            }
        });
    }

    private void onRemovedOpenOffers(List<? extends OpenOffer> openOffers) {
        openOffers.forEach(openOffer -> {
            lastFeeCheckStartByOfferId.remove(openOffer.getId());
            String currencyCode = openOffer.getOffer().getCurrencyCode();
            if (openOffersByCurrency.containsKey(currencyCode)) {
                Set<OpenOffer> set = openOffersByCurrency.get(currencyCode);
                set.remove(openOffer);
                if (set.isEmpty()) {
                    openOffersByCurrency.remove(currencyCode);
                }
            }
        });
    }
}
