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

package bisq.core.trade.protocol.bsq_swap;

import bisq.core.api.CoreContext;
import bisq.core.dao.burningman.DelayedPayoutTxReceiverService;
import bisq.core.filter.FilterPolicyService;
import bisq.core.offer.OfferBookService;
import bisq.core.offer.OfferFilterService;
import bisq.core.offer.OpenOffer;
import bisq.core.offer.OpenOfferManager;
import bisq.core.offer.TradeKind;
import bisq.core.proto.persistable.CorePersistenceProtoResolver;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.support.dispute.mediation.mediator.MediatorManager;
import bisq.core.testutil.ManualTimer;
import bisq.core.trade.ClosedTradableManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.DumpDelayedPayoutTx;
import bisq.core.trade.bisq_v1.FailedTradesManager;
import bisq.core.trade.bisq_v1.TradeUtil;
import bisq.core.trade.bsq_swap.BsqSwapTradeManager;
import bisq.core.trade.model.TradableList;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;
import bisq.core.trade.statistics.ReferralIdService;
import bisq.core.trade.statistics.TradeStatisticsManager;
import bisq.core.user.User;

import bisq.common.ClockWatcher;
import bisq.common.UserThread;
import bisq.common.persistence.PersistenceManager;

import org.bitcoinj.core.Transaction;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.BUYER;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.NUM_SELLERS_OUTPUTS;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.OFFER_ID;
import static org.bitcoinj.core.TransactionConfidence.ConfidenceType.PENDING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The BTC seller of a BSQ swap as maker. A taker who pays BSQ sends its BSQ inputs with its take offer request, the
 * seller signs the swap tx over its BTC inputs and sends it, and the taker signs its inputs and publishes the tx. The
 * signed tx stays valid until the seller spends its inputs otherwise, so a second signature for the offer can lead to
 * a second swap. The offer is reserved for 60 seconds after a request.
 * See docs/specifications/trade/bsq-swap-seller-signing.md.
 */
class BsqSwapSellerAsMakerAuthorizationTest {
    private BsqSwapSellerTestEnvironment env;
    private OfferBookService offerBookService;
    private PersistenceManager<TradableList<OpenOffer>> openOffersPersistence;
    private PersistenceManager<TradableList<BsqSwapTrade>> swapHistoryPersistence;
    private final List<Runnable> pendingWrites = new ArrayList<>();
    private final List<Consumer<Throwable>> pendingWriteFailures = new ArrayList<>();
    private OpenOfferManager openOfferManager;
    private BsqSwapTradeManager bsqSwapTradeManager;
    private TradeManager tradeManager;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        // Our sell offer: we sell BTC for BSQ
        env = new BsqSwapSellerTestEnvironment(true);

        // A write to disk completes when the test lets it complete
        openOffersPersistence = mock(PersistenceManager.class);
        doAnswer(invocation -> {
            pendingWrites.add(invocation.getArgument(0));
            pendingWriteFailures.add(invocation.getArgument(1));
            return null;
        }).when(openOffersPersistence).persistNow(any(), any());
        offerBookService = mock(OfferBookService.class);
        openOfferManager = new OpenOfferManager(new CoreContext(),
                null,
                env.keyRing,
                null,
                env.p2PService,
                env.btcWalletService,
                env.tradeWalletService,
                env.bsqWalletService,
                offerBookService,
                null,
                null,
                null,
                null,
                null,
                null,
                env.daoFacade,
                null,
                mock(FilterPolicyService.class),
                null,
                null,
                null,
                openOffersPersistence,
                null);
        openOfferManager.getObservableList().add(new OpenOffer(env.offer));
        env.useOpenOfferManager(openOfferManager);

        swapHistoryPersistence = mock(PersistenceManager.class);
        bsqSwapTradeManager = new BsqSwapTradeManager(env.keyRing,
                mock(PriceFeedService.class), env.bsqWalletService, swapHistoryPersistence);
        tradeManager = new TradeManager(mock(User.class),
                env.keyRing,
                env.btcWalletService,
                env.bsqWalletService,
                openOfferManager,
                mock(OfferFilterService.class),
                mock(ClosedTradableManager.class),
                bsqSwapTradeManager,
                mock(FailedTradesManager.class),
                env.p2PService,
                mock(PriceFeedService.class),
                mock(DelayedPayoutTxReceiverService.class),
                mock(TradeStatisticsManager.class),
                mock(TradeUtil.class),
                mock(MediatorManager.class),
                env.provider,
                mock(ClockWatcher.class),
                mock(PersistenceManager.class),
                mock(ReferralIdService.class),
                mock(CorePersistenceProtoResolver.class),
                mock(DumpDelayedPayoutTx.class),
                false);
    }

    @AfterEach
    void tearDown() {
        ManualTimer.clear();
        UserThread.resetForTests();
    }

    @Test
    void completesTheTradeWhenTheTakerPublishesTheSwapTx() {
        receiveRequestAndWrite();
        Transaction published = env.buyerSigns(env.lastSentTx(), env.buyersKey);

        env.walletsReceive(published, PENDING);

        BsqSwapTrade completed = bsqSwapTradeManager.getCompletedBsqSwapTrade().get();
        assertEquals(BsqSwapTrade.State.COMPLETED, completed.getTradeState());
        assertEquals(published.getTxId().toString(), completed.getTxId());
    }

    // The taker has not published the tx, and the reservation of the offer ends after 60 seconds
    @Test
    void doesNotSignAgainForARequestAfterTheReservationOfTheOffer() {
        receiveRequestAndWrite();
        assertEquals(1, env.sentRequests.size());

        ManualTimer.firePendingTimers();
        receiveRequestAndWrite();

        assertEquals(1, env.sentRequests.size());
    }

    // The taker pays with a legacy BSQ input, which would change the tx ID of the tx which we sign, publishes each tx
    // which we sign and takes the offer again after its reservation
    @Test
    void aTakerWithLegacyBsqInputsGetsNoSwap() {
        for (int round = 0; round < NUM_SELLERS_OUTPUTS; round++) {
            receiveRequestAndWrite(true);
            if (env.sentRequests.size() > round) {
                env.walletsReceive(env.buyerSigns(env.lastSentTx(), env.buyersKey), PENDING);
            }
            ManualTimer.firePendingTimers();
        }

        assertTrue(env.sentRequests.isEmpty());
        assertEquals(0, env.numSellersOutputsSpent());
        assertTrue(openOfferManager.getOpenOfferById(OFFER_ID).isPresent());
    }

    // Pending BSQ swap trades are not persisted, and the open offers are available again after a restart. If the
    // offer was still on disk, a restart would let it be taken again.
    @Test
    void sendsTheSignedTxOnlyAfterTheOfferIsRemovedFromTheOpenOffersOnDisk() {
        List<Boolean> offerOpenAtSend = new ArrayList<>();
        List<Integer> unfinishedWritesAtSend = new ArrayList<>();
        env.atSend.add(() -> {
            offerOpenAtSend.add(openOfferManager.getOpenOfferById(OFFER_ID).isPresent());
            unfinishedWritesAtSend.add(pendingWrites.size());
        });

        receiveRequest();
        assertTrue(env.sentRequests.isEmpty());
        assertFalse(openOfferManager.getOpenOfferById(OFFER_ID).isPresent());

        completeWrites();

        assertEquals(1, env.sentRequests.size());
        assertEquals(List.of(false), offerOpenAtSend);
        assertEquals(List.of(0), unfinishedWritesAtSend);
    }

    // Without the signature, the taker cannot publish a swap tx, so we do not watch for one
    // The signature is still private while the offer is written to disk
    @Test
    void doesNotSendTheSignedTxIfASecurityAdvisoryArrivesDuringTheOfferWrite() {
        receiveRequest();
        when(env.provider.getFilterPolicyService().isNewTradePaused(TradeKind.BSQ_SWAP)).thenReturn(true);

        completeWrites();

        assertTrue(env.sentRequests.isEmpty());
        assertEquals(0, env.numWatchedTxs());
    }

    @Test
    void doesNotSendTheSignedTxIfTheMakerBansTheTakerDuringTheOfferWrite() {
        receiveRequest();
        when(env.provider.getFilterPolicyService().isNodeAddressBanned(BUYER)).thenReturn(true);

        completeWrites();

        assertTrue(env.sentRequests.isEmpty());
    }

    @Test
    void doesNotSendTheSignedTxIfTheOfferCannotBeRemovedFromDisk() {
        receiveRequest();

        failWrites();

        assertTrue(env.sentRequests.isEmpty());
        assertEquals(0, env.numWatchedTxs());
        assertTrue(bsqSwapTradeManager.getBsqSwapTrades().isEmpty());
        assertEquals(OpenOffer.State.AVAILABLE, openOfferManager.getOpenOfferById(OFFER_ID).orElseThrow().getState());
        verify(offerBookService, never()).removeOffer(any(), any(), any());

        receiveRequestAndWrite();

        assertEquals(1, env.sentRequests.size());
        assertTrue(openOfferManager.getOpenOfferById(OFFER_ID).isEmpty());
        verify(offerBookService).removeOffer(any(), any(), any());
    }

    // An offer which is available can be taken by another request in the meantime
    @Test
    void anOfferWhichIsNotReservedForTheTradeIsNotClosedForSigning() {
        OpenOffer openOffer = openOfferManager.getOpenOfferById(OFFER_ID).orElseThrow();

        assertThrows(IllegalArgumentException.class,
                () -> openOfferManager.closeReservedBsqSwapOffer(env.offer, () -> {
                }, failure -> {
                }));

        assertEquals(OpenOffer.State.AVAILABLE, openOffer.getState());
        assertTrue(openOfferManager.getOpenOfferById(OFFER_ID).isPresent());
        verify(openOffersPersistence, never()).persistNow(any(), any());
    }

    // For example, the user removed the offer
    @Test
    void anOfferWhichIsNotOpenAnymoreIsNotClosedForSigning() {
        openOfferManager.getObservableList().clear();

        assertThrows(IllegalStateException.class,
                () -> openOfferManager.closeReservedBsqSwapOffer(env.offer, () -> {
                }, failure -> {
                }));

        verify(openOffersPersistence, never()).persistNow(any(), any());
    }

    @Test
    void aWriteThatSucceedsAfterTimeoutDoesNotReleaseTheSignature() {
        receiveRequest();
        assertEquals(1, pendingWrites.size());

        ManualTimer.firePendingTimers();
        completeWrites();

        assertTrue(env.sentRequests.isEmpty());
        assertEquals(0, env.numWatchedTxs());
        assertTrue(openOfferManager.getOpenOfferById(OFFER_ID).isEmpty());
    }

    @Test
    void leavesNoWalletListenerIfTheDaoIsUnavailableBeforeHandoff() {
        receiveRequest();
        when(env.daoFacade.isDaoStateReadyAndInSync()).thenReturn(false);
        completeWrites();

        assertTrue(env.sentRequests.isEmpty());
        assertEquals(0, env.numWatchedTxs());
    }

    @Test
    void ignoresFinalizedMessagesWhileTheOfferWriteIsPending() {
        receiveRequest();
        BsqSwapSellerAsMakerProtocol protocol = registeredSellerProtocol();
        var pendingRequest = protocol.trade.getBsqSwapProtocolModel().getTradeMessage();

        protocol.onDirectMessage(env.finalizedMessage(new Transaction(BsqSwapSellerTestEnvironment.PARAMS)), BUYER);

        assertSame(pendingRequest, protocol.trade.getBsqSwapProtocolModel().getTradeMessage());
        completeWrites();
        assertEquals(1, env.sentRequests.size());
    }

    @Test
    void aFinalizedMessageDuringTheOfferWriteLeavesTheTimeoutRunning() {
        receiveRequest();
        BsqSwapSellerAsMakerProtocol protocol = registeredSellerProtocol();
        protocol.onDirectMessage(env.finalizedMessage(new Transaction(BsqSwapSellerTestEnvironment.PARAMS)), BUYER);

        ManualTimer.firePendingTimers();
        completeWrites();

        assertTrue(protocol.trade.hasFailed());
        assertTrue(env.sentRequests.isEmpty());
        assertEquals(0, env.numWatchedTxs());
    }

    @Test
    void acceptsTheBuyersFinalizedTransactionAfterTheOfferWrite() {
        receiveRequestAndWrite();
        BsqSwapSellerAsMakerProtocol protocol = registeredSellerProtocol();
        Transaction finalized = env.buyerSigns(env.lastSentTx(), env.buyersKey);

        protocol.onDirectMessage(env.finalizedMessage(finalized), BUYER);

        assertEquals(List.of(protocol.trade), bsqSwapTradeManager.getBsqSwapTrades());
        assertEquals(finalized.getTxId().toString(), protocol.trade.getTxId());
    }

    @Test
    void walletSettlementCorrectsHistoryAfterTheFinalizedMessageAndABroadcastFailure() {
        receiveRequestAndWrite();
        BsqSwapSellerAsMakerProtocol protocol = registeredSellerProtocol();
        Transaction published = env.buyerSigns(env.lastSentTx(), env.buyersKey);
        var walletsManager = env.provider.getWalletsManager();
        doThrow(new IllegalStateException("Wallet unavailable")).when(walletsManager)
                .maybePublishBsqSwapTx(any(), any());
        protocol.onDirectMessage(env.finalizedMessage(published), BUYER);
        assertTrue(protocol.trade.hasFailed());
        assertEquals(List.of(protocol.trade), bsqSwapTradeManager.getBsqSwapTrades());
        bsqSwapTradeManager.resetCompletedBsqSwapTrade();

        env.walletsReceive(published, PENDING);

        assertFalse(protocol.trade.hasFailed());
        assertTrue(protocol.trade.isCompleted());
        assertEquals(List.of(protocol.trade), bsqSwapTradeManager.getBsqSwapTrades());
        assertNull(bsqSwapTradeManager.getCompletedBsqSwapTrade().get());
        verify(swapHistoryPersistence, times(2)).requestPersistence();
        assertEquals(0, env.numWatchedTxs());
    }

    @Test
    void onlyWalletSettlementCompletesTheSwapAfterASendTimeout() {
        env.atSend.add(ManualTimer::firePendingTimers);
        receiveRequestAndWrite();
        BsqSwapSellerAsMakerProtocol protocol = registeredSellerProtocol();
        assertTrue(protocol.trade.hasFailed());
        Transaction published = env.buyerSigns(env.lastSentTx(), env.buyersKey);

        protocol.onDirectMessage(env.finalizedMessage(published), BUYER);

        assertNull(protocol.trade.getTxId());
        assertTrue(bsqSwapTradeManager.getBsqSwapTrades().isEmpty());

        env.walletsReceive(published, PENDING);

        assertEquals(List.of(protocol.trade), bsqSwapTradeManager.getBsqSwapTrades());
        assertEquals(published.getTxId().toString(), protocol.trade.getTxId());
        assertFalse(protocol.trade.hasFailed());
        assertEquals(0, env.numWatchedTxs());
    }

    private BsqSwapSellerAsMakerProtocol registeredSellerProtocol() {
        var listener = ArgumentCaptor.forClass(BsqSwapSellerAsMakerProtocol.class);
        verify(env.p2PService).addDecryptedDirectMessageListener(listener.capture());
        return listener.getValue();
    }

    private void receiveRequestAndWrite() {
        receiveRequestAndWrite(false);
    }

    private void receiveRequestAndWrite(boolean legacyInput) {
        receiveRequest(legacyInput);
        completeWrites();
    }

    private void receiveRequest() {
        receiveRequest(false);
    }

    private void receiveRequest(boolean legacyInput) {
        tradeManager.onDirectMessage(
                env.fromBuyer(env.buyersBsqSwapRequest(env.newBuyersBsqInput(legacyInput, env.takerFee))),
                BUYER);
    }

    private void completeWrites() {
        List<Runnable> writes = List.copyOf(pendingWrites);
        pendingWrites.clear();
        pendingWriteFailures.clear();
        writes.forEach(Runnable::run);
    }

    private void failWrites() {
        List<Consumer<Throwable>> failures = List.copyOf(pendingWriteFailures);
        pendingWrites.clear();
        pendingWriteFailures.clear();
        failures.forEach(failure -> failure.accept(new IllegalStateException("Disk full")));
    }
}
