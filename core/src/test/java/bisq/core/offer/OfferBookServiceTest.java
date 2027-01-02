package bisq.core.offer;

import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.offer.bsq_swap.BsqSwapOfferPayload;
import bisq.core.provider.price.PriceFeedService;

import bisq.network.p2p.NetworkNotReadyException;
import bisq.network.p2p.P2PService;

import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.handlers.ResultHandler;

import java.nio.file.Files;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static bisq.core.offer.OfferMaker.btcUsdOffer;
import static com.natpryce.makeiteasy.MakeItEasy.make;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class OfferBookServiceTest {
    private P2PService p2PService;
    private OfferBookService service;
    private FilterPolicyService filterPolicyService;

    @BeforeEach
    public void setUp() throws Exception {
        p2PService = mock(P2PService.class);
        PriceFeedService priceFeedService = mock(PriceFeedService.class);
        filterPolicyService = mock(FilterPolicyService.class);
        when(filterPolicyService.isTradingDisabled()).thenReturn(false);
        service = new OfferBookService(p2PService,
                priceFeedService,
                filterPolicyService,
                Files.createTempDirectory("storage").toFile(),
                false);
    }

    // A maker which stops BSQ swaps lets its BSQ swap offers expire, also if it gets the funds for one
    @Test
    public void testABsqSwapOfferIsNeitherAddedNorRefreshedWhileBsqSwapsAreStopped() {
        Res.setup();
        when(filterPolicyService.isBsqSwapDisabled()).thenReturn(true);
        Offer bsqSwapOffer = new Offer(mock(BsqSwapOfferPayload.class));
        AtomicReference<String> addError = new AtomicReference<>();
        AtomicReference<String> refreshError = new AtomicReference<>();

        service.addOffer(bsqSwapOffer, () -> fail("offer was added"), addError::set);
        service.refreshTTL(bsqSwapOffer.getOfferPayloadBase(), () -> fail("offer was refreshed"), refreshError::set);

        assertEquals(Res.get("offerbook.warning.bsqSwapsStopped"), addError.get());
        assertEquals(Res.get("offerbook.warning.bsqSwapsStopped"), refreshError.get());
        assertTrue(service.isPublicationStopped(bsqSwapOffer));
        verify(p2PService, never()).addProtectedStorageEntry(any());
        verify(p2PService, never()).refreshTTL(any());

        Offer bisqV1Offer = make(btcUsdOffer);
        assertFalse(service.isPublicationStopped(bisqV1Offer));
        service.addOffer(bisqV1Offer, () -> {
        }, error -> {
        });
        service.refreshTTL(bisqV1Offer.getOfferPayloadBase(), () -> {
        }, error -> {
        });

        verify(p2PService).addProtectedStorageEntry(bisqV1Offer.getOfferPayloadBase());
        verify(p2PService).refreshTTL(bisqV1Offer.getOfferPayloadBase());
    }

    @Test
    public void testAddOfferReportsSynchronousNetworkNotReadyThroughErrorHandler() {
        when(p2PService.addProtectedStorageEntry(any())).thenThrow(new NetworkNotReadyException());

        AtomicBoolean resultHandled = new AtomicBoolean(false);
        AtomicReference<String> error = new AtomicReference<>();
        service.addOffer(make(btcUsdOffer), () -> resultHandled.set(true), error::set);

        assertEquals("Add offer failed: the P2P network is not bootstrapped yet", error.get());
        assertFalse(resultHandled.get());
        verify(p2PService).addProtectedStorageEntry(any());
    }

    @Test
    public void testRemoveOfferReportsSynchronousNetworkNotReadyThroughErrorHandler() {
        when(p2PService.removeData(any())).thenThrow(new NetworkNotReadyException());

        AtomicBoolean resultHandled = new AtomicBoolean(false);
        AtomicReference<String> error = new AtomicReference<>();
        service.removeOffer(make(btcUsdOffer).getOfferPayloadBase(), () -> resultHandled.set(true), error::set);

        assertEquals("Remove offer failed: the P2P network is not bootstrapped yet", error.get());
        assertFalse(resultHandled.get());
        verify(p2PService).removeData(any());
    }

    @Test
    public void testRemoveOfferToleratesMissingHandlersWhenNetworkNotReady() {
        when(p2PService.removeData(any())).thenThrow(new NetworkNotReadyException());

        assertDoesNotThrow(() ->
                service.removeOffer(make(btcUsdOffer).getOfferPayloadBase(),
                        (ResultHandler) null,
                        (ErrorMessageHandler) null));
        verify(p2PService).removeData(any());
    }

    @Test
    public void testRefreshTTLReportsSynchronousNetworkNotReadyThroughErrorHandler() {
        when(p2PService.refreshTTL(any())).thenThrow(new NetworkNotReadyException());

        AtomicBoolean resultHandled = new AtomicBoolean(false);
        AtomicReference<String> error = new AtomicReference<>();
        service.refreshTTL(make(btcUsdOffer).getOfferPayloadBase(), () -> resultHandled.set(true), error::set);

        assertEquals("Refresh TTL failed: the P2P network is not bootstrapped yet.", error.get());
        assertFalse(resultHandled.get());
        verify(p2PService).refreshTTL(any());
    }

    @Test
    public void testAddOfferAndRefreshTTLAreRefusedWhileAnUpdateIsRequired() {
        Res.setup();
        when(filterPolicyService.isTradingDisabled()).thenReturn(true);
        AtomicReference<String> addError = new AtomicReference<>();
        AtomicReference<String> refreshError = new AtomicReference<>();

        service.addOffer(make(btcUsdOffer), () -> fail("offer was added"), addError::set);
        service.refreshTTL(make(btcUsdOffer).getOfferPayloadBase(), () -> fail("offer was refreshed"),
                refreshError::set);

        assertEquals(Res.get("popup.warning.mandatoryUpdate.trading"), addError.get());
        assertEquals(Res.get("popup.warning.mandatoryUpdate.trading"), refreshError.get());
        assertTrue(service.isPublicationStopped(make(btcUsdOffer)));
        verify(p2PService, never()).addProtectedStorageEntry(any());
        verify(p2PService, never()).refreshTTL(any());
    }

    // No update ends this stop, so the reason does not ask for one
    @Test
    public void testAddOfferAndRefreshTTLAreRefusedWhileTradingIsStoppedOnAllVersions() {
        Res.setup();
        when(filterPolicyService.isTradingDisabled()).thenReturn(true);
        when(filterPolicyService.isTradingDisabledOnAllVersions()).thenReturn(true);
        AtomicReference<String> addError = new AtomicReference<>();
        AtomicReference<String> refreshError = new AtomicReference<>();

        service.addOffer(make(btcUsdOffer), () -> fail("offer was added"), addError::set);
        service.refreshTTL(make(btcUsdOffer).getOfferPayloadBase(), () -> fail("offer was refreshed"),
                refreshError::set);

        assertEquals(Res.get("popup.warning.tradingStopped"), addError.get());
        assertEquals(Res.get("popup.warning.tradingStopped"), refreshError.get());
        assertTrue(service.isPublicationStopped(make(btcUsdOffer)));
        verify(p2PService, never()).addProtectedStorageEntry(any());
        verify(p2PService, never()).refreshTTL(any());
    }

    // Like a required update, a pause lets the own offers expire
    @Test
    public void testAddOfferAndRefreshTTLAreRefusedWhileNewTradesArePaused() {
        Res.setup();
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);
        AtomicReference<String> addError = new AtomicReference<>();
        AtomicReference<String> refreshError = new AtomicReference<>();

        service.addOffer(make(btcUsdOffer), () -> fail("offer was added"), addError::set);
        service.refreshTTL(make(btcUsdOffer).getOfferPayloadBase(), () -> fail("offer was refreshed"),
                refreshError::set);

        assertEquals(Res.get("popup.warning.newTradesPaused"), addError.get());
        assertEquals(Res.get("popup.warning.newTradesPaused"), refreshError.get());
        assertTrue(service.isPublicationStopped(make(btcUsdOffer)));
        verify(p2PService, never()).addProtectedStorageEntry(any());
        verify(p2PService, never()).refreshTTL(any());
    }
}
