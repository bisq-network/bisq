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
import bisq.core.offer.OfferBookService;
import bisq.core.offer.OfferFilterService;
import bisq.core.offer.OpenOffer;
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
import bisq.core.trade.model.TradableList;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;
import bisq.core.trade.statistics.ReferralIdService;
import bisq.core.trade.statistics.TradeStatisticsManager;
import bisq.core.user.User;

import bisq.common.ClockWatcher;
import bisq.common.UserThread;
import bisq.common.persistence.PersistenceManager;

import org.bitcoinj.core.Transaction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.BUYER;
import static org.bitcoinj.core.TransactionConfidence.ConfidenceType.PENDING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * The BTC seller of a BSQ swap as maker. A taker who pays BSQ sends its BSQ inputs with its take offer request, the
 * seller signs the swap tx over its BTC inputs and sends it, and the taker signs its inputs and publishes the tx.
 * See docs/specifications/trade/bsq-swap-seller-signing.md.
 */
class BsqSwapSellerAsMakerAuthorizationTest {
    private BsqSwapSellerTestEnvironment env;
    private PersistenceManager<TradableList<OpenOffer>> openOffersPersistence;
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

        openOffersPersistence = mock(PersistenceManager.class);
        openOfferManager = new OpenOfferManager(new CoreContext(),
                null,
                env.keyRing,
                null,
                env.p2PService,
                env.btcWalletService,
                env.tradeWalletService,
                env.bsqWalletService,
                mock(OfferBookService.class),
                null,
                null,
                null,
                null,
                null,
                null,
                env.daoFacade,
                null,
                null,
                null,
                null,
                openOffersPersistence,
                null);
        openOfferManager.getObservableList().add(new OpenOffer(env.offer));
        env.useOpenOfferManager(openOfferManager);

        bsqSwapTradeManager = mock(BsqSwapTradeManager.class);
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
        receiveRequest();
        Transaction published = env.buyerSigns(env.lastSentTx(), env.buyersKey);

        env.walletsReceive(published, PENDING);

        ArgumentCaptor<BsqSwapTrade> completed = ArgumentCaptor.forClass(BsqSwapTrade.class);
        verify(bsqSwapTradeManager).onTradeCompleted(completed.capture());
        assertEquals(BsqSwapTrade.State.COMPLETED, completed.getValue().getTradeState());
        assertEquals(published.getTxId().toString(), completed.getValue().getTxId());
    }

    private void receiveRequest() {
        tradeManager.onDirectMessage(
                env.fromBuyer(env.buyersBsqSwapRequest(env.newBuyersBsqInput(false, env.takerFee))),
                BUYER);
    }
}
