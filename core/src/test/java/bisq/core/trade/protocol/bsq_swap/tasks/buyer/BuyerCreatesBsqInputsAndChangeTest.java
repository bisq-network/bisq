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
package bisq.core.trade.protocol.bsq_swap.tasks.buyer;

import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.model.RawTransactionInput;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.dao.governance.param.Param;
import bisq.core.dao.governance.period.PeriodService;
import bisq.core.dao.state.DaoStateService;
import bisq.core.filter.FilterManager;
import bisq.core.offer.Offer;
import bisq.core.provider.fee.FeeService;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.bsq_swap.model.BsqSwapProtocolModel;
import bisq.core.trade.protocol.bsq_swap.tasks.buyer_as_maker.BuyerAsMakerCreatesBsqInputsAndChange;
import bisq.core.trade.protocol.bsq_swap.tasks.buyer_as_taker.BuyerAsTakerCreatesBsqInputsAndChange;

import bisq.common.crypto.PubKeyRing;
import bisq.common.taskrunner.Task;
import bisq.common.taskrunner.TaskRunner;
import bisq.common.util.Tuple2;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.SegwitAddress;
import org.bitcoinj.params.MainNetParams;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BuyerCreatesBsqInputsAndChangeTest {
    private static final long TRADE_FEE = 10;
    private static final long TX_FEE_PER_VBYTE = 10;
    private static final int CHAIN_HEIGHT = 1;
    // One BSQ input and no BSQ change is 104 vbytes, so the buyer's tx fee is 10 * 104 - 10 = 1030
    private static final long BUYERS_TX_FEE = 1030;
    private static final long DUST_LIMIT = 546;

    @ParameterizedTest
    @ValueSource(classes = {BuyerAsMakerCreatesBsqInputsAndChange.class,
            BuyerAsTakerCreatesBsqInputsAndChange.class})
    void acceptsTheSmallestBtcPayoutAboveDust(Class<? extends Task<?>> taskClass) {
        Fixture fixture = new Fixture(BUYERS_TX_FEE + DUST_LIMIT);

        fixture.run(taskClass);

        assertTrue(fixture.completed.get(), fixture.errorMessage.get());
        assertEquals(DUST_LIMIT, fixture.protocolModel.getPayout());
    }

    // The network does not relay a tx with a dust output. The buyer would have shown its BSQ inputs to the peer for
    // a swap which cannot complete.
    @ParameterizedTest
    @ValueSource(classes = {BuyerAsMakerCreatesBsqInputsAndChange.class,
            BuyerAsTakerCreatesBsqInputsAndChange.class})
    void refusesABtcPayoutBelowDustBeforeReservingAnAddress(Class<? extends Task<?>> taskClass) {
        Fixture fixture = new Fixture(BUYERS_TX_FEE + DUST_LIMIT - 1);

        fixture.run(taskClass);

        assertFalse(fixture.completed.get());
        assertTrue(fixture.errorMessage.get().contains("Buyers BTC payout is non-positive or below dust: 545"),
                fixture.errorMessage.get());
        verify(fixture.btcWalletService, never()).getFreshAddressEntry();
        verify(fixture.bsqWalletService, never()).getUnusedAddress();
    }

    @ParameterizedTest
    @ValueSource(classes = {BuyerAsMakerCreatesBsqInputsAndChange.class,
            BuyerAsTakerCreatesBsqInputsAndChange.class})
    void refusesANegativeBtcPayout(Class<? extends Task<?>> taskClass) {
        Fixture fixture = new Fixture(BUYERS_TX_FEE - 1);

        fixture.run(taskClass);

        assertFalse(fixture.completed.get());
        assertTrue(fixture.errorMessage.get().contains("Buyers BTC payout is non-positive or below dust: -1"),
                fixture.errorMessage.get());
    }

    private static class Fixture {
        private final BsqSwapProtocolModel protocolModel = new BsqSwapProtocolModel(mock(PubKeyRing.class));
        private final BsqSwapTrade trade = mock(BsqSwapTrade.class);
        private final BtcWalletService btcWalletService = mock(BtcWalletService.class);
        private final BsqWalletService bsqWalletService = mock(BsqWalletService.class);
        private final AtomicBoolean completed = new AtomicBoolean();
        private final AtomicReference<String> errorMessage = new AtomicReference<>("");

        Fixture(long btcTradeAmount) {
            configureFeeService();
            try {
                when(bsqWalletService.getBuyersBsqInputsForBsqSwapTx(any()))
                        .thenReturn(new Tuple2<>(List.of(mock(RawTransactionInput.class)), Coin.ZERO));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            AddressEntry addressEntry = mock(AddressEntry.class);
            when(addressEntry.getAddressString()).thenReturn("btcAddress");
            when(btcWalletService.getFreshAddressEntry()).thenReturn(addressEntry);
            when(bsqWalletService.getUnusedAddress())
                    .thenReturn(SegwitAddress.fromKey(MainNetParams.get(), new ECKey()));

            Provider provider = mock(Provider.class);
            when(provider.getBtcWalletService()).thenReturn(btcWalletService);
            when(provider.getBsqWalletService()).thenReturn(bsqWalletService);
            protocolModel.applyTransient(provider, mock(TradeManager.class), mock(Offer.class));

            when(trade.getBsqSwapProtocolModel()).thenReturn(protocolModel);
            when(trade.getAmountAsLong()).thenReturn(btcTradeAmount);
            when(trade.getBsqTradeAmount()).thenReturn(100_000L);
            when(trade.getMakerFeeAsLong()).thenReturn(TRADE_FEE);
            when(trade.getTakerFeeAsLong()).thenReturn(TRADE_FEE);
            when(trade.getTxFeePerVbyte()).thenReturn(TX_FEE_PER_VBYTE);
        }

        @SuppressWarnings({"rawtypes", "unchecked"})
        void run(Class<? extends Task<?>> taskClass) {
            TaskRunner taskRunner = new TaskRunner(trade,
                    BsqSwapTrade.class,
                    () -> completed.set(true),
                    errorMessage::set);
            taskRunner.addTasks(taskClass);
            taskRunner.run();
        }
    }

    private static void configureFeeService() {
        DaoStateService daoStateService = mock(DaoStateService.class);
        PeriodService periodService = mock(PeriodService.class);
        FilterManager filterManager = mock(FilterManager.class);
        when(periodService.getChainHeight()).thenReturn(CHAIN_HEIGHT);
        when(daoStateService.getParamValueAsCoin(Param.DEFAULT_MAKER_FEE_BSQ, CHAIN_HEIGHT))
                .thenReturn(Coin.valueOf(TRADE_FEE));
        when(daoStateService.getParamValueAsCoin(Param.MIN_MAKER_FEE_BSQ, CHAIN_HEIGHT))
                .thenReturn(Coin.valueOf(TRADE_FEE));
        when(daoStateService.getParamValueAsCoin(Param.DEFAULT_TAKER_FEE_BSQ, CHAIN_HEIGHT))
                .thenReturn(Coin.valueOf(TRADE_FEE));
        when(daoStateService.getParamValueAsCoin(Param.MIN_TAKER_FEE_BSQ, CHAIN_HEIGHT))
                .thenReturn(Coin.valueOf(TRADE_FEE));

        new FeeService(daoStateService, periodService).onAllServicesInitialized(filterManager);
    }
}
