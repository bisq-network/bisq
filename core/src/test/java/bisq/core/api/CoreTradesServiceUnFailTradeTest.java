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

package bisq.core.api;

import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.offer.OfferUtil;
import bisq.core.offer.bisq_v1.TakeOfferModel;
import bisq.core.offer.bsq_swap.BsqSwapTakeOfferModel;
import bisq.core.provider.mempool.MempoolService;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.trade.ClosedTradableFormatter;
import bisq.core.trade.ClosedTradableManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.CleanupMailboxMessagesService;
import bisq.core.trade.bisq_v1.DumpDelayedPayoutTx;
import bisq.core.trade.bisq_v1.FailedTradesManager;
import bisq.core.trade.bisq_v1.TradeUtil;
import bisq.core.trade.bsq_swap.BsqSwapTradeManager;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.user.Preferences;
import bisq.core.user.User;

import bisq.common.crypto.KeyRing;
import bisq.common.persistence.PersistenceManager;
import bisq.common.util.Tuple2;

import org.bitcoinj.core.Transaction;

import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CoreTradesServiceUnFailTradeTest {
    private static final String TRADE_ID = "tradeId";

    private final TradeManager tradeManager = mock(TradeManager.class);
    private final ProcessModel processModel = mock(ProcessModel.class);
    private final Trade trade = mock(Trade.class);
    private FailedTradesManager failedTradesManager;
    private CoreTradesService coreTradesService;

    @BeforeEach
    void setUp() {
        when(trade.getId()).thenReturn(TRADE_ID);
        when(trade.getDate()).thenReturn(new Date());
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getDelayedPayoutTxBytes()).thenReturn(new byte[]{1});
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        TradeUtil tradeUtil = mock(TradeUtil.class);
        when(tradeUtil.getTradeAddresses(trade)).thenReturn(new Tuple2<>("multisig", "payout"));
        failedTradesManager = new FailedTradesManager(mock(KeyRing.class), mock(PriceFeedService.class),
                btcWalletService, mock(Preferences.class), mock(PersistenceManager.class), tradeUtil,
                mock(CleanupMailboxMessagesService.class), mock(DumpDelayedPayoutTx.class), false);
        failedTradesManager.add(trade);
        coreTradesService = new CoreTradesService(new CoreContext(),
                mock(CoreWalletsService.class),
                mock(CoreOffersService.class),
                btcWalletService,
                mock(OfferUtil.class),
                mock(BsqSwapTradeManager.class),
                mock(ClosedTradableManager.class),
                mock(ClosedTradableFormatter.class),
                failedTradesManager,
                mock(MempoolService.class),
                () -> mock(TakeOfferModel.class),
                () -> mock(BsqSwapTakeOfferModel.class),
                mock(TakeOfferPreconditions.class),
                tradeManager,
                tradeUtil,
                mock(User.class));
    }

    // The deposit of a trade which was on hold is not published yet, and the seller continues with it after the hold
    @Test
    void aTradeWithACompleteDepositTxCanBeReopened() {
        when(processModel.getFinalizedDepositTx()).thenReturn(new byte[]{1});

        coreTradesService.unFailTrade(TRADE_ID);

        assertReopened();
    }

    @Test
    void aTradeWithAPublishedDepositCanBeReopened() {
        when(trade.getDepositTx()).thenReturn(mock(Transaction.class));

        coreTradesService.unFailTrade(TRADE_ID);

        assertReopened();
    }

    @Test
    void aTradeWithoutACompleteDepositTxStaysFailed() {
        assertThrows(IllegalStateException.class, () -> coreTradesService.unFailTrade(TRADE_ID));

        assertEquals(List.of(trade), failedTradesManager.getTrades());
        verify(tradeManager, never()).addTradeToPendingTrades(any());
    }

    private void assertReopened() {
        assertEquals(List.of(), failedTradesManager.getTrades());
        verify(tradeManager).addTradeToPendingTrades(trade);
    }
}
