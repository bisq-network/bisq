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
import bisq.core.filter.TradeFunds;
import bisq.core.offer.Offer;
import bisq.core.payment.payload.PaymentAccountPayload;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;

import bisq.network.p2p.NodeAddress;

import bisq.common.crypto.Encryption;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.Sig;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class TradeUtilApplyFilterTest {
    private static final NodeAddress PEER = new NodeAddress("peer.onion:9999");
    private static final Trade.State LOCKED = Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN;
    private static final Trade.State NOT_LOCKED = Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX;
    // A new state needs a decision here. The buyer of a fiat offer receives the deposit before it is published.
    private static final Set<Trade.State> STATES_WITHOUT_LOCKED_FUNDS = EnumSet.of(Trade.State.PREPARATION,
            Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX,
            Trade.State.MAKER_SENT_PUBLISH_DEPOSIT_TX_REQUEST,
            Trade.State.MAKER_SAW_ARRIVED_PUBLISH_DEPOSIT_TX_REQUEST,
            Trade.State.MAKER_STORED_IN_MAILBOX_PUBLISH_DEPOSIT_TX_REQUEST,
            Trade.State.MAKER_SEND_FAILED_PUBLISH_DEPOSIT_TX_REQUEST,
            Trade.State.TAKER_RECEIVED_PUBLISH_DEPOSIT_TX_REQUEST,
            Trade.State.BUYER_RECEIVED_DEPOSIT_TX_PUBLISHED_MSG);

    private final FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);

    // The bans which count for a trade depend on whether its funds are locked, see notice-effects.md
    @Test
    void aTradeWithAPublishedDepositAsksForTheBansOfLockedFunds() {
        when(filterPolicyService.isNodeAddressBanned(PEER, TradeFunds.LOCKED)).thenReturn(true);

        assertEquals(List.of("banned"), apply(trade(LOCKED)));
        assertEquals(List.of(), apply(trade(NOT_LOCKED)));
    }

    @Test
    void aTradeWithoutAPublishedDepositAsksForAllBans() {
        when(filterPolicyService.isNodeAddressBanned(PEER, TradeFunds.NOT_LOCKED)).thenReturn(true);

        assertEquals(List.of("banned"), apply(trade(NOT_LOCKED)));
        assertEquals(List.of(), apply(trade(LOCKED)));
    }

    @Test
    void theOfferAndTheAccountAreAskedForWithTheStateOfTheFunds() {
        PaymentAccountPayload account = mock(PaymentAccountPayload.class);
        when(filterPolicyService.isOfferIdBanned("trade-id", TradeFunds.LOCKED)).thenReturn(true);

        assertEquals(List.of("banned"), apply(trade(LOCKED), account));
        assertEquals(List.of(), apply(trade(NOT_LOCKED), account));

        when(filterPolicyService.isOfferIdBanned("trade-id", TradeFunds.LOCKED)).thenReturn(false);
        when(filterPolicyService.arePeersPaymentAccountDataBanned(account, TradeFunds.LOCKED)).thenReturn(true);

        assertEquals(List.of("banned"), apply(trade(LOCKED), account));
        assertEquals(List.of(), apply(trade(NOT_LOCKED), account));
    }

    // The node counts the deposit once it is published or its own broadcast has started, not by the phase
    @Test
    void theFundsAreLockedOnceTheDepositIsPublishedOrTheNodeHasStartedToBroadcastIt() {
        Trade.State received = Trade.State.BUYER_RECEIVED_DEPOSIT_TX_PUBLISHED_MSG;
        for (Trade.State state : Trade.State.values()) {
            assertEquals(!STATES_WITHOUT_LOCKED_FUNDS.contains(state),
                    TradeUtil.areFundsLocked(state, false, true), state.name());
            assertEquals(!STATES_WITHOUT_LOCKED_FUNDS.contains(state) || state == received,
                    TradeUtil.areFundsLocked(state, false, false), state.name());
            assertTrue(TradeUtil.areFundsLocked(state, true, true), state.name());
            assertTrue(TradeUtil.areFundsLocked(state, true, false), state.name());
        }
    }

    // The seller of a fiat offer publishes the deposit only after the buyer has checked the seller's account
    @Test
    void theBuyerOfAFiatOfferChecksTheAccountOfTheSellerWithAllBansBeforeTheDeposit() {
        PaymentAccountPayload account = mock(PaymentAccountPayload.class);
        when(filterPolicyService.arePeersPaymentAccountDataBanned(account, TradeFunds.NOT_LOCKED)).thenReturn(true);

        assertEquals(List.of("banned"),
                apply(trade(Trade.State.BUYER_RECEIVED_DEPOSIT_TX_PUBLISHED_MSG, false, true), account));
        assertEquals(List.of(), apply(trade(Trade.State.BUYER_SAW_DEPOSIT_TX_IN_NETWORK, false, true), account));
    }

    // The seller of another offer publishes the deposit when it sends it to the buyer
    @Test
    void theBuyerOfAnotherOfferCountsTheFundsAsLockedFromTheDepositOfTheSeller() {
        PaymentAccountPayload account = mock(PaymentAccountPayload.class);
        when(filterPolicyService.arePeersPaymentAccountDataBanned(account, TradeFunds.NOT_LOCKED)).thenReturn(true);

        assertEquals(List.of(), apply(trade(Trade.State.BUYER_RECEIVED_DEPOSIT_TX_PUBLISHED_MSG, false, false), account));
        assertEquals(List.of("banned"), apply(trade(NOT_LOCKED, false, false), account));
    }

    // The seller enters the phase of a published deposit only when its broadcast has ended
    @Test
    void theSellerCountsTheFundsAsLockedFromTheStartOfItsBroadcast() {
        when(filterPolicyService.isNodeAddressBanned(PEER, TradeFunds.NOT_LOCKED)).thenReturn(true);

        assertEquals(List.of(), apply(trade(NOT_LOCKED, true)));
        assertEquals(List.of("banned"), apply(trade(NOT_LOCKED, false)));
    }

    // The seller sets the flag on the process model of the trade when its broadcast starts, and clears it at the end
    @Test
    void theSellerCountsItsOwnBroadcastFromTheFlagOfItsProcessModel() {
        when(filterPolicyService.isNodeAddressBanned(PEER, TradeFunds.NOT_LOCKED)).thenReturn(true);
        ProcessModel processModel = new ProcessModel("offer-id", "account-id",
                new PubKeyRing(Sig.generateKeyPair().getPublic(), Encryption.generateKeyPair().getPublic()));
        Trade trade = trade(NOT_LOCKED);
        when(trade.getProcessModel()).thenReturn(processModel);

        assertEquals(List.of("banned"), apply(trade));
        assertTrue(processModel.tryStartDepositTxBroadcast());
        assertEquals(List.of(), apply(trade));
        processModel.finishDepositTxBroadcast();
        assertEquals(List.of("banned"), apply(trade));
    }

    // A release can end the support of a currency or payment method while a trade waits for the mediated payout
    @Test
    void theBanOfACurrencyOrPaymentMethodStopsEachStepExceptTheMediatedPayout() {
        Trade trade = trade(LOCKED);
        when(filterPolicyService.isCurrencyBanned("EUR")).thenReturn(true);
        when(trade.getOffer().getCurrencyCode()).thenReturn("EUR");

        assertEquals(List.of("banned"), apply(trade));
        assertEquals(List.of(), apply(trade, TradeFunds.RELEASED_BY_MEDIATOR, null));

        when(trade.getOffer().getCurrencyCode()).thenReturn("USD");
        when(trade.getOffer().getPaymentMethod()).thenReturn(PaymentMethod.SEPA);
        when(filterPolicyService.isPaymentMethodBanned(PaymentMethod.SEPA)).thenReturn(true);

        assertEquals(List.of("banned"), apply(trade));
        assertEquals(List.of(), apply(trade, TradeFunds.RELEASED_BY_MEDIATOR, null));
    }

    // The stop of BSQ swaps concerns no other trade
    @Test
    void aBisqV1TradeContinuesWhileBsqSwapsAreStopped() {
        when(filterPolicyService.isBsqSwapDisabled()).thenReturn(true);

        assertEquals(List.of(), apply(trade(NOT_LOCKED)));
    }

    private Trade trade(Trade.State state) {
        return trade(state, false);
    }

    private Trade trade(Trade.State state, boolean depositTxBroadcastPending) {
        return trade(state, depositTxBroadcastPending, true);
    }

    // The state, the phase and whether the deposit is published agree as in a real trade
    private Trade trade(Trade.State state, boolean depositTxBroadcastPending, boolean fiatOffer) {
        ProcessModel processModel = mock(ProcessModel.class);
        when(processModel.isDepositTxBroadcastPending()).thenReturn(depositTxBroadcastPending);
        Offer offer = mock(Offer.class);
        when(offer.isFiatOffer()).thenReturn(fiatOffer);
        Trade trade = mock(Trade.class);
        when(trade.getId()).thenReturn("trade-id");
        when(trade.getOffer()).thenReturn(offer);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getTradeState()).thenReturn(state);
        when(trade.getTradePhase()).thenReturn(state.getTradePhase());
        when(trade.isDepositPublished())
                .thenReturn(state.getTradePhase().ordinal() >= Trade.Phase.DEPOSIT_PUBLISHED.ordinal());
        return trade;
    }

    private List<String> apply(Trade trade) {
        return apply(trade, null);
    }

    private List<String> apply(Trade trade, PaymentAccountPayload account) {
        return apply(trade, TradeUtil.getTradeFunds(trade), account);
    }

    private List<String> apply(Trade trade, TradeFunds tradeFunds, PaymentAccountPayload account) {
        List<String> results = new ArrayList<>();
        TradeUtil.applyFilter(trade, tradeFunds, filterPolicyService, PEER, account, () -> {
        }, errorMessage -> results.add("banned"));
        assertTrue(results.size() <= 1);
        return results;
    }
}
