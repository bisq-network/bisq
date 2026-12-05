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

import bisq.core.locale.Res;
import bisq.core.monetary.Price;
import bisq.core.offer.OfferDirection;
import bisq.core.offer.OpenOffer;
import bisq.core.offer.OpenOfferManager;
import bisq.core.provider.PriceFeedNodeAddressProvider;
import bisq.core.provider.PriceHttpClient;
import bisq.core.provider.fee.FeeService;
import bisq.core.provider.mempool.FeeValidationStatus;
import bisq.core.provider.mempool.MempoolService;
import bisq.core.provider.mempool.TxValidator;
import bisq.core.provider.price.MarketPrice;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.user.Preferences;

import bisq.network.p2p.P2PService;

import javafx.beans.property.SimpleIntegerProperty;

import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import java.time.Instant;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static bisq.core.offer.OfferMaker.btcUsdOffer;
import static bisq.core.offer.OfferMaker.direction;
import static bisq.core.offer.OfferMaker.price;
import static com.natpryce.makeiteasy.MakeItEasy.make;
import static com.natpryce.makeiteasy.MakeItEasy.with;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TriggerPriceServiceTest {
    @BeforeAll
    static void setUp() {
        Res.setBaseCurrencyCode("BTC");
        Res.setBaseCurrencyName("Bitcoin");
    }

    // A sell offer at a fixed price of 10 USD with a trigger price of 5 USD, which a market price of 1 USD falls below
    private static OpenOffer openOffer() {
        return new OpenOffer(make(btcUsdOffer.but(with(direction, OfferDirection.SELL), with(price, 100_000L))),
                50_000);
    }

    private static MarketPrice externalPrice(long ageInSeconds) {
        return new MarketPrice("USD", 1, Instant.now().getEpochSecond() - ageInSeconds, true);
    }

    @Test
    void priceFromTradeStatisticsDoesNotTriggerAnOffer() {
        PriceFeedService priceFeedService = new PriceFeedService(mock(PriceHttpClient.class), mock(FeeService.class),
                mock(PriceFeedNodeAddressProvider.class), mock(Preferences.class));
        priceFeedService.setBisqMarketPrices(Map.of("USD", Price.parse("USD", "1")));

        assertFalse(TriggerPriceService.wasTriggered(priceFeedService.getMarketPrice("USD"), openOffer()));
    }

    @Test
    void outdatedExternalPriceDoesNotTriggerAnOffer() {
        assertFalse(TriggerPriceService.wasTriggered(externalPrice(MarketPrice.MARKET_PRICE_MAX_AGE_SEC + 60),
                openOffer()));
    }

    // Positive control
    @Test
    void recentExternalPriceTriggersAnOffer() {
        assertTrue(TriggerPriceService.wasTriggered(externalPrice(60), openOffer()));
    }

    // The service checks the offers on every price feed update, which a received trade statistic also causes
    @Test
    void priceFeedUpdateDeactivatesAnOfferOnlyWithARecentExternalPrice() {
        OpenOffer openOffer = openOffer();
        OpenOfferManager openOfferManager = mock(OpenOfferManager.class);
        when(openOfferManager.getObservableList()).thenReturn(FXCollections.observableArrayList(openOffer));
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.isBootstrapped()).thenReturn(true);
        PriceFeedService priceFeedService = mock(PriceFeedService.class);
        SimpleIntegerProperty updateCounter = new SimpleIntegerProperty(0);
        when(priceFeedService.updateCounterProperty()).thenReturn(updateCounter);
        TriggerPriceService triggerPriceService = new TriggerPriceService(p2PService, openOfferManager,
                mock(MempoolService.class), priceFeedService);
        triggerPriceService.onAllServicesInitialized(message -> {
        });

        when(priceFeedService.getMarketPrice("USD")).thenReturn(new MarketPrice("USD", 1, 0, false));
        updateCounter.set(updateCounter.get() + 1);
        verify(openOfferManager, never()).deactivateOpenOffer(any(), any(), any());

        when(priceFeedService.getMarketPrice("USD")).thenReturn(externalPrice(60));
        updateCounter.set(updateCounter.get() + 1);
        verify(openOfferManager, times(1)).deactivateOpenOffer(any(), any(), any());
    }

    // The check of the fee tx of an own offer without a trigger price, started by price feed updates
    private static class OwnOfferFeeCheck {
        final OpenOffer openOffer = new OpenOffer(make(btcUsdOffer), 0);
        final ObservableList<OpenOffer> openOffers = FXCollections.observableArrayList(openOffer);
        final OpenOfferManager openOfferManager = mock(OpenOfferManager.class);
        final MempoolService mempoolService = mock(MempoolService.class);
        final SimpleIntegerProperty updateCounter = new SimpleIntegerProperty(0);
        final PriceFeedService priceFeedService = mock(PriceFeedService.class);
        final List<Consumer<TxValidator>> startedChecks = new ArrayList<>();
        final List<String> disabledNotifications = new ArrayList<>();
        long now = 1_000_000_000L;

        OwnOfferFeeCheck() {
            when(openOfferManager.getObservableList()).thenReturn(openOffers);
            P2PService p2PService = mock(P2PService.class);
            when(p2PService.isBootstrapped()).thenReturn(true);
            when(priceFeedService.updateCounterProperty()).thenReturn(updateCounter);
            when(priceFeedService.getMarketPrice("USD")).thenReturn(externalPrice(60));
            when(mempoolService.canCheckOwnOfferFee(any())).thenReturn(true);
            doAnswer(invocation -> startedChecks.add(invocation.getArgument(1)))
                    .when(mempoolService).validateOfferMakerTx(any(OfferPayload.class), any());
            new TriggerPriceService(p2PService, openOfferManager, mempoolService, priceFeedService, () -> now)
                    .onAllServicesInitialized(disabledNotifications::add);
        }

        void priceUpdate() {
            updateCounter.set(updateCounter.get() + 1);
        }

        void lastCheckEndsWith(FeeValidationStatus status) {
            TxValidator txValidator = mock(TxValidator.class);
            when(txValidator.getStatus()).thenReturn(status);
            startedChecks.get(startedChecks.size() - 1).accept(txValidator);
        }
    }

    @Test
    void aFeeTxWhichFailsTheCheckDeactivatesTheOwnOffer() {
        OwnOfferFeeCheck check = new OwnOfferFeeCheck();

        check.priceUpdate();
        check.lastCheckEndsWith(FeeValidationStatus.NACK_BTC_TX_NOT_FOUND);

        verify(check.openOfferManager).deactivateOpenOffer(same(check.openOffer), any(), any());
        assertEquals(FeeValidationStatus.NACK_BTC_TX_NOT_FOUND, check.openOffer.getFeeValidationStatus());
    }

    // An outage of the block explorers or an answer which the node cannot evaluate says nothing against the fee tx
    // which the node has made itself
    @ParameterizedTest
    @EnumSource(value = FeeValidationStatus.class, names = {"NACK_TX_LOOKUP_UNREACHABLE", "NACK_JSON_ERROR"})
    void aCheckWithoutVerdictKeepsTheOwnOfferActiveAndIsMadeAgainAfterTheDelay(FeeValidationStatus status) {
        OwnOfferFeeCheck check = new OwnOfferFeeCheck();

        check.priceUpdate();
        check.lastCheckEndsWith(status);

        verify(check.openOfferManager, never()).deactivateOpenOffer(any(), any(), any());
        assertEquals(FeeValidationStatus.NOT_CHECKED_YET, check.openOffer.getFeeValidationStatus());

        check.now += TriggerPriceService.FEE_CHECK_RETRY_DELAY_MS - 1;
        check.priceUpdate();
        assertEquals(1, check.startedChecks.size());

        check.now += 1;
        check.priceUpdate();
        assertEquals(2, check.startedChecks.size());

        check.lastCheckEndsWith(FeeValidationStatus.ACK_FEE_OK);
        check.now += TriggerPriceService.FEE_CHECK_RETRY_DELAY_MS;
        check.priceUpdate();
        assertEquals(2, check.startedChecks.size());
        assertEquals(FeeValidationStatus.ACK_FEE_OK, check.openOffer.getFeeValidationStatus());
    }

    // The price feed has no price for the currency of every offer. The check of the fee tx does not need one.
    @Test
    void theFeeTxOfAnOwnOfferIsCheckedAlsoWithoutAMarketPriceForItsCurrency() {
        OwnOfferFeeCheck check = new OwnOfferFeeCheck();
        when(check.priceFeedService.getMarketPrice("USD")).thenReturn(null);

        check.priceUpdate();
        check.lastCheckEndsWith(FeeValidationStatus.NACK_BTC_TX_NOT_FOUND);

        verify(check.openOfferManager).deactivateOpenOffer(same(check.openOffer), any(), any());
    }

    // A lookup can take minutes. Each price feed update would otherwise start another one for the same offer.
    @Test
    void aCheckOnItsWayIsNotStartedAgain() {
        OwnOfferFeeCheck check = new OwnOfferFeeCheck();

        check.priceUpdate();
        check.priceUpdate();
        check.now += TriggerPriceService.FEE_CHECK_RETRY_DELAY_MS;
        check.priceUpdate();

        assertEquals(1, check.startedChecks.size());
    }

    // A check which cannot be started gives no result. The offer is checked again after the delay. The listener of
    // the price feed updates hands the exception to the handler of uncaught exceptions.
    @Test
    void aCheckWhichCannotBeStartedIsMadeAgainAfterTheDelay() {
        OwnOfferFeeCheck check = new OwnOfferFeeCheck();
        doThrow(new IllegalStateException("test"))
                .doAnswer(invocation -> check.startedChecks.add(invocation.getArgument(1)))
                .when(check.mempoolService).validateOfferMakerTx(any(OfferPayload.class), any());

        check.priceUpdate();
        check.priceUpdate();
        assertEquals(0, check.startedChecks.size());
        verify(check.mempoolService, times(1)).validateOfferMakerTx(any(OfferPayload.class), any());

        check.now += TriggerPriceService.FEE_CHECK_RETRY_DELAY_MS;
        check.priceUpdate();
        assertEquals(1, check.startedChecks.size());
    }

    @Test
    void noCheckIsStartedWhileTheLookupsForOwnOffersAreTaken() {
        OwnOfferFeeCheck check = new OwnOfferFeeCheck();
        when(check.mempoolService.canCheckOwnOfferFee(any())).thenReturn(false);

        check.priceUpdate();

        assertEquals(0, check.startedChecks.size());
    }

    // While a lookup is on its way the user can cancel or edit the offer, replacing it with a new OpenOffer with the
    // same ID. Completing the old lookup must not deactivate the canceled offer or delay checking the edited one.
    @Test
    void aCheckCompletingAfterTheOfferWasEditedDoesNotDeactivateItOrBlockTheEditedOffer() {
        OwnOfferFeeCheck check = new OwnOfferFeeCheck();
        check.priceUpdate();
        assertEquals(1, check.startedChecks.size());

        check.openOffer.setState(OpenOffer.State.CANCELED);
        check.openOffers.remove(check.openOffer);
        OpenOffer editedOffer = new OpenOffer(check.openOffer.getOffer(), 0);
        check.openOffers.add(editedOffer);

        check.lastCheckEndsWith(FeeValidationStatus.NACK_BTC_TX_NOT_FOUND);

        verify(check.openOfferManager, never()).deactivateOpenOffer(any(), any(), any());
        assertTrue(check.disabledNotifications.isEmpty());
        assertEquals(OpenOffer.State.CANCELED, check.openOffer.getState());
        assertEquals(FeeValidationStatus.NOT_CHECKED_YET, check.openOffer.getFeeValidationStatus());

        check.priceUpdate();
        assertEquals(2, check.startedChecks.size());
    }

    @Test
    void aFailedCheckCompletingWhileTheOfferIsReservedDoesNotDeactivateItMidHandshake() {
        OwnOfferFeeCheck check = new OwnOfferFeeCheck();
        check.priceUpdate();
        check.openOffer.setState(OpenOffer.State.RESERVED);

        check.lastCheckEndsWith(FeeValidationStatus.NACK_BTC_TX_NOT_FOUND);

        verify(check.openOfferManager, never()).deactivateOpenOffer(any(), any(), any());
        assertTrue(check.disabledNotifications.isEmpty());
        assertEquals(OpenOffer.State.RESERVED, check.openOffer.getState());
        assertEquals(FeeValidationStatus.NOT_CHECKED_YET, check.openOffer.getFeeValidationStatus());

        // If the handshake fails and unreserves the offer, the next price update checks it again without delay
        check.openOffer.setState(OpenOffer.State.AVAILABLE);
        check.priceUpdate();
        assertEquals(2, check.startedChecks.size());
    }

    // OpenOfferManager.closeOpenOffer removes an offer from the observable list before setting its state to CLOSED or
    // CANCELED. Removing it must drop it from TriggerPriceService so later price updates do not trigger closed offers.
    @Test
    void aClosedOfferRemovedBeforeItsStateChangesIsNotTriggeredLater() {
        OpenOffer triggeredOffer = openOffer();
        ObservableList<OpenOffer> openOffers = FXCollections.observableArrayList(triggeredOffer);
        OpenOfferManager openOfferManager = mock(OpenOfferManager.class);
        when(openOfferManager.getObservableList()).thenReturn(openOffers);
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.isBootstrapped()).thenReturn(true);
        PriceFeedService priceFeedService = mock(PriceFeedService.class);
        SimpleIntegerProperty updateCounter = new SimpleIntegerProperty(0);
        when(priceFeedService.updateCounterProperty()).thenReturn(updateCounter);
        new TriggerPriceService(p2PService, openOfferManager, mock(MempoolService.class), priceFeedService)
                .onAllServicesInitialized(message -> {
                });

        triggeredOffer.setState(OpenOffer.State.RESERVED);
        openOffers.remove(triggeredOffer);
        triggeredOffer.setState(OpenOffer.State.CLOSED);

        when(priceFeedService.getMarketPrice("USD")).thenReturn(externalPrice(60));
        updateCounter.set(updateCounter.get() + 1);

        verify(openOfferManager, never()).deactivateOpenOffer(any(), any(), any());
    }
}
