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

package bisq.core.api;

import bisq.core.api.exception.FailedPreconditionException;
import bisq.core.api.exception.NotAvailableException;
import bisq.core.monetary.Price;
import bisq.core.offer.Offer;
import bisq.core.trade.TradeManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// See docs/specifications/offer/take-offer-preconditions.md
class TakeOfferPreconditionsTest {
    private static final String OFFER_ID = "offerId";

    private TradeManager tradeManager;
    private Offer offer;
    private TakeOfferPreconditions preconditions;

    @BeforeEach
    void setUp() {
        tradeManager = mock(TradeManager.class);
        offer = mock(Offer.class);
        when(offer.getId()).thenReturn(OFFER_ID);
        when(offer.getPrice()).thenReturn(Price.valueOf("EUR", 500_000_000));
        preconditions = new TakeOfferPreconditions(tradeManager);
    }

    @Test
    void anOfferIsTakenIfNothingStandsAgainstIt() {
        assertDoesNotThrow(() -> preconditions.verify(offer));
    }

    @Test
    void noTakeWhileTheWalletHasTooManyUnconfirmedTransactions() {
        when(tradeManager.isUnconfirmedTransactionsLimitHit()).thenReturn(true);

        NotAvailableException exception = assertThrows(NotAvailableException.class,
                () -> preconditions.verify(offer));

        assertEquals("wallet has too many unconfirmed transactions, try again later", exception.getMessage());
    }

    @Test
    void anOfferWhichWasUsedInATradeIsNotTakenAgain() {
        when(tradeManager.wasOfferAlreadyUsedInTrade(OFFER_ID)).thenReturn(true);

        FailedPreconditionException exception = assertThrows(FailedPreconditionException.class,
                () -> preconditions.verify(offer));

        assertEquals("offer with id 'offerId' was already used in a trade", exception.getMessage());
    }

    // The price of an offer with a price relative to the market price is not known without the market price
    @Test
    void anOfferWithoutAPriceIsNotTaken() {
        when(offer.getPrice()).thenReturn(null);

        NotAvailableException exception = assertThrows(NotAvailableException.class,
                () -> preconditions.verify(offer));

        assertEquals("no market price is available for offer with id 'offerId'", exception.getMessage());
    }
}
