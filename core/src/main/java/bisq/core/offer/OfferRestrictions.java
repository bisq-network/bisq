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

import bisq.core.btc.wallet.Restrictions;
import bisq.core.offer.bisq_v1.OfferPayloadExtraDataMap;
import bisq.core.util.coin.CoinUtil;

import bisq.common.app.Capabilities;
import bisq.common.app.Capability;
import bisq.common.config.Config;

import org.bitcoinj.core.Coin;

import static bisq.core.offer.bisq_v1.OfferPayloadExtraDataMap.Keys.*;

public class OfferRestrictions {
    // Traders without a Tor v3 node address cannot take offers and their offers are invisible. Regtest uses
    // localhost addresses.
    public static boolean requiresNodeAddressUpdate() {
        return !Config.baseCurrencyNetwork().isRegtest();
    }

    public static final Coin TOLERATED_SMALL_TRADE_AMOUNT = Coin.parseCoin("0.002");

    // The minimum security deposit was higher in earlier versions, at most 0.006 BTC (v1.2.5 until v1.6.0). An offer
    // keeps the deposits of the version which created it, so such offers can still be open.
    private static final Coin HIGHEST_HISTORIC_MIN_SECURITY_DEPOSIT = Coin.parseCoin("0.006");

    // No unmodified node since v0.9.5 creates an offer of that amount with a higher security deposit
    public static Coin getMaxSecurityDeposit(Coin offerAmount) {
        Coin maxPercentOfAmount = CoinUtil.getPercentOfAmountAsCoin(
                Restrictions.getMaxBuyerSecurityDepositAsPercent(), offerAmount);
        return maxPercentOfAmount.isGreaterThan(HIGHEST_HISTORIC_MIN_SECURITY_DEPOSIT) ?
                maxPercentOfAmount :
                HIGHEST_HISTORIC_MIN_SECURITY_DEPOSIT;
    }

    // The maker chooses both deposits. The taker pays one of them and refuses an offer which asks for more than the
    // node of a maker sets. The node of the maker refuses a trade of such an offer as well, see
    // docs/specifications/offer/security-deposit-bounds.md.
    public static boolean hasExcessiveSecurityDeposit(Offer offer) {
        // A BSQ swap has no security deposits
        if (offer.isBsqSwapOffer()) {
            return false;
        }
        Coin maxSecurityDeposit = getMaxSecurityDeposit(offer.getAmount());
        return offer.getBuyerSecurityDeposit().isGreaterThan(maxSecurityDeposit) ||
                offer.getSellerSecurityDeposit().isGreaterThan(maxSecurityDeposit);
    }

    static boolean hasOfferMandatoryCapability(Offer offer, Capability mandatoryCapability) {
        OfferPayloadExtraDataMap extraDataMap = offer.getOfferPayloadExtraDataMap();
        if (extraDataMap != null && extraDataMap.containsKey(CAPABILITIES)) {
            String commaSeparatedOrdinals = extraDataMap.get(CAPABILITIES);
            Capabilities capabilities = Capabilities.fromStringList(commaSeparatedOrdinals);
            return Capabilities.hasMandatoryCapability(capabilities, mandatoryCapability);
        }
        return false;
    }
}
