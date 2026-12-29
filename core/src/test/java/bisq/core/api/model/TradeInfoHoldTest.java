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

package bisq.core.api.model;

import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.offer.Offer;
import bisq.core.offer.TradeKind;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.bisq_v1.BuyerAsMakerTrade;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.protocol.bisq_v1.model.TradingPeer;
import bisq.core.trade.protocol.bisq_v1.tasks.SepaInstantTakerContractFixture;
import bisq.core.util.JsonUtil;

import org.bitcoinj.core.Coin;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TradeInfoHoldTest {
    @BeforeAll
    static void setUpResources() {
        Res.setup();
    }

    // A trade moved to failed or closed trades during the current run keeps its initialized provider until restart,
    // but TradeInfo must report an active hold only for open ("Pending") trades.
    @Test
    void reportsHoldOnlyForPendingOpenTrades() {
        SepaInstantTakerContractFixture fixture = new SepaInstantTakerContractFixture(true);
        Offer offer = new Offer(fixture.contract.getOfferPayload());
        FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
        when(filterPolicyService.isNewTradePaused(TradeKind.OTHER)).thenReturn(true);

        ProcessModel processModel = mock(ProcessModel.class);
        when(processModel.getProvider()).thenReturn(mock(Provider.class));
        when(processModel.getFilterPolicyService()).thenReturn(filterPolicyService);
        when(processModel.getPubKeyRing()).thenReturn(fixture.makerPubKeyRing);
        when(processModel.getTradePeer()).thenReturn(mock(TradingPeer.class));

        Coin fee = Coin.valueOf(1000);
        Trade trade = new BuyerAsMakerTrade(offer, fee, fee, true, null,
                fixture.contract.getMediatorNodeAddress(),
                fixture.contract.getRefundAgentNodeAddress(),
                mock(BtcWalletService.class), processModel, "trade");
        trade.setContract(fixture.contract);
        trade.setContractAsJson(JsonUtil.objectToJson(fixture.contract));
        assertTrue(trade.getHold().isPresent());

        TradeInfo openInfo = TradeInfo.toTradeInfo(trade, "Buyer", true, "Pending");
        TradeInfo failedInfo = TradeInfo.toTradeInfo(trade, "Buyer", true, "N/A");
        TradeInfo closedInfo = TradeInfo.toTradeInfo(trade, "Buyer", true, "Completed");

        assertEquals(TradeHold.SECURITY_ADVISORY_WAITS.getDescription(trade), openInfo.toProtoMessage().getHold());
        assertEquals("", failedInfo.toProtoMessage().getHold());
        assertEquals("", closedInfo.toProtoMessage().getHold());

        // Round-trip via fromProto must preserve both non-empty and empty hold fields
        TradeInfo restoredOpen = TradeInfo.fromProto(openInfo.toProtoMessage());
        TradeInfo restoredClosed = TradeInfo.fromProto(closedInfo.toProtoMessage());
        assertEquals(TradeHold.SECURITY_ADVISORY_WAITS.getDescription(trade), restoredOpen.getHold());
        assertEquals(TradeHold.SECURITY_ADVISORY_WAITS.getDescription(trade), restoredOpen.toProtoMessage().getHold());
        assertEquals("", restoredClosed.getHold());
        assertEquals("", restoredClosed.toProtoMessage().getHold());
    }
}
