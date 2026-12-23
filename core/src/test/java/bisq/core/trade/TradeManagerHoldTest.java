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

package bisq.core.trade;

import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.dao.burningman.DelayedPayoutTxReceiverService;
import bisq.core.filter.FilterPolicyService;
import bisq.core.offer.OfferFilterService;
import bisq.core.offer.OpenOfferManager;
import bisq.core.proto.persistable.CorePersistenceProtoResolver;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.support.dispute.mediation.mediator.MediatorManager;
import bisq.core.trade.bisq_v1.DumpDelayedPayoutTx;
import bisq.core.trade.bisq_v1.FailedTradesManager;
import bisq.core.trade.bisq_v1.TradeUtil;
import bisq.core.trade.bsq_swap.BsqSwapTradeManager;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.bisq_v1.DisputeProtocol;
import bisq.core.trade.statistics.ReferralIdService;
import bisq.core.trade.statistics.TradeStatisticsManager;
import bisq.core.user.User;

import bisq.network.p2p.P2PService;

import bisq.common.ClockWatcher;
import bisq.common.crypto.KeyRing;
import bisq.common.persistence.PersistenceManager;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TradeManagerHoldTest {
    // An open trade learns about the end of its hold, also if another trade fails to continue
    @Test
    @SuppressWarnings("unchecked")
    void eachOpenTradeLearnsAboutAChangeOfThePolicy() {
        FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.isBootstrapped()).thenReturn(true);
        TradeManager tradeManager = newTradeManager(filterPolicyService, p2PService);
        DisputeProtocol failingProtocol = addTrade(tradeManager, "failing");
        DisputeProtocol protocol = addTrade(tradeManager, "other");
        doThrow(new IllegalStateException("test")).when(failingProtocol).onPolicyChanged();
        when(p2PService.getNetworkNode()).thenReturn(null);

        tradeManager.onAllServicesInitialized();

        ArgumentCaptor<Runnable> listener = ArgumentCaptor.forClass(Runnable.class);
        verify(filterPolicyService).addListener(listener.capture());
        verify(protocol).initialize(any(), any(), any());
        verify(protocol, never()).onPolicyChanged();

        listener.getValue().run();

        verify(failingProtocol).onPolicyChanged();
        verify(protocol).onPolicyChanged();
    }

    // The record of a hold must not go on while the node does not follow the trade
    @Test
    void theRecordOfAHoldEndsWhenTheTradeLeavesTheOpenTrades() {
        TradeManager tradeManager = newTradeManager(mock(FilterPolicyService.class), mock(P2PService.class));
        Trade failed = mock(Trade.class);
        Trade completed = mock(Trade.class);

        tradeManager.onMoveInvalidTradeToFailedTrades(failed);
        verify(failed).endHoldPeriod(anyLong());

        tradeManager.onTradeCompleted(completed);
        verify(completed).endHoldPeriod(anyLong());

    }

    // A step which has waited goes on if the hold has ended while the trade was a failed one
    @Test
    void aTradeWhichIsOpenAgainLearnsAboutTheChangesMeanwhile() {
        TradeManager tradeManager = newTradeManager(mock(FilterPolicyService.class), mock(P2PService.class));
        Trade trade = mock(Trade.class);
        when(trade.isInitialized()).thenReturn(true);
        DisputeProtocol protocol = mock(DisputeProtocol.class);
        doReturn(protocol).when(tradeManager).getTradeProtocol(trade);

        tradeManager.addTradeToPendingTrades(trade);

        verify(protocol).onPolicyChanged();
        assertTrue(tradeManager.getObservableList().contains(trade));
    }

    private static TradeManager newTradeManager(FilterPolicyService filterPolicyService, P2PService p2PService) {
        Provider provider = mock(Provider.class);
        when(provider.getFilterPolicyService()).thenReturn(filterPolicyService);
        return spy(new TradeManager(mock(User.class), mock(KeyRing.class),
                mock(BtcWalletService.class), mock(BsqWalletService.class), mock(OpenOfferManager.class),
                mock(OfferFilterService.class), mock(ClosedTradableManager.class), mock(BsqSwapTradeManager.class),
                mock(FailedTradesManager.class), p2PService, mock(PriceFeedService.class),
                mock(DelayedPayoutTxReceiverService.class), mock(TradeStatisticsManager.class), mock(TradeUtil.class),
                mock(MediatorManager.class), provider, mock(ClockWatcher.class), mock(PersistenceManager.class),
                mock(ReferralIdService.class), mock(CorePersistenceProtoResolver.class),
                mock(DumpDelayedPayoutTx.class), false));
    }

    private static DisputeProtocol addTrade(TradeManager tradeManager, String id) {
        Trade trade = mock(Trade.class);
        when(trade.getId()).thenReturn(id);
        DisputeProtocol protocol = mock(DisputeProtocol.class);
        doReturn(protocol).when(tradeManager).getTradeProtocol(trade);
        tradeManager.getObservableList().add(trade);
        return protocol;
    }
}
