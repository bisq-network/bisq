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
import bisq.core.offer.Offer;
import bisq.core.trade.TradeManager;
import bisq.core.user.User;

import bisq.network.p2p.P2PService;

import javax.inject.Inject;
import javax.inject.Singleton;

import static java.lang.String.format;

/**
 * What must hold before the API starts to take an offer, apart from the arguments of the request. The desktop
 * checks the same before the user can take an offer, in the offer book and in the take offer screens. See
 * docs/specifications/offer/take-offer-preconditions.md.
 */
@Singleton
class TakeOfferPreconditions {
    private final P2PService p2PService;
    private final BtcWalletService btcWalletService;
    private final DaoFacade daoFacade;
    private final User user;
    private final TradeManager tradeManager;

    @Inject
    public TakeOfferPreconditions(P2PService p2PService,
                                  BtcWalletService btcWalletService,
                                  DaoFacade daoFacade,
                                  User user,
                                  TradeManager tradeManager) {
        this.p2PService = p2PService;
        this.btcWalletService = btcWalletService;
        this.daoFacade = daoFacade;
        this.user = user;
        this.tradeManager = tradeManager;
    }

    // Throws a RuntimeException which names the reason. The checks change nothing.
    void verify(Offer offer) {
        verifyNodeIsReady(offer);

        if (tradeManager.isUnconfirmedTransactionsLimitHit())
            throw new NotAvailableException("wallet has too many unconfirmed transactions, try again later");

        if (tradeManager.wasOfferAlreadyUsedInTrade(offer.getId()))
            throw new FailedPreconditionException(
                    format("offer with id '%s' was already used in a trade", offer.getId()));

        verifyOfferHasPrice(offer);
    }

    // An offer with a price relative to the market price has no price without a recent market price
    static void verifyOfferHasPrice(Offer offer) {
        if (offer.getPrice() == null)
            throw new NotAvailableException(
                    format("no market price is available for offer with id '%s'", offer.getId()));
    }

    private void verifyNodeIsReady(Offer offer) {
        if (!p2PService.isBootstrapped() || p2PService.getNumConnectedPeers().get() == 0)
            throw new NotAvailableException("node is not connected to the bisq network");

        if (!btcWalletService.isChainHeightSyncedWithinTolerance())
            throw new NotAvailableException("block height of the wallet is not in sync with the bitcoin network");

        // The trade protocols do not continue a trade without it
        if (!daoFacade.isDaoStateReadyAndInSync())
            throw new NotAvailableException("dao state is not ready or not in sync");

        // A BSQ swap has no dispute
        if (!offer.isBsqSwapOffer()) {
            if (!user.hasAcceptedRefundAgents())
                throw new NotAvailableException("no refund agent is available");

            if (!user.hasAcceptedMediators())
                throw new NotAvailableException("no mediator is available");
        }
    }
}
