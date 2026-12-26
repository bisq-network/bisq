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
import bisq.core.trade.TradeManager;
import bisq.core.trade.protocol.Provider;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * When the application can ask the buyer to send the payment.
 */
class TradePaymentDueTest {
    private final FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);

    @Test
    void thePaymentIsDueOnceTheAccountOfTheSellerIsScreened() {
        Trade trade = TradeHoldPeriodTest.newTrade();
        trade.setState(Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        List<Boolean> changes = new ArrayList<>();
        trade.sellerPaymentAccountScreenedProperty().addListener((observable, oldValue, newValue) -> changes.add(newValue));
        assertFalse(trade.isPaymentDue());

        trade.setSellerPaymentAccountScreened(true);

        assertTrue(trade.isPaymentDue());
        assertEquals(List.of(true), changes);
    }

    @Test
    void thePaymentIsNotDueBeforeTheDepositIsConfirmed() {
        Trade trade = newTradeWithDuePayment();

        trade.setState(Trade.State.BUYER_SAW_DEPOSIT_TX_IN_NETWORK);
        assertFalse(trade.isPaymentDue());
    }

    @Test
    void thePaymentIsNotDueOnceTheBuyerHasReportedIt() {
        Trade trade = newTradeWithDuePayment();

        trade.setState(Trade.State.BUYER_CONFIRMED_IN_UI_FIAT_PAYMENT_INITIATED);
        assertFalse(trade.isPaymentDue());
    }

    // A dispute agent or the delayed payout decides such a trade
    @Test
    void thePaymentIsNotDueInADisputeOrAfterAFailure() {
        Trade trade = newTradeWithDuePayment();

        trade.setDisputeState(Trade.DisputeState.DISPUTE_REQUESTED);
        assertFalse(trade.isPaymentDue());

        trade.setDisputeState(Trade.DisputeState.NO_DISPUTE);
        assertTrue(trade.isPaymentDue());
        trade.setErrorMessage("The trade has failed");
        assertFalse(trade.isPaymentDue());
    }

    // The node does not continue the trade during a hold, so the buyer must not pay into it
    @Test
    void thePaymentIsNotDueDuringAHold() {
        Trade trade = newTradeWithDuePayment();

        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);
        assertFalse(trade.isPaymentDue());

        when(filterPolicyService.isNewTradePaused(any())).thenReturn(false);
        assertTrue(trade.isPaymentDue());
    }

    // A trade which the node follows, with a confirmed deposit and a screened account of the seller
    private Trade newTradeWithDuePayment() {
        Provider provider = mock(Provider.class);
        when(provider.getFilterPolicyService()).thenReturn(filterPolicyService);
        Trade trade = TradeHoldPeriodTest.newTrade();
        trade.getProcessModel().applyTransient(provider, mock(TradeManager.class), trade.getOffer());
        trade.setState(Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        trade.setSellerPaymentAccountScreened(true);
        assertTrue(trade.isPaymentDue());
        return trade;
    }
}
