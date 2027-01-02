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

package bisq.core.trade.protocol.bisq_v1;

import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.dao.burningman.DelayedPayoutTxReceiverService;
import bisq.core.filter.DenyList;
import bisq.core.filter.FilterManager;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.securityadvisory.SecurityAdvisoryDecisionService;
import bisq.core.securityadvisory.SecurityAdvisoryFixtures;
import bisq.core.securityadvisory.SecurityAdvisoryPayload;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.securityadvisory.SecurityAdvisoryStore;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.SoftwareSecurityAdvisory;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferFilterService;
import bisq.core.offer.OpenOfferManager;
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
import bisq.core.trade.model.TradeModel;
import bisq.core.trade.model.bisq_v1.SellerAsMakerTrade;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.FluentProtocol;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.TradeProtocol;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.protocol.bisq_v1.model.TradingPeer;
import bisq.core.trade.protocol.bisq_v1.tasks.seller.SellerPublishesDepositTx;
import bisq.core.trade.statistics.ReferralIdService;
import bisq.core.trade.statistics.TradeStatisticsManager;
import bisq.core.user.Preferences;
import bisq.core.user.User;

import bisq.network.p2p.P2PService;
import bisq.network.p2p.P2PServiceListener;
import bisq.network.p2p.mailbox.MailboxMessageService;
import bisq.network.p2p.storage.HashMapChangedListener;
import bisq.network.p2p.storage.P2PDataStorage;
import bisq.network.p2p.storage.payload.ProtectedStorageEntry;

import bisq.common.ClockWatcher;
import bisq.common.FrameRateTimer;
import bisq.common.UserThread;
import bisq.common.config.Config;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.Sig;
import bisq.common.persistence.PersistenceManager;
import bisq.common.taskrunner.Task;

import javafx.beans.property.SimpleObjectProperty;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.signedSecurityAdvisory;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Startup reconciliation of initial P2P security advisories against persisted running trades, both when P2P is already
 * bootstrapped and when initial data arrives in a GetDataResponse.
 */
@SuppressWarnings("unchecked")
class StartupTradeHoldTest {
    private static final long NOW = TimeUnit.DAYS.toMillis(20_000);

    private final Map<P2PDataStorage.ByteArray, ProtectedStorageEntry> dataMap = new HashMap<>();
    private final List<P2PServiceListener> bootstrapListeners = new ArrayList<>();
    private final List<HashMapChangedListener> mapListeners = new ArrayList<>();
    private final List<Class<? extends Task<TradeModel>>> executedTasks = new ArrayList<>();
    private final P2PService p2PService = mock(P2PService.class);
    private Executor previousExecutor;
    private SecurityAdvisoryService securityAdvisoryService;
    private SecurityAdvisoryDecisionService securityAdvisoryDecisionService;
    private TradeManager tradeManager;
    private SellerAsMakerTrade trade;
    private SellerAsMakerProtocol protocol;

    @BeforeEach
    void setUp() {
        Res.setup();
        previousExecutor = UserThread.getExecutor();
        UserThread.setExecutor(Runnable::run);
        UserThread.setTimerClass(ManualTimer.class);

        when(p2PService.getDataMap()).thenReturn(dataMap);
        when(p2PService.getMailboxMessageService()).thenReturn(mock(MailboxMessageService.class));
        doAnswer(invocation -> bootstrapListeners.add(invocation.getArgument(0)))
                .when(p2PService).addP2PServiceListener(any());
        doAnswer(invocation -> mapListeners.add(invocation.getArgument(0)))
                .when(p2PService).addHashSetChangedListener(any());

        KeyRing keyRing = mock(KeyRing.class);
        when(keyRing.getSignatureKeyPair()).thenReturn(Sig.generateKeyPair());
        Preferences preferences = mock(Preferences.class);
        when(preferences.findAutoConfirmSettings("XMR")).thenReturn(Optional.empty());
        FilterManager filterManager = mock(FilterManager.class);
        when(filterManager.filterProperty()).thenReturn(new SimpleObjectProperty<>());

        securityAdvisoryService = new SecurityAdvisoryService(p2PService, keyRing, SecurityAdvisoryFixtures.SIGNERS,
                mock(PersistenceManager.class), Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC));
        securityAdvisoryDecisionService = new SecurityAdvisoryDecisionService(securityAdvisoryService, preferences, new Config());
        FilterPolicyService filterPolicyService =
                new FilterPolicyService(DenyList.empty(), filterManager, securityAdvisoryDecisionService);

        Provider provider = mock(Provider.class);
        when(provider.getFilterPolicyService()).thenReturn(filterPolicyService);

        tradeManager = spy(new TradeManager(mock(User.class), keyRing,
                mock(BtcWalletService.class), mock(BsqWalletService.class), mock(OpenOfferManager.class),
                mock(OfferFilterService.class), mock(ClosedTradableManager.class), mock(BsqSwapTradeManager.class),
                mock(FailedTradesManager.class), p2PService, mock(PriceFeedService.class),
                mock(DelayedPayoutTxReceiverService.class), mock(TradeStatisticsManager.class), mock(TradeUtil.class),
                mock(MediatorManager.class), provider, mock(ClockWatcher.class), mock(PersistenceManager.class),
                mock(ReferralIdService.class), mock(CorePersistenceProtoResolver.class),
                mock(DumpDelayedPayoutTx.class), false));

        Offer offer = mock(Offer.class);
        when(offer.isFiatOffer()).thenReturn(true);
        when(offer.getCurrencyCode()).thenReturn("EUR");

        ProcessModel processModel = mock(ProcessModel.class);
        when(processModel.getP2PService()).thenReturn(p2PService);
        when(processModel.getProvider()).thenReturn(provider);
        when(processModel.getFilterPolicyService()).thenReturn(filterPolicyService);
        when(processModel.getTradeManager()).thenReturn(tradeManager);
        when(processModel.getTradePeer()).thenReturn(mock(TradingPeer.class));
        when(processModel.getFinalizedDepositTx()).thenReturn(new byte[]{1});

        trade = mock(SellerAsMakerTrade.class);
        when(trade.getId()).thenReturn("trade-id");
        when(trade.getOffer()).thenReturn(offer);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getTradeProtocolModel()).thenReturn(processModel);
        when(trade.getTradeState()).thenReturn(Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        when(trade.getTradePhase()).thenReturn(Trade.Phase.TAKER_FEE_PUBLISHED);
        when(trade.getDelayedPayoutTxBytes()).thenReturn(new byte[]{1});
        when(trade.getHold()).thenCallRealMethod();
        when(trade.holdStep()).thenCallRealMethod();
        when(trade.consumeEndOfHold()).thenCallRealMethod();

        protocol = new SellerAsMakerProtocol(trade) {
            @Override
            protected FluentProtocol given(FluentProtocol.Condition condition) {
                return new FluentProtocol(this) {
                    private Setup recordedSetup;

                    {
                        condition(condition);
                    }

                    @Override
                    public FluentProtocol setup(Setup setup) {
                        recordedSetup = setup;
                        return this;
                    }

                    @Override
                    public FluentProtocol executeTasks() {
                        return run(() -> executedTasks.addAll(List.of(recordedSetup.getTasks())));
                    }
                };
            }
        };
        doReturn(protocol).when(tradeManager).getTradeProtocol(trade);
        tradeManager.getObservableList().add(trade);
    }

    @AfterEach
    void tearDown() {
        UserThread.setExecutor(previousExecutor);
        UserThread.setTimerClass(FrameRateTimer.class);
        ManualTimer.clear();
    }

    @Test
    void aNewerSecurityAdvisoryInInitialP2PDataHoldsAPersistedTradeAtStartup() {
        when(p2PService.isBootstrapped()).thenReturn(true);
        dataMap.put(new P2PDataStorage.ByteArray(new byte[]{1}), toEntry(stopBelow("99.0.0")));

        // Same order as DomainInitialisation: security advisories before TradeManager
        securityAdvisoryService.onAllServicesInitialized();
        securityAdvisoryDecisionService.onAllServicesInitialized();
        tradeManager.onAllServicesInitialized();

        assertEquals(List.of(), executedTasks);
        verify(trade).setHoldError(Res.get("trade.hold.SECURITY_ADVISORY_WAITS"));

        assertTrue(securityAdvisoryDecisionService.answer(securityAdvisoryDecisionService.getPendingSecurityAdvisories().get(0), false));
        assertTrue(executedTasks.contains(SellerPublishesDepositTx.class));
    }

    @Test
    void aNewerSecurityAdvisoryInGetDataResponseHoldsAPersistedTradeBeforeBootstrapCompletes() {
        when(p2PService.isBootstrapped()).thenReturn(false);
        Queue<Runnable> queuedUserThreadTasks = new ArrayDeque<>();
        UserThread.setExecutor(queuedUserThreadTasks::add);

        securityAdvisoryService.onAllServicesInitialized();
        securityAdvisoryDecisionService.onAllServicesInitialized();
        tradeManager.onAllServicesInitialized();

        // GetDataResponse adds entries and signals onDataReceived within one user-thread task
        ProtectedStorageEntry entry = toEntry(stopBelow("99.0.0"));
        mapListeners.forEach(listener -> listener.onAdded(List.of(entry)));
        bootstrapListeners.forEach(P2PServiceListener::onDataReceived);

        assertEquals(List.of(), executedTasks);
        verify(trade).setHoldError(Res.get("trade.hold.SECURITY_ADVISORY_WAITS"));

        while (!queuedUserThreadTasks.isEmpty()) {
            queuedUserThreadTasks.remove().run();
        }
        assertEquals(List.of(), executedTasks);

        assertTrue(securityAdvisoryDecisionService.answer(securityAdvisoryDecisionService.getPendingSecurityAdvisories().get(0), false));
        assertTrue(executedTasks.contains(SellerPublishesDepositTx.class));
    }

    // Re-initializing an already-initialized trade after its hold ended must not leave a stale held-step flag
    @Test
    void reinitializingAfterHoldEndedDoesNotRepeatResumableStepsOnLaterPolicyChange() {
        when(p2PService.isBootstrapped()).thenReturn(true);
        dataMap.put(new P2PDataStorage.ByteArray(new byte[]{1}), toEntry(stopBelow("99.0.0")));
        securityAdvisoryService.onAllServicesInitialized();
        securityAdvisoryDecisionService.onAllServicesInitialized();
        tradeManager.onAllServicesInitialized();
        assertEquals(List.of(), executedTasks);

        // Hold ends while the trade is outside open trades (e.g. moved to failed trades), then unFailTrade
        // re-initializes the protocol
        tradeManager.getObservableList().remove(trade);
        assertTrue(securityAdvisoryDecisionService.answer(securityAdvisoryDecisionService.getPendingSecurityAdvisories().get(0), false));
        assertEquals(List.of(), executedTasks);

        protocol.onInitialized();
        assertEquals(1, executedTasks.stream().filter(SellerPublishesDepositTx.class::equals).count());

        // A later unrelated policy change must not run the resumable step a second time
        protocol.onPolicyChanged();
        assertEquals(1, executedTasks.stream().filter(SellerPublishesDepositTx.class::equals).count());
    }

    private static SoftwareSecurityAdvisory stopBelow(String version) {
        return new SoftwareSecurityAdvisory(version, "", false, false, false, false, false);
    }

    private static ProtectedStorageEntry toEntry(SoftwareSecurityAdvisory content) {
        SecurityAdvisoryPayload payload = new SecurityAdvisoryPayload(signedSecurityAdvisory(content, NOW - 1), Sig.generateKeyPair().getPublic());
        ProtectedStorageEntry entry = mock(ProtectedStorageEntry.class);
        when(entry.getProtectedStoragePayload()).thenReturn(payload);
        return entry;
    }
}
