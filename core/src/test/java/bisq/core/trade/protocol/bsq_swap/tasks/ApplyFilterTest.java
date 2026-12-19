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

package bisq.core.trade.protocol.bsq_swap.tasks;

import bisq.core.filter.FilterPolicyService;
import bisq.core.filter.TradeFunds;
import bisq.core.offer.Offer;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.TradeModel;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;
import bisq.core.trade.protocol.bsq_swap.model.BsqSwapProtocolModel;

import bisq.network.p2p.NodeAddress;

import bisq.common.taskrunner.TaskRunner;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// See docs/specifications/application/notice-effects.md and docs/specifications/offer/new-trade-stops.md
class ApplyFilterTest {
    private static final NodeAddress PEER = new NodeAddress("peer.onion:9999");

    private final FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);

    // A swap locks no funds before it completes, so every source of a ban counts
    @Test
    void aSwapAsksForAllBans() {
        when(filterPolicyService.isOfferIdBanned("trade-id", TradeFunds.NOT_LOCKED)).thenReturn(true);

        assertEquals(List.of("failed"), apply());
    }

    // Each user decides about the stop, so also the maker fails the swap
    @Test
    void aSwapFailsWhileSwapsAreStopped() {
        assertEquals(List.of("complete"), apply());

        when(filterPolicyService.isBsqSwapDisabled()).thenReturn(true);

        assertEquals(List.of("failed"), apply());
    }

    private List<String> apply() {
        BsqSwapProtocolModel protocolModel = mock(BsqSwapProtocolModel.class);
        when(protocolModel.getFilterPolicyService()).thenReturn(filterPolicyService);
        when(protocolModel.getTradeManager()).thenReturn(mock(TradeManager.class));
        BsqSwapTrade trade = mock(BsqSwapTrade.class);
        when(trade.getId()).thenReturn("trade-id");
        when(trade.getOffer()).thenReturn(mock(Offer.class));
        when(trade.getTradingPeerNodeAddress()).thenReturn(PEER);
        when(trade.getBsqSwapProtocolModel()).thenReturn(protocolModel);
        List<String> results = new ArrayList<>();
        @SuppressWarnings("unchecked")
        TaskRunner<TradeModel> taskRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) BsqSwapTrade.class,
                () -> results.add("complete"),
                errorMessage -> results.add("failed"));
        taskRunner.addTasks(ApplyFilter.class);
        taskRunner.run();
        return results;
    }
}
