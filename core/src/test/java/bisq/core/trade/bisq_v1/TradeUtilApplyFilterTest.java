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

package bisq.core.trade.bisq_v1;

import bisq.core.filter.FilterPolicyService;
import bisq.core.offer.Offer;
import bisq.core.payment.payload.PaymentAccountPayload;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;

import bisq.network.p2p.NodeAddress;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class TradeUtilApplyFilterTest {
    private static final NodeAddress PEER = new NodeAddress("peer.onion:9999");

    private final FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
    private final Offer offer = mock(Offer.class);

    @Test
    void aBanOfThePeerTheOfferOrTheAccountStopsTheTrade() {
        PaymentAccountPayload account = mock(PaymentAccountPayload.class);
        assertEquals(List.of(), apply(account));

        when(filterPolicyService.isNodeAddressBanned(PEER)).thenReturn(true);
        assertEquals(List.of("banned"), apply(account));

        when(filterPolicyService.isNodeAddressBanned(PEER)).thenReturn(false);
        when(filterPolicyService.isOfferIdBanned("trade-id")).thenReturn(true);
        assertEquals(List.of("banned"), apply(account));

        when(filterPolicyService.isOfferIdBanned("trade-id")).thenReturn(false);
        when(filterPolicyService.arePeersPaymentAccountDataBanned(account)).thenReturn(true);
        assertEquals(List.of("banned"), apply(account));
    }

    @Test
    void theBanOfACurrencyOrPaymentMethodStopsTheTrade() {
        when(filterPolicyService.isCurrencyBanned("EUR")).thenReturn(true);
        when(offer.getCurrencyCode()).thenReturn("EUR");

        assertEquals(List.of("banned"), apply(null));

        when(offer.getCurrencyCode()).thenReturn("USD");
        when(offer.getPaymentMethod()).thenReturn(PaymentMethod.SEPA);
        when(filterPolicyService.isPaymentMethodBanned(PaymentMethod.SEPA)).thenReturn(true);

        assertEquals(List.of("banned"), apply(null));
    }

    // The stop of BSQ swaps concerns no other trade
    @Test
    void aBisqV1TradeContinuesWhileBsqSwapsAreStopped() {
        when(filterPolicyService.isBsqSwapDisabled()).thenReturn(true);

        assertEquals(List.of(), apply(null));
    }

    // Also the maker fails the swap while BSQ swaps are stopped
    @Test
    void aBsqSwapFailsWhileBsqSwapsAreStopped() {
        when(filterPolicyService.isBsqSwapDisabled()).thenReturn(true);
        BsqSwapTrade bsqSwapTrade = mock(BsqSwapTrade.class);
        when(bsqSwapTrade.getId()).thenReturn("trade-id");
        when(bsqSwapTrade.getOffer()).thenReturn(mock(Offer.class));
        List<String> results = new ArrayList<>();

        TradeUtil.applyFilter(bsqSwapTrade, filterPolicyService, PEER, null, () -> results.add("complete"),
                errorMessage -> results.add("stopped"));

        assertEquals(List.of("stopped"), results);
    }

    private List<String> apply(PaymentAccountPayload account) {
        Trade trade = mock(Trade.class);
        when(trade.getId()).thenReturn("trade-id");
        when(trade.getOffer()).thenReturn(offer);
        List<String> results = new ArrayList<>();
        TradeUtil.applyFilter(trade, filterPolicyService, PEER, account, () -> {
        }, errorMessage -> results.add("banned"));
        assertTrue(results.size() <= 1);
        return results;
    }
}
