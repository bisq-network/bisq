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

package bisq.core.trade.protocol.bisq_v1.tasks.taker;

import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.TradeWalletService;
import bisq.core.btc.wallet.TxBroadcaster;
import bisq.core.dao.state.model.blockchain.TxType;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.offer.Offer;
import bisq.core.offer.TradeKind;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.TradeModel;
import bisq.core.trade.model.bisq_v1.BuyerAsTakerTrade;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.bisq_v1.DisputeProtocol;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.protocol.bisq_v1.model.TradingPeer;
import bisq.core.trade.protocol.bisq_v1.tasks.TradeTask;

import bisq.common.taskrunner.TaskRunner;

import org.bitcoinj.core.Transaction;
import org.bitcoinj.params.MainNetParams;

import java.util.concurrent.atomic.AtomicInteger;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A hold arriving while the asynchronous taker fee broadcast is in flight pauses the task runner before the subsequent
 * signing and message-sending tasks, resuming once if the hold ends before timeout.
 */
class TakerPublishFeeTxHoldTest {
    private static final AtomicInteger NEXT_TASK_RUNS = new AtomicInteger();

    public static class RecordingNextTask extends TradeTask {
        public RecordingNextTask(TaskRunner<Trade> taskHandler, Trade trade) {
            super(taskHandler, trade);
        }

        @Override
        protected void run() {
            NEXT_TASK_RUNS.incrementAndGet();
            complete();
        }
    }

    private FilterPolicyService filterPolicyService;
    private TradeWalletService tradeWalletService;
    private BsqWalletService bsqWalletService;
    private TradeManager tradeManager;
    private Trade trade;
    private Transaction feeTx;
    private boolean isTimeoutRunning;
    private DisputeProtocol protocol;

    @BeforeEach
    void setUp() {
        Res.setup();
        NEXT_TASK_RUNS.set(0);
        isTimeoutRunning = true;

        filterPolicyService = mock(FilterPolicyService.class);
        tradeWalletService = mock(TradeWalletService.class);
        bsqWalletService = mock(BsqWalletService.class);
        tradeManager = mock(TradeManager.class);
        feeTx = new Transaction(MainNetParams.get());

        Offer offer = mock(Offer.class);
        when(offer.getCurrencyCode()).thenReturn("EUR");

        ProcessModel processModel = mock(ProcessModel.class);
        when(processModel.getProvider()).thenReturn(mock(Provider.class));
        when(processModel.getFilterPolicyService()).thenReturn(filterPolicyService);
        when(processModel.getTradeManager()).thenReturn(tradeManager);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        when(processModel.getBsqWalletService()).thenReturn(bsqWalletService);
        when(processModel.getTakeOfferFeeTx()).thenReturn(feeTx);
        when(processModel.getTradePeer()).thenReturn(mock(TradingPeer.class));

        trade = mock(BuyerAsTakerTrade.class);
        when(trade.getId()).thenReturn("trade-id");
        when(trade.getOffer()).thenReturn(offer);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getHold()).thenCallRealMethod();
        when(trade.holdStep()).thenCallRealMethod();
        when(trade.consumeEndOfHold()).thenCallRealMethod();

        protocol = new DisputeProtocol(trade) {
            @Override
            protected boolean isTimeoutRunning() {
                return isTimeoutRunning;
            }
        };
        when(tradeManager.getTradeProtocol(trade)).thenReturn(protocol);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void advancesImmediatelyWhenNoHoldApplies(boolean isBtcFee) {
        TxBroadcaster.Callback callback = startFeeBroadcast(isBtcFee);

        callback.onSuccess(feeTx);

        verify(trade).setState(Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        assertEquals(1, NEXT_TASK_RUNS.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void pausesBeforeSubsequentSigningWhenHoldArrivesDuringBroadcastAndResumesOnce(boolean isBtcFee) {
        TxBroadcaster.Callback callback = startFeeBroadcast(isBtcFee);

        when(filterPolicyService.isNewTradePaused(TradeKind.OTHER)).thenReturn(true);
        callback.onSuccess(feeTx);

        verify(trade).setState(Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        verify(tradeManager).requestPersistence();
        assertEquals(0, NEXT_TASK_RUNS.get());

        // Still held: policy notification does not advance
        protocol.onPolicyChanged();
        assertEquals(0, NEXT_TASK_RUNS.get());

        // Hold ends before timeout: advances exactly once
        when(filterPolicyService.isNewTradePaused(TradeKind.OTHER)).thenReturn(false);
        protocol.onPolicyChanged();
        assertEquals(1, NEXT_TASK_RUNS.get());

        protocol.onPolicyChanged();
        assertEquals(1, NEXT_TASK_RUNS.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void doesNotResumeAfterTimeoutWhenHoldEndsTooLate(boolean isBtcFee) {
        TxBroadcaster.Callback callback = startFeeBroadcast(isBtcFee);

        when(filterPolicyService.isNewTradePaused(TradeKind.OTHER)).thenReturn(true);
        callback.onSuccess(feeTx);
        assertEquals(0, NEXT_TASK_RUNS.get());

        isTimeoutRunning = false;
        when(filterPolicyService.isNewTradePaused(TradeKind.OTHER)).thenReturn(false);
        protocol.onPolicyChanged();

        assertEquals(0, NEXT_TASK_RUNS.get());
    }

    @SuppressWarnings("unchecked")
    private TxBroadcaster.Callback startFeeBroadcast(boolean isBtcFee) {
        when(trade.isCurrencyForTakerFeeBtc()).thenReturn(isBtcFee);
        if (!isBtcFee) {
            when(tradeWalletService.getClonedTransaction(feeTx)).thenReturn(feeTx);
        }
        TaskRunner<TradeModel> taskRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                () -> {
                },
                errorMessage -> {
                });
        taskRunner.addTasks(TakerPublishFeeTx.class, RecordingNextTask.class);
        taskRunner.run();

        ArgumentCaptor<TxBroadcaster.Callback> callback = ArgumentCaptor.forClass(TxBroadcaster.Callback.class);
        if (isBtcFee) {
            verify(tradeWalletService).broadcastTx(same(feeTx), callback.capture());
        } else {
            verify(bsqWalletService).commitTx(same(feeTx), eq(TxType.PAY_TRADE_FEE));
            verify(bsqWalletService).broadcastTx(same(feeTx), callback.capture(), eq(1));
        }
        return callback.getValue();
    }
}
