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
import bisq.core.locale.Res;
import bisq.core.offer.TradeKind;
import bisq.core.trade.model.bisq_v1.BuyerTrade;
import bisq.core.trade.model.bisq_v1.Contract;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;

import bisq.network.p2p.NodeAddress;

import java.util.Arrays;
import java.util.Optional;

import javax.annotation.Nullable;

import static com.google.common.base.Preconditions.checkNotNull;

/**
 * Why the node takes no own step of a running trade, see docs/specifications/trade/trade-holds.md.
 */
public enum TradeHold {
    BANNED,
    UPDATE_REQUIRED,
    NOTICE_WAITS;

    public static Optional<TradeHold> find(Trade trade, FilterPolicyService filterPolicyService) {
        return find(trade, filterPolicyService, null);
    }

    public static Optional<TradeHold> find(Trade trade,
                                           FilterPolicyService filterPolicyService,
                                           @Nullable NodeAddress peer) {
        if (trade.isPayoutPublished()) {
            return Optional.empty();
        }
        if (isBanned(trade, filterPolicyService, peer)) {
            return Optional.of(BANNED);
        }
        if (filterPolicyService.requireUpdateToNewVersionForTrading()) {
            return Optional.of(UPDATE_REQUIRED);
        }
        if (filterPolicyService.isNewTradePaused(TradeKind.of(checkNotNull(trade.getOffer())))) {
            return Optional.of(NOTICE_WAITS);
        }
        return Optional.empty();
    }

    /**
     * The result of a mediation is a decision of both traders and the mediator, so a notice which still waits for an
     * answer does not hold it. The payout uses neither the currency nor the payment method, so their bans do not either.
     */
    public static Optional<TradeHold> findForMediatedPayout(Trade trade, FilterPolicyService filterPolicyService) {
        if (trade.isPayoutPublished()) {
            return Optional.empty();
        }
        if (isPeerOrOfferBanned(trade, filterPolicyService, null)) {
            return Optional.of(BANNED);
        }
        return filterPolicyService.requireUpdateToNewVersionForTrading() ?
                Optional.of(UPDATE_REQUIRED) :
                Optional.empty();
    }

    private static boolean isBanned(Trade trade, FilterPolicyService filterPolicyService, @Nullable NodeAddress peer) {
        return isPeerOrOfferBanned(trade, filterPolicyService, peer) ||
                TradeUtil.findBanOfMarket(checkNotNull(trade.getOffer()), filterPolicyService).isPresent();
    }

    private static boolean isPeerOrOfferBanned(Trade trade,
                                               FilterPolicyService filterPolicyService,
                                               @Nullable NodeAddress peer) {
        ProcessModel processModel = trade.getProcessModel();
        // The peer can change its address during the trade, so each address which the node knows counts
        Contract contract = trade.getContract();
        return (peer != null && filterPolicyService.isNodeAddressBanned(peer)) ||
                contract != null && filterPolicyService.isNodeAddressBanned(
                        contract.getPeersNodeAddress(processModel.getPubKeyRing())) ||
                filterPolicyService.isNodeAddressBanned(trade.getTradingPeerNodeAddress()) ||
                TradeUtil.findBanOfPeerOrOffer(trade.getId(),
                        filterPolicyService,
                        processModel.getTempTradingPeerNodeAddress(),
                        processModel.getTradePeer().getPaymentAccountPayload()).isPresent();
    }

    /**
     * A trade without a deposit has no step to show and cannot get to a mediator. With the reason as its error, the
     * user sees why it waits and can move it to the failed trades. An error which the trade has already stays, as the
     * end of the hold does not solve it.
     */
    public static void showAsError(Trade trade) {
        if (trade.getErrorMessage() == null || isHoldError(trade)) {
            trade.getHold().ifPresent(hold -> setError(trade, hold.getDescription(trade)));
        }
    }

    /**
     * The hold which the error shows can have ended, or another reason holds the trade now. Another error stays.
     */
    public static void updateError(Trade trade) {
        if (isHoldError(trade)) {
            setError(trade, trade.getHold().map(hold -> hold.getDescription(trade)).orElse(null));
        }
    }

    private static boolean isHoldError(Trade trade) {
        return Arrays.stream(values()).anyMatch(hold -> hold.getDescription(trade).equals(trade.getErrorMessage()));
    }

    private static void setError(Trade trade, @Nullable String error) {
        trade.setErrorMessage(error);
        trade.getProcessModel().getTradeManager().requestPersistence();
    }

    /**
     * @return the reason, and for a buyer who has not paid yet the request not to pay
     */
    public String getDescription(Trade trade) {
        // Without a deposit, no bitcoin is locked
        String description = this == BANNED && !trade.isDepositPublished() ?
                Res.get("trade.hold.BANNED.noDeposit") :
                Res.get("trade.hold." + name());
        return trade instanceof BuyerTrade && !trade.isFiatSent() ?
                description + " " + Res.get("trade.hold.doNotPay") :
                description;
    }
}
