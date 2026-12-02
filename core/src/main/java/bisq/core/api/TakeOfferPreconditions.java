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
import bisq.core.offer.Offer;
import bisq.core.trade.TradeManager;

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
    private final TradeManager tradeManager;

    @Inject
    public TakeOfferPreconditions(TradeManager tradeManager) {
        this.tradeManager = tradeManager;
    }

    // Throws a RuntimeException which names the reason. The checks change nothing.
    void verify(Offer offer) {
        if (tradeManager.isUnconfirmedTransactionsLimitHit())
            throw new NotAvailableException("wallet has too many unconfirmed transactions, try again later");

        if (tradeManager.wasOfferAlreadyUsedInTrade(offer.getId()))
            throw new FailedPreconditionException(
                    format("offer with id '%s' was already used in a trade", offer.getId()));

        // An offer with a price relative to the market price has no price without a recent market price
        if (offer.getPrice() == null)
            throw new NotAvailableException(
                    format("no market price is available for offer with id '%s'", offer.getId()));
    }
}
