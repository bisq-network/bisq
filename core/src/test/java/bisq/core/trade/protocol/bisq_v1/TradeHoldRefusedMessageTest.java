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

import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.filter.FilterPolicyService;
import bisq.core.trade.model.bisq_v1.SellerAsMakerTrade;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.bisq_v1.messages.DepositTxMessage;

import bisq.network.p2p.NodeAddress;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A message which a trade refuses has no effect on the hold of the trade.
 */
class TradeHoldRefusedMessageTest {
    private static final NodeAddress ADDRESS_OF_MESSAGE = new NodeAddress("message.onion:9999");

    // A trade without a contract is in the take offer process and expects none of the messages which a hold keeps
    // back. It refuses such a message by its phase, so a ban of the address of the message does not concern the trade.
    @Test
    void aMessageWhichATradeWithoutAContractRefusesDoesNotHoldTheTrade() {
        Provider provider = mock(Provider.class);
        FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
        when(provider.getFilterPolicyService()).thenReturn(filterPolicyService);
        when(provider.getBtcWalletService()).thenReturn(mock(BtcWalletService.class));
        when(filterPolicyService.isNodeAddressBanned(ADDRESS_OF_MESSAGE)).thenReturn(true);
        Trade trade = MediationTestTrades.sellerAsMakerTrade(provider,
                Trade.State.PREPARATION,
                Trade.DisputeState.NO_DISPUTE);
        DepositTxMessage message = mock(DepositTxMessage.class);
        when(message.getTradeId()).thenReturn(trade.getId());
        SellerAsMakerProtocol protocol = new SellerAsMakerProtocol((SellerAsMakerTrade) trade);

        protocol.onDirectTradeMessage(message, ADDRESS_OF_MESSAGE);

        assertEquals(Optional.empty(), trade.getHold());
        assertEquals(Trade.State.PREPARATION, trade.getTradeState());
        assertNull(trade.getProcessModel().getTempTradingPeerNodeAddress());
    }
}
