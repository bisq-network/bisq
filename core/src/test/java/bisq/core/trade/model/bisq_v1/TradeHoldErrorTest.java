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

package bisq.core.trade.model.bisq_v1;

import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.proto.CoreProtoResolver;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.protocol.Provider;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A trade shows the reason of its hold as its error. The error goes with the hold, unlike any other error.
 */
class TradeHoldErrorTest {
    private final FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
    private final Provider provider = mock(Provider.class);
    private Trade trade;

    @BeforeEach
    void setUp() {
        Res.setup();
        when(provider.getFilterPolicyService()).thenReturn(filterPolicyService);
        trade = initialize(TradeHoldPeriodTest.newTrade());
    }

    @Test
    void theErrorGoesWithTheHold() {
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);
        TradeHold.showAsError(trade);
        assertEquals(TradeHold.SECURITY_ADVISORY_WAITS.getDescription(trade), trade.getErrorMessage());

        // Another reason holds the trade now
        setUpdateRequired(true);
        TradeHold.showAsError(trade);
        assertEquals(TradeHold.UPDATE_REQUIRED.getDescription(trade), trade.getErrorMessage());

        when(filterPolicyService.isNewTradePaused(any())).thenReturn(false);
        setUpdateRequired(false);
        TradeHold.updateError(trade);
        assertNull(trade.getErrorMessage());
    }

    // The update which ends the hold, or another language, can bring another text for the same reason
    @Test
    void theErrorGoesWithTheHoldAlsoIfItsTextHasChanged() {
        setUpdateRequired(true);
        TradeHold.showAsError(trade);
        protobuf.Trade stored = ((protobuf.Tradable) trade.toProtoMessage()).getSellerAsMakerTrade().getTrade();
        Trade restored = initialize(Trade.fromProto(TradeHoldPeriodTest.newTrade(),
                stored.toBuilder().setErrorMessage("The text of another version").build(),
                mock(CoreProtoResolver.class)));

        setUpdateRequired(false);
        TradeHold.updateError(restored);

        assertNull(restored.getErrorMessage());
    }

    @Test
    void anErrorOfTheTradeStaysAfterTheHold() {
        setUpdateRequired(true);
        TradeHold.showAsError(trade);
        trade.setErrorMessage("Timeout reached.");
        TradeHold.showAsError(trade);

        setUpdateRequired(false);
        TradeHold.updateError(trade);

        assertEquals("Timeout reached.", trade.getErrorMessage());
    }

    private void setUpdateRequired(boolean isRequired) {
        when(filterPolicyService.requireUpdateToNewVersionForTrading()).thenReturn(isRequired);
    }

    private Trade initialize(Trade trade) {
        trade.getProcessModel().applyTransient(provider, mock(TradeManager.class), trade.getOffer());
        return trade;
    }
}
