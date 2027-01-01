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

package bisq.core.offer;

import bisq.core.offer.bsq_swap.BsqSwapOfferPayload;

/**
 * Tells the trades apart which a security advisory can stop or pause on its own. Every trade is of exactly one kind.
 */
public enum TradeKind {
    BSQ_SWAP,
    XMR,
    OTHER;

    private static final String XMR_CODE = "XMR";

    public static TradeKind of(Offer offer) {
        return offer.isBsqSwapOffer() ? BSQ_SWAP : of(false, offer.getCurrencyCode());
    }

    public static TradeKind of(OfferPayloadBase offerPayload) {
        return of(offerPayload instanceof BsqSwapOfferPayload, offerPayload.getCurrencyCode());
    }

    public static TradeKind of(boolean isBsqSwap, String currencyCode) {
        return isBsqSwap ? BSQ_SWAP : XMR_CODE.equals(currencyCode) ? XMR : OTHER;
    }
}
