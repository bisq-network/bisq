package bisq.core.offer;

import bisq.core.api.CoreContext;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.dao.DaoFacade;
import bisq.core.dao.state.DaoStateService;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.monetary.Price;
import bisq.core.offer.availability.AvailabilityResult;
import bisq.core.offer.availability.messages.OfferAvailabilityRequest;
import bisq.core.offer.bisq_v1.CreateOfferService;
import bisq.core.offer.bisq_v1.OfferPayload;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.testutil.ManualTimer;
import bisq.core.trade.ClosedTradableManager;
import bisq.core.trade.model.TradableList;
import bisq.core.user.Preferences;

import bisq.network.p2p.NetworkNotReadyException;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.peers.PeerManager;

import bisq.common.FrameRateTimer;
import bisq.common.UserThread;
import bisq.common.crypto.PubKeyRing;
import bisq.common.file.CorruptedStorageFileHandler;
import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.handlers.ResultHandler;
import bisq.common.persistence.PersistenceManager;

import javafx.beans.property.SimpleIntegerProperty;

import java.nio.file.Files;


import java.util.Collections;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import static bisq.core.offer.OfferMaker.btcUsdOffer;
import static com.natpryce.makeiteasy.MakeItEasy.make;
import static com.natpryce.makeiteasy.MakeItEasy.with;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.*;

public class OpenOfferManagerTest {
    private PersistenceManager<TradableList<OpenOffer>> persistenceManager;
    private CoreContext coreContext;
    private final FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);

    @BeforeEach
    public void setUp() throws Exception {
        var corruptedStorageFileHandler = mock(CorruptedStorageFileHandler.class);
        var storageDir = Files.createTempDirectory("storage").toFile();
        persistenceManager = new PersistenceManager<>(storageDir, null, corruptedStorageFileHandler);
        coreContext = new CoreContext();
    }

    @AfterEach
    public void tearDown() {
        persistenceManager.shutdown();
    }

    @Test
    public void testStartEditOfferForActiveOffer() {
        P2PService p2PService = mock(P2PService.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        OpenOfferManager manager = new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                null,
                null,
                null,
                offerBookService,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );

        AtomicBoolean startEditOfferSuccessful = new AtomicBoolean(false);


        doAnswer(invocation -> {
            ((ResultHandler) invocation.getArgument(1)).handleResult();
            return null;
        }).when(offerBookService).deactivateOffer(any(OfferPayload.class), any(ResultHandler.class), any(ErrorMessageHandler.class));

        final OpenOffer openOffer = new OpenOffer(make(btcUsdOffer));

        ResultHandler resultHandler = () -> startEditOfferSuccessful.set(true);

        manager.editOpenOfferStart(openOffer, resultHandler, null);

        verify(offerBookService, times(1)).deactivateOffer(any(OfferPayload.class), any(ResultHandler.class), any(ErrorMessageHandler.class));

        assertTrue(startEditOfferSuccessful.get());

    }

    @Test
    public void testStartEditOfferForDeactivatedOffer() {
        P2PService p2PService = mock(P2PService.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        OpenOfferManager manager = new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                null,
                null,
                null,
                offerBookService,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );

        AtomicBoolean startEditOfferSuccessful = new AtomicBoolean(false);

        ResultHandler resultHandler = () -> startEditOfferSuccessful.set(true);

        final OpenOffer openOffer = new OpenOffer(make(btcUsdOffer));
        openOffer.setState(OpenOffer.State.DEACTIVATED);

        manager.editOpenOfferStart(openOffer, resultHandler, null);
        assertTrue(startEditOfferSuccessful.get());

    }

    @Test
    public void testStartEditOfferForOfferThatIsCurrentlyEdited() {
        P2PService p2PService = mock(P2PService.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        OpenOfferManager manager = new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                null,
                null,
                null,
                offerBookService,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );

        AtomicBoolean startEditOfferSuccessful = new AtomicBoolean(false);

        ResultHandler resultHandler = () -> startEditOfferSuccessful.set(true);

        final OpenOffer openOffer = new OpenOffer(make(btcUsdOffer));
        openOffer.setState(OpenOffer.State.DEACTIVATED);

        manager.editOpenOfferStart(openOffer, resultHandler, null);
        assertTrue(startEditOfferSuccessful.get());

        startEditOfferSuccessful.set(false);

        manager.editOpenOfferStart(openOffer, resultHandler, null);
        assertTrue(startEditOfferSuccessful.get());
    }

    @Test
    public void testBsqSwapOfferAvailabilityDoesNotRequireBisqV1Payload() throws Exception {
        P2PService p2PService = mock(P2PService.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        PriceFeedService priceFeedService = mock(PriceFeedService.class);
        Preferences preferences = mock(Preferences.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        when(preferences.getIgnoreTradersList()).thenReturn(Collections.emptyList());
        OpenOfferManager manager = new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                null,
                null,
                null,
                offerBookService,
                null,
                priceFeedService,
                preferences,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );

        Offer offer = mock(Offer.class);
        when(offer.isBsqSwapOffer()).thenReturn(true);
        when(offer.getPrice()).thenReturn(Price.valueOf("BSQ", 100_000L));
        when(offer.getOfferPayload()).thenReturn(Optional.empty());
        OpenOffer openOffer = new OpenOffer(offer);
        NodeAddress peer = new NodeAddress("taker.onion", 9999);
        OfferAvailabilityRequest request = new OfferAvailabilityRequest("swap-offer-id",
                mock(PubKeyRing.class),
                1,
                false,
                0);

        OpenOfferManager.AvailabilityCheckResult result = manager.checkAvailabilityForAvailableOpenOffer(openOffer,
                request,
                peer);

        assertEquals(AvailabilityResult.AVAILABLE, result.availabilityResult);
        verify(offer, never()).getOfferPayload();
    }

    // The TradeManager ignores a take offer request for the offer in that time, so the offer counts as taken, as a
    // reserved offer does. The answer does not depend on the ignore list or on the price check.
    @Test
    public void testOfferIsTakenWhileTakeOfferHandshakeIsPending() {
        P2PService p2PService = mock(P2PService.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        PriceFeedService priceFeedService = mock(PriceFeedService.class);
        Preferences preferences = mock(Preferences.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        when(preferences.getIgnoreTradersList()).thenReturn(Collections.emptyList());
        OpenOfferManager manager = new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                null,
                null,
                null,
                offerBookService,
                null,
                priceFeedService,
                preferences,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );

        // The mock is a BSQ swap offer only so that the answer without a pending handshake needs no mediator and no
        // refund agent. The check for a pending handshake comes before the offer type is read.
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn("offer-id");
        when(offer.isBsqSwapOffer()).thenReturn(true);
        when(offer.getPrice()).thenReturn(Price.valueOf("BSQ", 100_000L));
        OpenOffer openOffer = new OpenOffer(offer);
        NodeAddress peer = new NodeAddress("taker.onion", 9999);
        OfferAvailabilityRequest request = new OfferAvailabilityRequest("offer-id",
                mock(PubKeyRing.class),
                1,
                false,
                0);

        // Without the TradeManager no handshake is pending
        assertEquals(AvailabilityResult.AVAILABLE,
                manager.checkAvailabilityForAvailableOpenOffer(openOffer, request, peer).availabilityResult);

        manager.setTakeOfferHandshakePending("other-offer-id"::equals);
        assertEquals(AvailabilityResult.AVAILABLE,
                manager.checkAvailabilityForAvailableOpenOffer(openOffer, request, peer).availabilityResult);
        verify(preferences, times(2)).getIgnoreTradersList();

        manager.setTakeOfferHandshakePending("offer-id"::equals);
        OpenOfferManager.AvailabilityCheckResult result = manager.checkAvailabilityForAvailableOpenOffer(openOffer,
                request,
                peer);

        assertEquals(AvailabilityResult.OFFER_TAKEN, result.availabilityResult);
        assertNull(result.mediatorNodeAddress);
        assertNull(result.refundAgentNodeAddress);
        verify(preferences, times(2)).getIgnoreTradersList();
    }

    @Test
    public void testStartEditOfferClearsEditStateOnDeactivateFailure() {
        P2PService p2PService = mock(P2PService.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        OpenOfferManager manager = new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                null,
                null,
                null,
                offerBookService,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );

        final OpenOffer openOffer = new OpenOffer(make(btcUsdOffer));

        // The offer book service reports a synchronous NetworkNotReadyException from P2PService
        // through the error handler (converted at that boundary). Without clearing the edit
        // state this would leave the offer stuck in edit mode until the next restart.
        doAnswer(invocation -> {
            ((ErrorMessageHandler) invocation.getArgument(2)).handleErrorMessage("not bootstrapped");
            return null;
        }).when(offerBookService).deactivateOffer(any(OfferPayload.class), any(ResultHandler.class), any(ErrorMessageHandler.class));

        AtomicBoolean firstEditErrorHandled = new AtomicBoolean(false);
        manager.editOpenOfferStart(openOffer, () -> {
        }, errorMessage -> firstEditErrorHandled.set(true));
        assertTrue(firstEditErrorHandled.get());

        // Let the second edit's deactivation succeed.
        doAnswer(invocation -> {
            ((ResultHandler) invocation.getArgument(1)).handleResult();
            return null;
        }).when(offerBookService).deactivateOffer(any(OfferPayload.class), any(ResultHandler.class), any(ErrorMessageHandler.class));

        AtomicBoolean secondEditSuccessful = new AtomicBoolean(false);
        manager.editOpenOfferStart(openOffer, () -> secondEditSuccessful.set(true), null);
        assertTrue(secondEditSuccessful.get());
        // This verify is the assertion that actually distinguishes cleared from leaked state: if
        // the entry had leaked, the second editOpenOfferStart would short-circuit on the
        // "already in edit mode" check and never reach deactivateOffer, so it would be called
        // only once. Two invocations prove the edit state was cleared.
        verify(offerBookService, times(2)).deactivateOffer(any(OfferPayload.class), any(ResultHandler.class), any(ErrorMessageHandler.class));
    }

    @Test
    public void testRemoveAllOpenOffersReportsAggregatedFailure() {
        P2PService p2PService = mock(P2PService.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        OpenOfferManager manager = new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                mock(BtcWalletService.class),
                null,
                null,
                offerBookService,
                mock(ClosedTradableManager.class),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );
        manager.getObservableList().add(new OpenOffer(make(btcUsdOffer)));

        // Every removal fails, e.g. before the P2P network is bootstrapped. The aggregated
        // outcome must be the error path: a caller about to replace or empty the wallet must
        // not proceed while the offer is still persisted locally and alive on the network.
        doAnswer(invocation -> {
            ((ErrorMessageHandler) invocation.getArgument(2)).handleErrorMessage("not bootstrapped");
            return null;
        }).when(offerBookService).removeOffer(any(OfferPayloadBase.class), any(), any(ErrorMessageHandler.class));

        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        try {
            AtomicBoolean completed = new AtomicBoolean(false);
            AtomicReference<String> errorMessage = new AtomicReference<>();
            manager.removeAllOpenOffers(() -> completed.set(true), errorMessage::set);
            ManualTimer.firePendingTimers();

            assertFalse(completed.get());
            assertNotNull(errorMessage.get());
            assertEquals(1, manager.getObservableList().size());
        } finally {
            ManualTimer.clear();
            UserThread.setTimerClass(FrameRateTimer.class);
        }
    }

    @Test
    public void testRemoveAllOpenOffersReportsFailureWhenAnySingleRemovalFailed() {
        P2PService p2PService = mock(P2PService.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        OpenOfferManager manager = new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                mock(BtcWalletService.class),
                null,
                null,
                offerBookService,
                mock(ClosedTradableManager.class),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );
        OpenOffer failingOffer = new OpenOffer(make(btcUsdOffer));
        OpenOffer succeedingOffer = new OpenOffer(make(btcUsdOffer.but(with(OfferMaker.id, "5678"))));
        manager.getObservableList().add(failingOffer);
        manager.getObservableList().add(succeedingOffer);

        // One removal succeeds, one fails: a single failure must already yield the error
        // outcome, as the destructive callers need every offer gone.
        doAnswer(invocation -> {
            OfferPayloadBase payload = invocation.getArgument(0);
            if (payload.getId().equals(failingOffer.getId())) {
                ((ErrorMessageHandler) invocation.getArgument(2)).handleErrorMessage("not bootstrapped");
            } else {
                ((ResultHandler) invocation.getArgument(1)).handleResult();
            }
            return null;
        }).when(offerBookService).removeOffer(any(OfferPayloadBase.class), any(), any(ErrorMessageHandler.class));

        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        try {
            AtomicBoolean completed = new AtomicBoolean(false);
            AtomicReference<String> errorMessage = new AtomicReference<>();
            manager.removeAllOpenOffers(() -> completed.set(true), errorMessage::set);
            ManualTimer.firePendingTimers();

            assertFalse(completed.get());
            assertNotNull(errorMessage.get());
            assertTrue(errorMessage.get().contains(failingOffer.getId()));
            assertEquals(1, manager.getObservableList().size());
            assertEquals(failingOffer.getId(), manager.getObservableList().get(0).getId());
        } finally {
            ManualTimer.clear();
            UserThread.setTimerClass(FrameRateTimer.class);
        }
    }

    @Test
    public void testRemoveAllOpenOffersCompletesOnceAllRemovalsSucceeded() {
        P2PService p2PService = mock(P2PService.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        OpenOfferManager manager = new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                mock(BtcWalletService.class),
                null,
                null,
                offerBookService,
                mock(ClosedTradableManager.class),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );
        manager.getObservableList().add(new OpenOffer(make(btcUsdOffer)));

        doAnswer(invocation -> {
            ((ResultHandler) invocation.getArgument(1)).handleResult();
            return null;
        }).when(offerBookService).removeOffer(any(OfferPayloadBase.class), any(), any(ErrorMessageHandler.class));

        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        try {
            AtomicBoolean completed = new AtomicBoolean(false);
            AtomicReference<String> errorMessage = new AtomicReference<>();
            manager.removeAllOpenOffers(() -> completed.set(true), errorMessage::set);
            ManualTimer.firePendingTimers();

            assertTrue(completed.get());
            assertNull(errorMessage.get());
            assertTrue(manager.getObservableList().isEmpty());
        } finally {
            ManualTimer.clear();
            UserThread.setTimerClass(FrameRateTimer.class);
        }
    }

    @Test
    public void testRemoveAllOpenOffersWithoutOffersCompletes() {
        P2PService p2PService = mock(P2PService.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        OpenOfferManager manager = new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                mock(BtcWalletService.class),
                null,
                null,
                offerBookService,
                mock(ClosedTradableManager.class),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );

        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        try {
            AtomicBoolean completed = new AtomicBoolean(false);
            AtomicReference<String> errorMessage = new AtomicReference<>();
            manager.removeAllOpenOffers(() -> completed.set(true), errorMessage::set);
            ManualTimer.firePendingTimers();

            assertTrue(completed.get());
            assertNull(errorMessage.get());
        } finally {
            ManualTimer.clear();
            UserThread.setTimerClass(FrameRateTimer.class);
        }
    }

    // The maker fee comes from the DAO state, so no maker fee transaction may be created from a state which is not in sync
    @Test
    public void testPlaceOfferIsRefusedUnlessTheDaoStateIsInSync() {
        Res.setup();
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        CreateOfferService createOfferService = mock(CreateOfferService.class);
        DaoFacade daoFacade = mock(DaoFacade.class);
        OpenOfferManager manager = new OpenOfferManager(coreContext,
                createOfferService,
                null,
                null,
                p2PService,
                null,
                null,
                null,
                mock(OfferBookService.class),
                null,
                null,
                null,
                null,
                null,
                null,
                daoFacade,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );
        Offer offer = make(btcUsdOffer);
        AtomicReference<String> errorMessage = new AtomicReference<>();

        when(daoFacade.isDaoStateReadyAndInSync()).thenReturn(false);
        manager.placeOffer(offer, 0.15, true, false, 0, transaction -> fail("offer was placed"), errorMessage::set);

        String daoStateNotReady = Res.get("popup.warning.daoStateNotReady");
        assertEquals(daoStateNotReady, errorMessage.get());
        assertEquals(daoStateNotReady, offer.getErrorMessage(), "the create offer screen shows the error of the offer");
        verifyNoInteractions(createOfferService);

        when(daoFacade.isDaoStateReadyAndInSync()).thenReturn(true);
        manager.placeOffer(offer, 0.15, true, false, 0, transaction -> { }, errorMessage::set);

        verify(createOfferService).getReservedFundsForOffer(any(), any(), anyDouble(), anyDouble());
    }

    // A stopped version cannot publish the offer, so the maker must not pay the fee
    @Test
    public void testPlaceOfferIsRefusedForAVersionWhichIsNotAllowedToTrade() {
        Res.setup();
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        CreateOfferService createOfferService = mock(CreateOfferService.class);
        DaoFacade daoFacade = mock(DaoFacade.class);
        when(daoFacade.isDaoStateReadyAndInSync()).thenReturn(true);
        OpenOfferManager manager = newManagerForPlacement(p2PService, createOfferService, daoFacade);
        Offer offer = make(btcUsdOffer);
        AtomicReference<String> errorMessage = new AtomicReference<>();

        when(filterPolicyService.isTradingDisabled()).thenReturn(true);
        manager.placeOffer(offer, 0.15, true, false, 0, transaction -> fail("offer was placed"), errorMessage::set);

        String mandatoryUpdate = Res.get("popup.warning.mandatoryUpdate.trading");
        assertEquals(mandatoryUpdate, errorMessage.get());
        assertEquals(mandatoryUpdate, offer.getErrorMessage());
        verifyNoInteractions(createOfferService);

        when(filterPolicyService.isTradingDisabled()).thenReturn(false);
        manager.placeOffer(offer, 0.15, true, false, 0, transaction -> { }, errorMessage::set);

        verify(createOfferService).getReservedFundsForOffer(any(), any(), anyDouble(), anyDouble());
    }

    @Test
    public void testTheReasonOfAStopDependsOnTheKindOfTrade() {
        Res.setup();
        OpenOfferManager manager = newManagerForPublishing(mock(OfferBookService.class));
        assertEquals(Optional.empty(), manager.getNewTradeStopReason(TradeKind.BSQ_SWAP));

        when(filterPolicyService.isBsqSwapDisabled()).thenReturn(true);
        assertEquals(Optional.of(Res.get("offerbook.warning.bsqSwapsStopped")), manager.getNewTradeStopReason(TradeKind.BSQ_SWAP));
        assertEquals(Optional.empty(), manager.getNewTradeStopReason(TradeKind.OTHER));

        when(filterPolicyService.isNewTradePaused(TradeKind.XMR)).thenReturn(true);
        assertEquals(Optional.of(Res.get("popup.warning.newTradesPaused")), manager.getNewTradeStopReason(TradeKind.XMR));
        assertEquals(Optional.empty(), manager.getNewTradeStopReason(TradeKind.OTHER));

        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);
        assertEquals(Optional.of(Res.get("popup.warning.newTradesPaused")), manager.getNewTradeStopReason(TradeKind.BSQ_SWAP));
        assertEquals(Optional.of(Res.get("popup.warning.newTradesPaused")), manager.getNewTradeStopReason(TradeKind.OTHER));

        when(filterPolicyService.isTradingDisabled()).thenReturn(true);
        assertEquals(Optional.of(Res.get("popup.warning.mandatoryUpdate.trading")),
                manager.getNewTradeStopReason(TradeKind.OTHER));

        // No update ends this stop, so it is the reason also if a newer version is required as well
        when(filterPolicyService.isTradingDisabledOnAllVersions()).thenReturn(true);
        for (TradeKind tradeKind : TradeKind.values()) {
            assertEquals(Optional.of(Res.get("popup.warning.tradingStopped")), manager.getNewTradeStopReason(tradeKind));
        }
    }

    // The first step of the trade would fail, so the taker gets an answer at once
    @Test
    public void testAStoppedMakerAnswersThatItStartsNoNewTrades() {
        Preferences preferences = mock(Preferences.class);
        when(preferences.getIgnoreTradersList()).thenReturn(Collections.emptyList());
        OpenOfferManager manager = newManagerForAvailability(preferences);
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn("offer-id");
        when(offer.isBsqSwapOffer()).thenReturn(true);
        when(offer.getPrice()).thenReturn(Price.valueOf("BSQ", 100_000L));
        OpenOffer openOffer = new OpenOffer(offer);
        NodeAddress peer = new NodeAddress("taker.onion", 9999);
        OfferAvailabilityRequest request = new OfferAvailabilityRequest("offer-id",
                mock(PubKeyRing.class),
                1,
                false,
                0);

        assertEquals(AvailabilityResult.AVAILABLE,
                manager.checkAvailabilityForAvailableOpenOffer(openOffer, request, peer).availabilityResult);

        when(filterPolicyService.isTradingDisabled()).thenReturn(true);

        assertEquals(AvailabilityResult.NEW_TRADES_STOPPED,
                manager.checkAvailabilityForAvailableOpenOffer(openOffer, request, peer).availabilityResult);
    }

    @Test
    public void testAStoppedMakerDoesNotPublishItsOffers() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenOfferManager manager = newManagerForPublishing(offerBookService);
        OpenOffer openOffer = new OpenOffer(make(btcUsdOffer));
        manager.getObservableList().add(openOffer);
        when(filterPolicyService.isTradingDisabled()).thenReturn(true);

        manager.maybeRepublishOffer(openOffer);

        verify(offerBookService, never()).addOffer(any(Offer.class), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
    }

    // While stopped, the offers have expired at the other nodes
    @Test
    public void testTheOffersArePublishedAgainWhenTheStopEnds() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenOfferManager manager = newManagerForPublishing(offerBookService);
        manager.getObservableList().add(new OpenOffer(make(btcUsdOffer)));

        manager.onPolicyChanged();
        when(filterPolicyService.isTradingDisabled()).thenReturn(true);
        manager.onPolicyChanged();
        verify(offerBookService, never()).addOffer(any(Offer.class), any(ResultHandler.class),
                any(ErrorMessageHandler.class));

        when(filterPolicyService.isTradingDisabled()).thenReturn(false);
        manager.onPolicyChanged();
        verify(offerBookService).addOffer(any(Offer.class), any(ResultHandler.class), any(ErrorMessageHandler.class));

        manager.onPolicyChanged();
        verify(offerBookService).addOffer(any(Offer.class), any(ResultHandler.class), any(ErrorMessageHandler.class));
    }

    // A node can start while new trades are stopped
    @Test
    public void testAStopActiveAtTheStartRepublishesTheOffersWhenItEnds() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenOfferManager manager = newManagerForStart(offerBookService);
        OpenOffer openOffer = new OpenOffer(make(btcUsdOffer));
        manager.getObservableList().add(openOffer);
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);
        manager.onAllServicesInitialized();
        ArgumentCaptor<Runnable> listener = ArgumentCaptor.forClass(Runnable.class);
        verify(filterPolicyService).addListener(listener.capture());

        when(filterPolicyService.isNewTradePaused(any())).thenReturn(false);
        listener.getValue().run();

        verify(offerBookService).addOffer(eq(openOffer.getOffer()), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
    }

    // The stop of another kind can go on
    @Test
    public void testTheEndOfThePauseOfOneKindRepublishesOnlyItsOffers() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenOfferManager manager = newManagerForStart(offerBookService);
        OpenOffer usdOffer = new OpenOffer(make(btcUsdOffer));
        manager.getObservableList().add(usdOffer);
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);
        manager.onAllServicesInitialized();

        when(filterPolicyService.isNewTradePaused(TradeKind.XMR)).thenReturn(false);
        manager.onPolicyChanged();
        verify(offerBookService, never()).addOffer(any(Offer.class), any(ResultHandler.class),
                any(ErrorMessageHandler.class));

        when(filterPolicyService.isNewTradePaused(TradeKind.OTHER)).thenReturn(false);
        manager.onPolicyChanged();
        verify(offerBookService).addOffer(eq(usdOffer.getOffer()), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
    }

    // A node can start while a BSQ swap stop is active
    @Test
    public void testABsqSwapStopActiveAtTheStartRepublishesTheBsqSwapOffersWhenItEnds() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenOfferManager manager = newManagerForStart(offerBookService);
        OpenOffer openOffer = new OpenOffer(bsqSwapOffer());
        manager.getObservableList().add(openOffer);
        when(filterPolicyService.isBsqSwapDisabled()).thenReturn(true);
        manager.onAllServicesInitialized();

        when(filterPolicyService.isBsqSwapDisabled()).thenReturn(false);
        manager.onPolicyChanged();

        verify(offerBookService).addOffer(eq(openOffer.getOffer()), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
    }

    private OpenOfferManager newManagerForStart(OfferBookService offerBookService) {
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        PriceFeedService priceFeedService = mock(PriceFeedService.class);
        when(priceFeedService.updateCounterProperty()).thenReturn(new SimpleIntegerProperty());
        return new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                mock(BtcWalletService.class),
                null,
                null,
                offerBookService,
                null,
                priceFeedService,
                null,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                mock(DaoStateService.class)
        );
    }

    // Each user decides about the stop, so a maker which stops BSQ swaps must not start them with other takers
    @Test
    public void testAMakerWhichStopsBsqSwapsAnswersThatItStartsNoBsqSwaps() {
        Preferences preferences = mock(Preferences.class);
        when(preferences.getIgnoreTradersList()).thenReturn(Collections.emptyList());
        OpenOfferManager manager = newManagerForAvailability(preferences);
        OpenOffer openOffer = new OpenOffer(bsqSwapOffer());
        NodeAddress peer = new NodeAddress("taker.onion", 9999);
        OfferAvailabilityRequest request = new OfferAvailabilityRequest("bsq-swap-offer-id",
                mock(PubKeyRing.class),
                1,
                false,
                0);
        when(filterPolicyService.isBsqSwapDisabled()).thenReturn(true);

        assertEquals(AvailabilityResult.NEW_TRADES_STOPPED,
                manager.checkAvailabilityForAvailableOpenOffer(openOffer, request, peer).availabilityResult);
    }

    @Test
    public void testAMakerWhichStopsBsqSwapsPublishesOnlyItsOtherOffers() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenOfferManager manager = newManagerForPublishing(offerBookService);
        OpenOffer bsqSwapOpenOffer = new OpenOffer(bsqSwapOffer());
        OpenOffer bisqV1OpenOffer = new OpenOffer(make(btcUsdOffer));
        manager.getObservableList().add(bsqSwapOpenOffer);
        manager.getObservableList().add(bisqV1OpenOffer);
        when(filterPolicyService.isBsqSwapDisabled()).thenReturn(true);

        manager.maybeRepublishOffer(bsqSwapOpenOffer);
        manager.maybeRepublishOffer(bisqV1OpenOffer);

        verify(offerBookService, never()).addOffer(eq(bsqSwapOpenOffer.getOffer()), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
        verify(offerBookService).addOffer(eq(bisqV1OpenOffer.getOffer()), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
    }

    @Test
    public void testTheBsqSwapOffersArePublishedAgainWhenTheBsqSwapStopEnds() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenOfferManager manager = newManagerForPublishing(offerBookService);
        OpenOffer openOffer = new OpenOffer(bsqSwapOffer());
        manager.getObservableList().add(openOffer);
        when(filterPolicyService.isBsqSwapDisabled()).thenReturn(true);
        manager.onPolicyChanged();
        verify(offerBookService, never()).addOffer(any(Offer.class), any(ResultHandler.class),
                any(ErrorMessageHandler.class));

        when(filterPolicyService.isBsqSwapDisabled()).thenReturn(false);
        manager.onPolicyChanged();

        verify(offerBookService).addOffer(eq(openOffer.getOffer()), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
    }

    // Editing takes the offer from the offer book only while the user edits it
    @Test
    @SuppressWarnings("unchecked")
    public void testCancellingAnEditWhilePausedKeepsTheOfferAvailableUntilTheStopEnds() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        PersistenceManager<TradableList<OpenOffer>> persistence = mock(PersistenceManager.class);
        OpenOfferManager manager = newManagerForPublishing(offerBookService, persistence);
        OpenOffer openOffer = startEdit(manager, offerBookService, new OpenOffer(make(btcUsdOffer)));
        manager.onPolicyChanged();
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);
        manager.onPolicyChanged();

        clearInvocations(persistence);

        AtomicBoolean cancelled = new AtomicBoolean();
        manager.editOpenOfferCancel(openOffer, OpenOffer.State.AVAILABLE, () -> cancelled.set(true),
                errorMessage -> fail(errorMessage));

        assertTrue(cancelled.get());
        assertEquals(OpenOffer.State.AVAILABLE, openOffer.getState());
        // The node persisted the offer as deactivated when the edit started
        verify(persistence).requestPersistence();
        verify(offerBookService, never()).activateOffer(any(Offer.class), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
        verify(offerBookService, never()).addOffer(any(Offer.class), any(ResultHandler.class),
                any(ErrorMessageHandler.class));

        when(filterPolicyService.isNewTradePaused(any())).thenReturn(false);
        manager.onPolicyChanged();

        verify(offerBookService).addOffer(eq(openOffer.getOffer()), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
    }

    @Test
    public void testCancellingAnEditOfABsqSwapOfferWhileBsqSwapsAreStoppedKeepsTheOfferAvailable() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenOfferManager manager = newManagerForPublishing(offerBookService);
        OpenOffer openOffer = startEdit(manager, offerBookService, new OpenOffer(bsqSwapOffer()));
        when(filterPolicyService.isBsqSwapDisabled()).thenReturn(true);

        manager.editOpenOfferCancel(openOffer, OpenOffer.State.AVAILABLE, () -> {
        }, errorMessage -> fail(errorMessage));

        assertEquals(OpenOffer.State.AVAILABLE, openOffer.getState());
        verify(offerBookService, never()).activateOffer(any(Offer.class), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
    }

    @Test
    public void testCancellingAnEditActivatesTheOfferAgain() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenOfferManager manager = newManagerForPublishing(offerBookService);
        OpenOffer openOffer = startEdit(manager, offerBookService, new OpenOffer(make(btcUsdOffer)));
        doAnswer(invocation -> {
            invocation.getArgument(1, ResultHandler.class).handleResult();
            return null;
        }).when(offerBookService).activateOffer(any(Offer.class), any(ResultHandler.class),
                any(ErrorMessageHandler.class));

        manager.editOpenOfferCancel(openOffer, OpenOffer.State.AVAILABLE, () -> {
        }, errorMessage -> fail(errorMessage));

        verify(offerBookService).activateOffer(eq(openOffer.getOffer()), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
        assertEquals(OpenOffer.State.AVAILABLE, openOffer.getState());
    }

    // The node publishes a BSQ swap offer once the wallet has the funds for it, but the user activates it at once
    @Test
    public void testActivatingAnUnfundedBsqSwapOfferIsRefusedOnlyDuringAStop() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        doAnswer(invocation -> {
            invocation.getArgument(2, ErrorMessageHandler.class).handleErrorMessage("stopped");
            return null;
        }).when(offerBookService).activateOffer(any(Offer.class), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
        OpenOfferManager manager = newManagerForPublishing(offerBookService);
        OpenOffer openOffer = new OpenOffer(bsqSwapOffer());
        openOffer.setBsqSwapOfferHasMissingFunds(true);
        openOffer.setState(OpenOffer.State.DEACTIVATED);
        manager.getObservableList().add(openOffer);
        when(filterPolicyService.isBsqSwapDisabled()).thenReturn(true);

        AtomicReference<String> errorMessage = new AtomicReference<>();
        manager.activateOpenOffer(openOffer, () -> fail("BSQ swaps are stopped"), errorMessage::set);

        assertEquals("stopped", errorMessage.get());
        assertEquals(OpenOffer.State.DEACTIVATED, openOffer.getState());

        when(filterPolicyService.isBsqSwapDisabled()).thenReturn(false);
        AtomicBoolean activated = new AtomicBoolean();
        manager.activateOpenOffer(openOffer, () -> activated.set(true), errorMessage::set);

        assertTrue(activated.get());
        assertEquals(OpenOffer.State.AVAILABLE, openOffer.getState());
        verify(offerBookService, times(1)).activateOffer(any(Offer.class), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
    }

    // Clones share the maker fee, so only one of them can be available. The user can activate one while editing another.
    @Test
    public void testCancellingAnEditWhilePausedKeepsTheOfferDeactivatedIfItsCloneIsAvailable() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenOfferManager manager = newManagerForPublishing(offerBookService);
        OpenOffer edited = startEdit(manager, offerBookService, new OpenOffer(cloneOffer("clone-a")));
        OpenOffer clone = new OpenOffer(cloneOffer("clone-b"));
        manager.getObservableList().add(clone);
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);

        AtomicReference<String> errorMessage = new AtomicReference<>();
        manager.editOpenOfferCancel(edited, OpenOffer.State.AVAILABLE, () -> fail("The clone is available"),
                errorMessage::set);

        assertEquals(Res.get("offerbook.cannotActivate.warning"), errorMessage.get());
        assertEquals(OpenOffer.State.DEACTIVATED, edited.getState());
        assertEquals(OpenOffer.State.AVAILABLE, clone.getState());
    }

    // Clones exclude each other only for the same payment method and currencies
    @Test
    public void testCancellingAnEditWhilePausedKeepsTheOfferAvailableIfOnlyClonesForOtherMarketsAreAvailable() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenOfferManager manager = newManagerForPublishing(offerBookService);
        OpenOffer edited = startEdit(manager, offerBookService, new OpenOffer(cloneOffer("clone-a")));
        manager.getObservableList().add(new OpenOffer(cloneOffer("clone-b", "NATIONAL_BANK", "BTC", "EUR")));
        manager.getObservableList().add(new OpenOffer(cloneOffer("clone-c", "SEPA", "BTC", "CHF")));
        manager.getObservableList().add(new OpenOffer(cloneOffer("clone-d", "SEPA", "XMR", "EUR")));
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);

        AtomicBoolean restored = new AtomicBoolean();
        manager.editOpenOfferCancel(edited, OpenOffer.State.AVAILABLE, () -> restored.set(true),
                errorMessage -> fail(errorMessage));

        assertTrue(restored.get());
        assertEquals(OpenOffer.State.AVAILABLE, edited.getState());
    }

    // The offer was available before the edit, so the end of the pause publishes it with the edited terms
    @Test
    public void testAnOfferWhichIsEditedWhilePausedIsPublishedWhenThePauseEnds() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenOfferManager manager = newManagerForStart(offerBookService);
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);
        manager.onAllServicesInitialized();
        startEdit(manager, offerBookService, new OpenOffer(make(btcUsdOffer)));
        Offer editedOffer = make(btcUsdOffer);

        AtomicBoolean edited = new AtomicBoolean();
        manager.editOpenOfferPublish(editedOffer, 0, OpenOffer.State.AVAILABLE, () -> edited.set(true),
                errorMessage -> fail(errorMessage));

        assertTrue(edited.get());
        assertEquals(OpenOffer.State.AVAILABLE,
                manager.getOpenOfferById(editedOffer.getId()).orElseThrow().getState());
        verify(offerBookService, never()).addOffer(any(Offer.class), any(ResultHandler.class),
                any(ErrorMessageHandler.class));

        when(filterPolicyService.isNewTradePaused(any())).thenReturn(false);
        manager.onPolicyChanged();

        verify(offerBookService).addOffer(same(editedOffer), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
    }

    private static Offer cloneOffer(String id) {
        return cloneOffer(id, "SEPA", "BTC", "EUR");
    }

    private static Offer cloneOffer(String id, String paymentMethodId, String baseCurrencyCode,
                                    String counterCurrencyCode) {
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn(id);
        when(offer.getOfferFeePaymentTxId()).thenReturn("shared-maker-fee-tx-id");
        when(offer.getPaymentMethodId()).thenReturn(paymentMethodId);
        when(offer.getCounterCurrencyCode()).thenReturn(counterCurrencyCode);
        when(offer.getBaseCurrencyCode()).thenReturn(baseCurrencyCode);
        when(offer.getPrice()).thenReturn(Price.valueOf("EUR", 500_000_000L));
        return offer;
    }

    private static OpenOffer startEdit(OpenOfferManager manager, OfferBookService offerBookService,
                                       OpenOffer openOffer) {
        manager.getObservableList().add(openOffer);
        doAnswer(invocation -> {
            invocation.getArgument(1, ResultHandler.class).handleResult();
            return null;
        }).when(offerBookService).deactivateOffer(any(), any(ResultHandler.class), any(ErrorMessageHandler.class));
        manager.editOpenOfferStart(openOffer, () -> {
        }, errorMessage -> fail(errorMessage));
        assertEquals(OpenOffer.State.DEACTIVATED, openOffer.getState());
        return openOffer;
    }

    private static Offer bsqSwapOffer() {
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn("bsq-swap-offer-id");
        when(offer.isBsqSwapOffer()).thenReturn(true);
        when(offer.getPrice()).thenReturn(Price.valueOf("BSQ", 100_000L));
        return offer;
    }

    @Test
    public void testPlaceOfferIsRefusedWhileNewTradesArePaused() {
        Res.setup();
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        CreateOfferService createOfferService = mock(CreateOfferService.class);
        DaoFacade daoFacade = mock(DaoFacade.class);
        when(daoFacade.isDaoStateReadyAndInSync()).thenReturn(true);
        OpenOfferManager manager = newManagerForPlacement(p2PService, createOfferService, daoFacade);
        Offer offer = make(btcUsdOffer);
        AtomicReference<String> errorMessage = new AtomicReference<>();
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);

        manager.placeOffer(offer, 0.15, true, false, 0, transaction -> fail("offer was placed"), errorMessage::set);

        assertEquals(Res.get("popup.warning.newTradesPaused"), errorMessage.get());
        assertEquals(Res.get("popup.warning.newTradesPaused"), offer.getErrorMessage());
        verifyNoInteractions(createOfferService);
    }

    @Test
    public void testAPausedMakerAnswersThatItStartsNoNewTrades() {
        Preferences preferences = mock(Preferences.class);
        when(preferences.getIgnoreTradersList()).thenReturn(Collections.emptyList());
        OpenOfferManager manager = newManagerForAvailability(preferences);
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn("offer-id");
        when(offer.isBsqSwapOffer()).thenReturn(true);
        when(offer.getPrice()).thenReturn(Price.valueOf("BSQ", 100_000L));
        OfferAvailabilityRequest request = new OfferAvailabilityRequest("offer-id",
                mock(PubKeyRing.class),
                1,
                false,
                0);
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);

        assertEquals(AvailabilityResult.NEW_TRADES_STOPPED, manager.checkAvailabilityForAvailableOpenOffer(
                new OpenOffer(offer), request, new NodeAddress("taker.onion", 9999)).availabilityResult);
    }

    @Test
    public void testAPausedMakerDoesNotPublishItsOffers() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenOfferManager manager = newManagerForPublishing(offerBookService);
        OpenOffer openOffer = new OpenOffer(make(btcUsdOffer));
        manager.getObservableList().add(openOffer);
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);

        manager.maybeRepublishOffer(openOffer);

        verify(offerBookService, never()).addOffer(any(Offer.class), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
    }

    private OpenOfferManager newManagerForAvailability(Preferences preferences) {
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        return new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                null,
                null,
                null,
                mock(OfferBookService.class),
                null,
                mock(PriceFeedService.class),
                preferences,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );
    }

    private OpenOfferManager newManagerForPublishing(OfferBookService offerBookService) {
        return newManagerForPublishing(offerBookService, persistenceManager);
    }

    private OpenOfferManager newManagerForPublishing(OfferBookService offerBookService,
                                                     PersistenceManager<TradableList<OpenOffer>> persistence) {
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        return new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                null,
                null,
                null,
                offerBookService,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistence,
                null
        );
    }

    private OpenOfferManager newManagerForPlacement(P2PService p2PService,
                                                       CreateOfferService createOfferService,
                                                       DaoFacade daoFacade) {
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        when(btcWalletService.isChainHeightSyncedWithinTolerance()).thenReturn(true);
        return new OpenOfferManager(coreContext,
                createOfferService,
                null,
                null,
                p2PService,
                btcWalletService,
                null,
                mock(BsqWalletService.class),
                mock(OfferBookService.class),
                null,
                null,
                null,
                null,
                null,
                null,
                daoFacade,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );
    }

    @Test
    public void testStartEditOfferDoesNotTreatResultHandlerExceptionAsDeactivationFailure() {
        P2PService p2PService = mock(P2PService.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        OpenOfferManager manager = new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                null,
                null,
                null,
                offerBookService,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );

        final OpenOffer openOffer = new OpenOffer(make(btcUsdOffer));

        doAnswer(invocation -> {
            ((ResultHandler) invocation.getArgument(1)).handleResult();
            return null;
        }).when(offerBookService).deactivateOffer(any(OfferPayload.class), any(ResultHandler.class), any(ErrorMessageHandler.class));

        // The success continuation may itself fail synchronously (e.g. the API edit flow
        // publishing the edited offer while the network is not ready). That failure must reach
        // the caller unchanged and must not be reported as a deactivation failure.
        AtomicBoolean errorHandled = new AtomicBoolean(false);
        assertThrows(NetworkNotReadyException.class, () ->
                manager.editOpenOfferStart(openOffer,
                        () -> {
                            throw new NetworkNotReadyException();
                        },
                        errorMessage -> errorHandled.set(true)));
        assertFalse(errorHandled.get());
    }

    // Other nodes drop an offer which is not refreshed before its lifetime ends
    @Test
    public void testAnActivatedOfferIsRefreshedIfNoOfferWasPublishedBefore() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        doAnswer(invocation -> {
            invocation.getArgument(1, ResultHandler.class).handleResult();
            return null;
        }).when(offerBookService).activateOffer(any(Offer.class), any(ResultHandler.class),
                any(ErrorMessageHandler.class));
        OpenOfferManager manager = newManagerForPublishing(offerBookService);
        OpenOffer openOffer = new OpenOffer(make(btcUsdOffer));
        openOffer.setState(OpenOffer.State.DEACTIVATED);
        manager.getObservableList().add(openOffer);

        verifyIsRefreshedAfter(() -> manager.activateOpenOffer(openOffer, () -> {
        }, errorMessage -> fail(errorMessage)), offerBookService, openOffer);
    }

    // Republishing ends the refresh of all offers
    @Test
    public void testARepublishedOfferIsRefreshed() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        doAnswer(invocation -> {
            invocation.getArgument(1, ResultHandler.class).handleResult();
            return null;
        }).when(offerBookService).addOffer(any(Offer.class), any(ResultHandler.class), any(ErrorMessageHandler.class));
        OpenOfferManager manager = newManagerForPublishing(offerBookService);
        OpenOffer openOffer = new OpenOffer(make(btcUsdOffer));
        manager.getObservableList().add(openOffer);
        when(filterPolicyService.isTradingDisabled()).thenReturn(true);
        manager.onPolicyChanged();

        when(filterPolicyService.isTradingDisabled()).thenReturn(false);
        verifyIsRefreshedAfter(manager::onPolicyChanged, offerBookService, openOffer);
    }

    // A stop can begin after the offer was published, so the refresh asks again
    @Test
    public void testAPublishedOfferIsNotRefreshedWhileNewTradesAreStopped() {
        OfferBookService offerBookService = mock(OfferBookService.class);
        doAnswer(invocation -> {
            invocation.getArgument(1, ResultHandler.class).handleResult();
            return null;
        }).when(offerBookService).addOffer(any(Offer.class), any(ResultHandler.class), any(ErrorMessageHandler.class));
        OpenOfferManager manager = newManagerForPublishing(offerBookService);
        OpenOffer openOffer = new OpenOffer(make(btcUsdOffer));
        manager.getObservableList().add(openOffer);
        when(filterPolicyService.isTradingDisabled()).thenReturn(true);
        manager.onPolicyChanged();
        when(filterPolicyService.isTradingDisabled()).thenReturn(false);
        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        try {
            manager.onPolicyChanged();
            verify(offerBookService).addOffer(eq(openOffer.getOffer()), any(ResultHandler.class),
                    any(ErrorMessageHandler.class));
            when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);

            // The periodic timer starts one timer for each offer
            ManualTimer.firePendingTimers();
            ManualTimer.latest().fire();

            verify(offerBookService, never()).refreshTTL(any(), any(), any());
        } finally {
            ManualTimer.clear();
            UserThread.setTimerClass(FrameRateTimer.class);
        }
    }

    // The result of a publication can arrive while the node shuts down
    @Test
    public void testAnOfferPublishedAtTheShutdownStartsNoRefresh() {
        OpenOfferManager manager = newManagerForStart(mock(OfferBookService.class));
        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        try {
            manager.shutDown(null);
            ManualTimer lastTimer = new ManualTimer();

            manager.onOfferPublished();

            assertSame(lastTimer, ManualTimer.latest());
        } finally {
            ManualTimer.clear();
            UserThread.setTimerClass(FrameRateTimer.class);
        }
    }

    private static void verifyIsRefreshedAfter(Runnable publication,
                                               OfferBookService offerBookService,
                                               OpenOffer openOffer) {
        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        try {
            publication.run();

            // The periodic timer starts one timer for each offer
            ManualTimer.firePendingTimers();
            ManualTimer.latest().fire();

            verify(offerBookService).refreshTTL(eq(openOffer.getOffer().getOfferPayloadBase()),
                    any(ResultHandler.class), any(ErrorMessageHandler.class));
        } finally {
            ManualTimer.clear();
            UserThread.setTimerClass(FrameRateTimer.class);
        }
    }

    @Test
    public void testMaybeRepublishOfferSkipsRetryWhileNotBootstrapped() {
        P2PService p2PService = mock(P2PService.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        OpenOfferManager manager = new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                null,
                null,
                null,
                offerBookService,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );

        OpenOffer openOffer = new OpenOffer(make(btcUsdOffer));
        manager.getObservableList().add(openOffer);

        when(offerBookService.isBootstrapped()).thenReturn(false);
        doAnswer(invocation -> {
            ((ErrorMessageHandler) invocation.getArgument(2)).handleErrorMessage(
                    "Add offer failed: the P2P network is not bootstrapped yet");
            return null;
        }).when(offerBookService).addOffer(any(Offer.class), any(ResultHandler.class), any(ErrorMessageHandler.class));

        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        try {
            manager.maybeRepublishOffer(openOffer);
            ManualTimer.firePendingTimers();

            // No retry timer must be armed while the network is not bootstrapped: a retry
            // cannot change the outcome, and firing it would republish every open offer and
            // log another warning, every 10 seconds until the bootstrap completes.
            verify(offerBookService, times(1)).addOffer(any(Offer.class),
                    any(ResultHandler.class),
                    any(ErrorMessageHandler.class));
        } finally {
            ManualTimer.clear();
            UserThread.setTimerClass(FrameRateTimer.class);
        }
    }

    @Test
    public void testMaybeRepublishOfferRetriesWhenBootstrapped() {
        P2PService p2PService = mock(P2PService.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        OpenOfferManager manager = new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                null,
                null,
                null,
                offerBookService,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );

        OpenOffer openOffer = new OpenOffer(make(btcUsdOffer));
        manager.getObservableList().add(openOffer);

        when(offerBookService.isBootstrapped()).thenReturn(true);
        doAnswer(invocation -> {
            ((ErrorMessageHandler) invocation.getArgument(2)).handleErrorMessage("Add offer failed");
            return null;
        }).when(offerBookService).addOffer(any(Offer.class), any(ResultHandler.class), any(ErrorMessageHandler.class));

        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        try {
            manager.maybeRepublishOffer(openOffer);
            ManualTimer.firePendingTimers();

            // A failure on a bootstrapped node can be transient, so the retry stays.
            verify(offerBookService, times(2)).addOffer(any(Offer.class),
                    any(ResultHandler.class),
                    any(ErrorMessageHandler.class));
        } finally {
            ManualTimer.clear();
            UserThread.setTimerClass(FrameRateTimer.class);
        }
    }

    @Test
    public void testRepublishOffersKeepsWalkingTheListWhileNotBootstrapped() {
        P2PService p2PService = mock(P2PService.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        when(p2PService.getPeerManager()).thenReturn(mock(PeerManager.class));
        OpenOfferManager manager = new OpenOfferManager(coreContext,
                null,
                null,
                null,
                p2PService,
                null,
                null,
                null,
                offerBookService,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                filterPolicyService,
                null,
                null,
                null,
                persistenceManager,
                null
        );

        OpenOffer firstOffer = new OpenOffer(make(btcUsdOffer));
        OpenOffer secondOffer = new OpenOffer(make(btcUsdOffer.but(with(OfferMaker.id, "5678"))));
        manager.getObservableList().add(firstOffer);
        manager.getObservableList().add(secondOffer);

        doAnswer(invocation -> {
            ((ErrorMessageHandler) invocation.getArgument(2)).handleErrorMessage("Add offer failed");
            return null;
        }).when(offerBookService).addOffer(any(Offer.class), any(ResultHandler.class), any(ErrorMessageHandler.class));

        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        try {
            // A failure on a bootstrapped node arms the retry, which republishes the whole list.
            when(offerBookService.isBootstrapped()).thenReturn(true);
            manager.maybeRepublishOffer(firstOffer);
            verify(offerBookService, times(1)).addOffer(any(Offer.class),
                    any(ResultHandler.class),
                    any(ErrorMessageHandler.class));

            // The retry fires while the network is not bootstrapped. The early return must
            // still call the complete handler, otherwise the list walk stops at the first
            // offer and the second one is never attempted.
            when(offerBookService.isBootstrapped()).thenReturn(false);
            ManualTimer retryTimer = ManualTimer.latest();
            ManualTimer.firePendingTimers();
            verify(offerBookService, times(1)).addOffer(eq(secondOffer.getOffer()),
                    any(ResultHandler.class),
                    any(ErrorMessageHandler.class));
            verify(offerBookService, times(3)).addOffer(any(Offer.class),
                    any(ResultHandler.class),
                    any(ErrorMessageHandler.class));

            // The walk armed no further retry.
            assertSame(retryTimer, ManualTimer.latest());
        } finally {
            ManualTimer.clear();
            UserThread.setTimerClass(FrameRateTimer.class);
        }
    }

}
