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

package bisq.core.trade.protocol.bisq_v1.tasks;

import bisq.core.filter.FilterPolicyService;
import bisq.core.offer.Offer;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.TradeModel;
import bisq.core.trade.model.bisq_v1.Contract;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.protocol.bisq_v1.model.TradingPeer;

import bisq.network.p2p.NodeAddress;

import bisq.common.crypto.PubKeyRing;
import bisq.common.taskrunner.TaskRunner;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ApplyFilterTest {
    // Without an address of a message in the process model, the task takes the stored address of the peer
    @Test
    void theTaskRunsWithoutAnAddressOfAMessage() {
        ProcessModel processModel = mock(ProcessModel.class);
        FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
        TradeManager tradeManager = mock(TradeManager.class);
        NodeAddress persistedPeerAddress = mock(NodeAddress.class);
        // A trade in this state has its contract, with the address of the peer
        Contract contract = mock(Contract.class);
        when(contract.getPeersNodeAddress(any())).thenReturn(persistedPeerAddress);
        when(processModel.getTradePeer()).thenReturn(new TradingPeer());
        when(processModel.getFilterPolicyService()).thenReturn(filterPolicyService);
        when(processModel.getTradeManager()).thenReturn(tradeManager);
        Trade trade = mock(Trade.class);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getTradeState()).thenReturn(Trade.State.MAKER_SAW_ARRIVED_PUBLISH_DEPOSIT_TX_REQUEST);
        when(trade.getContract()).thenReturn(contract);
        when(trade.getTradingPeerNodeAddress()).thenReturn(persistedPeerAddress);
        when(trade.getOffer()).thenReturn(mock(Offer.class));
        AtomicBoolean completed = new AtomicBoolean();
        @SuppressWarnings("unchecked")
        TaskRunner<TradeModel> taskRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                () -> completed.set(true),
                errorMessage -> {
                });

        taskRunner.addTasks(ApplyFilter.class);
        taskRunner.run();

        assertTrue(completed.get());
        verify(filterPolicyService).isNodeAddressBanned(persistedPeerAddress);
    }

    @Test
    void contractPeerAddressBanStopsTradeAfterPeerAddressUpdate() {
        ProcessModel processModel = mock(ProcessModel.class);
        FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
        TradeManager tradeManager = mock(TradeManager.class);
        PubKeyRing myPubKeyRing = mock(PubKeyRing.class);
        Contract contract = mock(Contract.class);
        NodeAddress contractPeerAddress = new NodeAddress("banned.onion:9999");
        NodeAddress updatedPeerAddress = new NodeAddress("updated.onion:9999");
        when(contract.getPeersNodeAddress(myPubKeyRing)).thenReturn(contractPeerAddress);
        when(filterPolicyService.isNodeAddressBanned(contractPeerAddress)).thenReturn(true);
        when(processModel.getTradePeer()).thenReturn(new TradingPeer());
        when(processModel.getFilterPolicyService()).thenReturn(filterPolicyService);
        when(processModel.getTradeManager()).thenReturn(tradeManager);
        when(processModel.getPubKeyRing()).thenReturn(myPubKeyRing);
        when(processModel.getTempTradingPeerNodeAddress()).thenReturn(updatedPeerAddress);
        Trade trade = mock(Trade.class);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getContract()).thenReturn(contract);
        when(trade.getTradingPeerNodeAddress()).thenReturn(updatedPeerAddress);
        when(trade.getOffer()).thenReturn(mock(Offer.class));
        AtomicBoolean completed = new AtomicBoolean();
        AtomicReference<String> error = new AtomicReference<>();
        @SuppressWarnings("unchecked")
        TaskRunner<TradeModel> taskRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                () -> completed.set(true),
                error::set);

        taskRunner.addTasks(ApplyFilter.class);
        taskRunner.run();

        assertFalse(completed.get());
        assertNotNull(error.get());
        verify(filterPolicyService).isNodeAddressBanned(contractPeerAddress);
    }

    // The task runs with the address of the message which the node handles. Once the trade has its contract, a ban
    // counts by the address of the contract only, see trade-holds.md.
    @Test
    void aBanOfAnAddressOfAMessageDoesNotStopATradeWithAContract() {
        ProcessModel processModel = mock(ProcessModel.class);
        FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
        PubKeyRing myPubKeyRing = mock(PubKeyRing.class);
        Contract contract = mock(Contract.class);
        NodeAddress contractPeerAddress = new NodeAddress("contract.onion:9999");
        NodeAddress messageAddress = new NodeAddress("banned.onion:9999");
        when(contract.getPeersNodeAddress(myPubKeyRing)).thenReturn(contractPeerAddress);
        when(filterPolicyService.isNodeAddressBanned(messageAddress)).thenReturn(true);
        when(processModel.getTradePeer()).thenReturn(new TradingPeer());
        when(processModel.getFilterPolicyService()).thenReturn(filterPolicyService);
        when(processModel.getTradeManager()).thenReturn(mock(TradeManager.class));
        when(processModel.getPubKeyRing()).thenReturn(myPubKeyRing);
        when(processModel.getTempTradingPeerNodeAddress()).thenReturn(messageAddress);
        Trade trade = mock(Trade.class);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getContract()).thenReturn(contract);
        when(trade.getTradingPeerNodeAddress()).thenReturn(messageAddress);
        when(trade.getOffer()).thenReturn(mock(Offer.class));
        AtomicBoolean completed = new AtomicBoolean();
        AtomicReference<String> error = new AtomicReference<>();
        @SuppressWarnings("unchecked")
        TaskRunner<TradeModel> taskRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                () -> completed.set(true),
                error::set);

        taskRunner.addTasks(ApplyFilter.class);
        taskRunner.run();

        assertNull(error.get());
        assertTrue(completed.get());
        verify(filterPolicyService).isNodeAddressBanned(contractPeerAddress);
    }
}
