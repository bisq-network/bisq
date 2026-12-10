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

import bisq.core.btc.wallet.Restrictions;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferRestrictions;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.TradeModel;
import bisq.core.trade.model.bisq_v1.BuyerAsMakerTrade;
import bisq.core.trade.model.bisq_v1.BuyerAsTakerTrade;
import bisq.core.trade.model.bisq_v1.SellerAsMakerTrade;
import bisq.core.trade.model.bisq_v1.SellerAsTakerTrade;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;

import bisq.common.taskrunner.TaskRunner;

import org.bitcoinj.core.Coin;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// The deposit bounds of docs/specifications/offer/security-deposit-bounds.md in the trade protocol
class CheckRestrictionsTest {
    private static final Coin OFFER_AMOUNT = Coin.valueOf(10_000_000);
    private static final Coin MIN_SECURITY_DEPOSIT = Restrictions.getMinBuyerSecurityDepositAsCoin();
    private static final Coin MAX_SECURITY_DEPOSIT = OfferRestrictions.getMaxSecurityDeposit(OFFER_AMOUNT);
    private static final Coin ABOVE_MAX = MAX_SECURITY_DEPOSIT.add(Coin.SATOSHI);
    private static final String ERROR = "Security deposit of the offer is above the max. security deposit";

    private final AtomicBoolean completed = new AtomicBoolean();
    private final AtomicReference<String> errorMessage = new AtomicReference<>();

    @Test
    void bothRolesAcceptDepositsAtTheMaximum() {
        run(mock(BuyerAsTakerTrade.class), MAX_SECURITY_DEPOSIT, MAX_SECURITY_DEPOSIT);
        assertTrue(completed.get());

        completed.set(false);
        run(mock(SellerAsMakerTrade.class), MAX_SECURITY_DEPOSIT, MAX_SECURITY_DEPOSIT);
        assertTrue(completed.get());
        assertNull(errorMessage.get());
    }

    @Test
    void theBuyerAsTakerRefusesABuyerDepositAboveTheMaximum() {
        Trade trade = mock(BuyerAsTakerTrade.class);

        run(trade, ABOVE_MAX, MAX_SECURITY_DEPOSIT);

        assertFalse(completed.get());
        assertNotNull(errorMessage.get());
        verify(trade).setErrorMessage(contains(ERROR));
    }

    @Test
    void theSellerAsTakerRefusesASellerDepositAboveTheMaximum() {
        Trade trade = mock(SellerAsTakerTrade.class);

        run(trade, MAX_SECURITY_DEPOSIT, ABOVE_MAX);

        assertFalse(completed.get());
        verify(trade).setErrorMessage(contains(ERROR));
    }

    // The deposit which the other side pays is bounded as well: an offer outside of the bounds does not come from
    // the node of a maker
    @Test
    void theTakerRefusesAnExcessiveDepositOfTheMaker() {
        Trade trade = mock(BuyerAsTakerTrade.class);

        run(trade, MAX_SECURITY_DEPOSIT, ABOVE_MAX);

        assertFalse(completed.get());
        verify(trade).setErrorMessage(contains(ERROR));
    }

    // The node of a maker does not create such an offer. An offer of an early version or of a modified node does not
    // start a trade at the maker either, for example with a taker of an earlier version which does not check it.
    @Test
    void theBuyerAsMakerRefusesADepositAboveTheMaximum() {
        Trade trade = mock(BuyerAsMakerTrade.class);

        run(trade, ABOVE_MAX, MAX_SECURITY_DEPOSIT);

        assertFalse(completed.get());
        verify(trade).setErrorMessage(contains(ERROR));
    }

    @Test
    void theSellerAsMakerRefusesADepositAboveTheMaximum() {
        Trade trade = mock(SellerAsMakerTrade.class);

        run(trade, MAX_SECURITY_DEPOSIT, ABOVE_MAX);

        assertFalse(completed.get());
        verify(trade).setErrorMessage(contains(ERROR));
    }

    @Test
    void theMinimumStillAppliesToBothSides() {
        Coin belowMin = MIN_SECURITY_DEPOSIT.subtract(Coin.SATOSHI);

        run(mock(BuyerAsMakerTrade.class), belowMin, MAX_SECURITY_DEPOSIT);
        assertFalse(completed.get());
        assertNotNull(errorMessage.getAndSet(null));

        run(mock(SellerAsTakerTrade.class), MAX_SECURITY_DEPOSIT, belowMin);
        assertFalse(completed.get());
        assertNotNull(errorMessage.get());
    }

    private void run(Trade trade, Coin buyerSecurityDeposit, Coin sellerSecurityDeposit) {
        ProcessModel processModel = mock(ProcessModel.class);
        when(processModel.getTradeManager()).thenReturn(mock(TradeManager.class));
        Offer offer = mock(Offer.class);
        when(offer.getAmount()).thenReturn(OFFER_AMOUNT);
        when(offer.getBuyerSecurityDeposit()).thenReturn(buyerSecurityDeposit);
        when(offer.getSellerSecurityDeposit()).thenReturn(sellerSecurityDeposit);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getOffer()).thenReturn(offer);
        // The minimum relative to the trade amount is met by every deposit of the tests
        when(trade.getAmount()).thenReturn(Restrictions.getMinTradeAmount());
        @SuppressWarnings("unchecked")
        TaskRunner<TradeModel> taskRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                () -> completed.set(true),
                errorMessage::set);

        taskRunner.addTasks(CheckRestrictions.class);
        taskRunner.run();
    }
}
