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
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.dao.DaoFacade;
import bisq.core.monetary.Price;
import bisq.core.offer.Offer;
import bisq.core.trade.TradeManager;
import bisq.core.user.User;

import bisq.network.p2p.P2PService;

import javafx.beans.property.SimpleIntegerProperty;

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

    private P2PService p2PService;
    private SimpleIntegerProperty numConnectedPeers;
    private BtcWalletService btcWalletService;
    private DaoFacade daoFacade;
    private User user;
    private TradeManager tradeManager;
    private Offer offer;
    private TakeOfferPreconditions preconditions;

    @BeforeEach
    void setUp() {
        p2PService = mock(P2PService.class);
        numConnectedPeers = new SimpleIntegerProperty(1);
        when(p2PService.isBootstrapped()).thenReturn(true);
        when(p2PService.getNumConnectedPeers()).thenReturn(numConnectedPeers);
        btcWalletService = mock(BtcWalletService.class);
        when(btcWalletService.isChainHeightSyncedWithinTolerance()).thenReturn(true);
        daoFacade = mock(DaoFacade.class);
        when(daoFacade.isDaoStateReadyAndInSync()).thenReturn(true);
        user = mock(User.class);
        when(user.hasAcceptedRefundAgents()).thenReturn(true);
        when(user.hasAcceptedMediators()).thenReturn(true);
        tradeManager = mock(TradeManager.class);
        offer = mock(Offer.class);
        when(offer.getId()).thenReturn(OFFER_ID);
        when(offer.getPrice()).thenReturn(Price.valueOf("EUR", 500_000_000));
        preconditions = new TakeOfferPreconditions(p2PService, btcWalletService, daoFacade, user, tradeManager);
    }

    @Test
    void anOfferIsTakenIfNothingStandsAgainstIt() {
        assertDoesNotThrow(() -> preconditions.verify(offer));
    }

    @Test
    void noTakeBeforeTheNodeIsBootstrapped() {
        when(p2PService.isBootstrapped()).thenReturn(false);

        assertNotAvailable("node is not connected to the bisq network");
    }

    @Test
    void noTakeWithoutAPeer() {
        numConnectedPeers.set(0);

        assertNotAvailable("node is not connected to the bisq network");
    }

    @Test
    void noTakeWhileTheBlockHeightOfTheWalletIsNotInSync() {
        when(btcWalletService.isChainHeightSyncedWithinTolerance()).thenReturn(false);

        assertNotAvailable("block height of the wallet is not in sync with the bitcoin network");
    }

    @Test
    void noTakeWhileTheDaoStateIsNotInSync() {
        when(daoFacade.isDaoStateReadyAndInSync()).thenReturn(false);

        assertNotAvailable("dao state is not ready or not in sync");
    }

    @Test
    void noTakeOfABisqV1OfferWithoutARefundAgent() {
        when(user.hasAcceptedRefundAgents()).thenReturn(false);

        assertNotAvailable("no refund agent is available");
    }

    @Test
    void noTakeOfABisqV1OfferWithoutAMediator() {
        when(user.hasAcceptedMediators()).thenReturn(false);

        assertNotAvailable("no mediator is available");
    }

    // A BSQ swap has no dispute
    @Test
    void aBsqSwapOfferIsTakenWithoutMediatorAndRefundAgent() {
        when(offer.isBsqSwapOffer()).thenReturn(true);
        when(user.hasAcceptedRefundAgents()).thenReturn(false);
        when(user.hasAcceptedMediators()).thenReturn(false);

        assertDoesNotThrow(() -> preconditions.verify(offer));
    }

    // The other conditions hold for a BSQ swap as well
    @Test
    void noTakeOfABsqSwapOfferWhileTheDaoStateIsNotInSync() {
        when(offer.isBsqSwapOffer()).thenReturn(true);
        when(daoFacade.isDaoStateReadyAndInSync()).thenReturn(false);

        assertNotAvailable("dao state is not ready or not in sync");
    }

    @Test
    void noTakeWhileTheWalletHasTooManyUnconfirmedTransactions() {
        when(tradeManager.isUnconfirmedTransactionsLimitHit()).thenReturn(true);

        assertNotAvailable("wallet has too many unconfirmed transactions, try again later");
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

        assertNotAvailable("no market price is available for offer with id 'offerId'");
    }

    // The maker chooses the ID of an offer
    @Test
    void aRefusalNamesAnOfferIdWithAFormatSpecifierAsItIs() {
        when(offer.getId()).thenReturn("a%sb%n");
        when(tradeManager.wasOfferAlreadyUsedInTrade("a%sb%n")).thenReturn(true);

        FailedPreconditionException exception = assertThrows(FailedPreconditionException.class,
                () -> preconditions.verify(offer));

        assertEquals("offer with id 'a%sb%n' was already used in a trade", exception.getMessage());
    }

    private void assertNotAvailable(String expectedMessage) {
        NotAvailableException exception = assertThrows(NotAvailableException.class,
                () -> preconditions.verify(offer));

        assertEquals(expectedMessage, exception.getMessage());
    }
}
