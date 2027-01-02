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

import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.offer.Offer;
import bisq.core.offer.TradeKind;
import bisq.core.payment.payload.PaymentAccountPayload;
import bisq.core.trade.model.TradeModel;
import bisq.core.trade.model.bisq_v1.Contract;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;

import bisq.network.p2p.NodeAddress;

import bisq.common.crypto.KeyRing;
import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.handlers.ResultHandler;
import bisq.common.util.Tuple2;
import bisq.common.util.Utilities;

import javax.inject.Inject;
import javax.inject.Singleton;

import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

import static bisq.core.locale.CurrencyUtil.getCurrencyPair;
import static bisq.core.locale.CurrencyUtil.isFiatCurrency;
import static bisq.core.util.FormattingUtils.formatDurationAsWords;
import static com.google.common.base.Preconditions.checkNotNull;
import static java.lang.String.format;

/**
 * This class contains trade utility methods.
 */
@Slf4j
@Singleton
public class TradeUtil {

    // TODO change non-state dependent instance methods to static methods.

    private final BtcWalletService btcWalletService;
    private final KeyRing keyRing;

    @Inject
    public TradeUtil(BtcWalletService btcWalletService, KeyRing keyRing) {
        this.btcWalletService = btcWalletService;
        this.keyRing = keyRing;
    }

    /**
     * Returns <MULTI_SIG, TRADE_PAYOUT> if and only if both are AVAILABLE,
     * otherwise null.
     * @param trade the trade being queried for MULTI_SIG, TRADE_PAYOUT addresses
     * @return Tuple2 tuple containing MULTI_SIG, TRADE_PAYOUT addresses for trade
     */
    public Tuple2<String, String> getAvailableAddresses(Trade trade) {
        var addresses = getTradeAddresses(trade);
        if (addresses == null)
            return null;

        if (btcWalletService.getAvailableAddressEntries().stream()
                .noneMatch(e -> Objects.equals(e.getAddressString(), addresses.first)))
            return null;

        if (btcWalletService.getAvailableAddressEntries().stream()
                .noneMatch(e -> Objects.equals(e.getAddressString(), addresses.second)))
            return null;

        return new Tuple2<>(addresses.first, addresses.second);
    }

    /**
     * Returns <MULTI_SIG, TRADE_PAYOUT> addresses as strings if they're known by the
     * wallet.
     * @param trade the trade being queried for MULTI_SIG, TRADE_PAYOUT addresses
     * @return Tuple2 tuple containing MULTI_SIG, TRADE_PAYOUT addresses for trade
     */
    public Tuple2<String, String> getTradeAddresses(Trade trade) {
        var contract = trade.getContract();
        if (contract == null)
            return null;

        // Get multisig address
        var isMyRoleBuyer = contract.isMyRoleBuyer(keyRing.getPubKeyRing());
        var multiSigPubKey = isMyRoleBuyer
                ? contract.getBuyerMultiSigPubKey()
                : contract.getSellerMultiSigPubKey();
        if (multiSigPubKey == null)
            return null;

        var multiSigPubKeyString = Utilities.bytesAsHexString(multiSigPubKey);
        var multiSigAddress = btcWalletService.getAddressEntryListAsImmutableList().stream()
                .filter(e -> e.getKeyPair().getPublicKeyAsHex().equals(multiSigPubKeyString))
                .findAny()
                .orElse(null);
        if (multiSigAddress == null)
            return null;

        // Get payout address
        var payoutAddress = isMyRoleBuyer
                ? contract.getBuyerPayoutAddressString()
                : contract.getSellerPayoutAddressString();
        var payoutAddressEntry = btcWalletService.getAddressEntryListAsImmutableList().stream()
                .filter(e -> Objects.equals(e.getAddressString(), payoutAddress))
                .findAny()
                .orElse(null);
        if (payoutAddressEntry == null)
            return null;

        return new Tuple2<>(multiSigAddress.getAddressString(), payoutAddress);
    }

    public long getRemainingTradeDuration(Trade trade) {
        return trade.getMaxTradePeriodDate() != null
                ? trade.getMaxTradePeriodDate().getTime() - new Date().getTime()
                : getMaxTradePeriod(trade);
    }

    public long getMaxTradePeriod(Trade trade) {
        return trade.getOffer() != null
                ? trade.getOffer().getPaymentMethod().getMaxTradePeriod()
                : 0;
    }

    public double getRemainingTradeDurationAsPercentage(Trade trade) {
        long maxPeriod = getMaxTradePeriod(trade);
        long remaining = getRemainingTradeDuration(trade);
        if (maxPeriod != 0) {
            return 1 - (double) remaining / (double) maxPeriod;
        } else
            return 0;
    }

    public String getRemainingTradeDurationAsWords(Trade trade) {
        return formatDurationAsWords(Math.max(0, getRemainingTradeDuration(trade)));
    }

    @Nullable
    public Date getHalfTradePeriodDate(Trade trade) {
        return trade != null ? trade.getHalfTradePeriodDate() : null;
    }

    public Date getDateForOpenDispute(Trade trade) {
        return new Date(new Date().getTime() + getRemainingTradeDuration(trade));
    }

    public String getMarketDescription(Trade trade) {
        if (trade == null)
            return "";

        checkNotNull(trade.getOffer());
        checkNotNull(trade.getOffer().getCurrencyCode());
        return getCurrencyPair(trade.getOffer().getCurrencyCode());
    }

    /**
     * Returns a string describing a trader's role for a given trade.
     * The role does not depend on the contract, which does not exist before the trade protocol creates it. The
     * offer direction decides the trade type, and the contract takes its isBuyerMakerAndSellerTaker from that type.
     * @param trade Trade
     * @return String describing a trader's role for a given trade
     */
    public String getRole(Trade trade) {
        Offer offer = trade.getOffer();
        if (offer == null)
            throw new IllegalStateException(format("could not get role because no offer was found for trade '%s'",
                    trade.getShortId()));

        return getRole(offer.isBuyOffer(),
                offer.isMyOffer(keyRing),
                offer.getCurrencyCode());
    }

    /**
     * Returns a string describing a trader's role for a given bsq swap.
     * @param trade BsqSwapTrade
     * @return String describing a trader's role for a given bsq swap
     */
    public String getRole(BsqSwapTrade trade) {
        Offer offer = trade.getOffer();
        if (offer == null)
            throw new IllegalStateException(
                    format("could not get role because no offer was found for bsq swap '%s'",
                            trade.getShortId()));

        return getRole(offer.isBuyOffer(),
                offer.isMyOffer(keyRing),
                offer.getCurrencyCode());
    }

    /**
     * Returns a string describing a trader's role.
     *
     * @param isBuyerMakerAndSellerTaker boolean
     * @param isMaker boolean
     * @param currencyCode String
     * @return String describing a trader's role
     */
    public String getRole(boolean isBuyerMakerAndSellerTaker, boolean isMaker, String currencyCode) {
        if (isFiatCurrency(currencyCode)) {
            String baseCurrencyCode = Res.getBaseCurrencyCode();
            if (isBuyerMakerAndSellerTaker)
                return isMaker
                        ? Res.get("formatter.asMaker", baseCurrencyCode, Res.get("shared.buyer"))
                        : Res.get("formatter.asTaker", baseCurrencyCode, Res.get("shared.seller"));
            else
                return isMaker
                        ? Res.get("formatter.asMaker", baseCurrencyCode, Res.get("shared.seller"))
                        : Res.get("formatter.asTaker", baseCurrencyCode, Res.get("shared.buyer"));
        } else {
            if (isBuyerMakerAndSellerTaker)
                return isMaker
                        ? Res.get("formatter.asMaker", currencyCode, Res.get("shared.seller"))
                        : Res.get("formatter.asTaker", currencyCode, Res.get("shared.buyer"));
            else
                return isMaker
                        ? Res.get("formatter.asMaker", currencyCode, Res.get("shared.buyer"))
                        : Res.get("formatter.asTaker", currencyCode, Res.get("shared.seller"));
        }
    }

    public static void applyFilter(TradeModel tradeModel,
                                   FilterPolicyService filterPolicyService,
                                   NodeAddress nodeAddress,
                                   @Nullable PaymentAccountPayload paymentAccountPayload,
                                   ResultHandler complete,
                                   ErrorMessageHandler failed) {
        Offer offer = tradeModel.getOffer();
        if (offer == null) {
            failed.handleErrorMessage("Offer is missing.\n" + "Offer ID=" + tradeModel.getId());
        } else if (tradeModel instanceof BsqSwapTrade && filterPolicyService.isBsqSwapDisabled()) {
            // Also the maker, as each user decides about the stop, see new-trade-stops.md
            failed.handleErrorMessage("BSQ swaps are stopped.");
        } else {
            Optional<String> ban = findBan(tradeModel, offer, filterPolicyService, nodeAddress,
                    paymentAccountPayload);
            ban.ifPresentOrElse(failed::handleErrorMessage, complete::handleResult);
        }
    }

    /**
     * @return the message about the ban which concerns the trade, or empty if there is none
     */
    static Optional<String> findBan(TradeModel tradeModel,
                                    Offer offer,
                                    FilterPolicyService filterPolicyService,
                                    @Nullable NodeAddress peer,
                                    @Nullable PaymentAccountPayload peersPaymentAccountPayload) {
        return findBanOfPeerOrOffer(tradeModel, filterPolicyService, peer, peersPaymentAccountPayload)
                .or(() -> findBanOfMarket(offer, filterPolicyService));
    }

    static Optional<String> findBanOfPeerOrOffer(TradeModel tradeModel,
                                                 FilterPolicyService filterPolicyService,
                                                 @Nullable NodeAddress peer,
                                                 @Nullable PaymentAccountPayload peersPaymentAccountPayload) {
        for (NodeAddress address : getKnownPeerAddresses(tradeModel, peer)) {
            if (filterPolicyService.isNodeAddressBanned(address)) {
                return Optional.of("The other trader uses a node address excluded from trading.\n" +
                        "tradingPeerNodeAddress=" + address);
            }
        }
        if (filterPolicyService.isOfferIdBanned(tradeModel.getId())) {
            return Optional.of("This offer is excluded from trading.\n" + "Offer ID=" + tradeModel.getId());
        } else if (filterPolicyService.arePeersPaymentAccountDataBanned(peersPaymentAccountPayload)) {
            return Optional.of("The other trader uses a payment account excluded from trading.\n" +
                    "paymentAccountPayload=" + peersPaymentAccountPayload.getPaymentDetails());
        }
        return Optional.empty();
    }

    // The node writes the address of the peer into the contract when it creates the contract. Until the contract
    // exists, each address which the node knows counts.
    private static Set<NodeAddress> getKnownPeerAddresses(TradeModel tradeModel, @Nullable NodeAddress peer) {
        if (tradeModel instanceof Trade trade) {
            Optional<NodeAddress> contractPeer = findPeerAddressOfContract(trade);
            if (contractPeer.isPresent()) {
                return Set.of(contractPeer.get());
            }
        }
        Set<NodeAddress> addresses = new LinkedHashSet<>();
        if (peer != null) {
            addresses.add(peer);
        }
        if (tradeModel.getTradingPeerNodeAddress() != null) {
            addresses.add(tradeModel.getTradingPeerNodeAddress());
        }
        if (tradeModel instanceof Trade trade) {
            ProcessModel processModel = trade.getProcessModel();
            if (processModel != null && processModel.getTempTradingPeerNodeAddress() != null) {
                addresses.add(processModel.getTempTradingPeerNodeAddress());
            }
        } else if (tradeModel instanceof BsqSwapTrade bsqSwapTrade &&
                bsqSwapTrade.getBsqSwapProtocolModel() != null &&
                bsqSwapTrade.getBsqSwapProtocolModel().getTempTradingPeerNodeAddress() != null) {
            addresses.add(bsqSwapTrade.getBsqSwapProtocolModel().getTempTradingPeerNodeAddress());
        }
        return addresses;
    }

    private static Optional<NodeAddress> findPeerAddressOfContract(Trade trade) {
        ProcessModel processModel = trade.getProcessModel();
        Contract contract = trade.getContract();
        return contract != null && processModel != null ?
                Optional.ofNullable(contract.getPeersNodeAddress(processModel.getPubKeyRing())) :
                Optional.empty();
    }

    static Optional<String> findBanOfMarket(Offer offer, FilterPolicyService filterPolicyService) {
        if (filterPolicyService.isCurrencyBanned(offer.getCurrencyCode())) {
            return Optional.of("This currency is excluded from trading.\n" +
                    "Currency code=" + offer.getCurrencyCode());
        } else if (filterPolicyService.isPaymentMethodBanned(offer.getPaymentMethod())) {
            return Optional.of("This payment method is excluded from trading.\n" +
                    "Payment method=" + offer.getPaymentMethod().getId());
        }
        return Optional.empty();
    }

    public static void enforceFilterVersion(FilterPolicyService filterPolicyService,
                                            Offer offer,
                                            ResultHandler complete,
                                            ErrorMessageHandler failed) {
        if (filterPolicyService.isTradingDisabledOnAllVersions()) {
            failed.handleErrorMessage("Trading is currently stopped on all versions of Bisq, following a Security Advisory.");
        } else if (filterPolicyService.isTradingDisabled()) {
            failed.handleErrorMessage("Your version of Bisq is not compatible for trading anymore. " +
                    "Please update to the latest Bisq version at https://bisq.network/downloads.");
        } else if (filterPolicyService.isNewTradePaused(TradeKind.of(offer))) {
            failed.handleErrorMessage("New trades are paused until you respond to the pending Security Advisories.");
        } else {
            complete.handleResult();
        }
    }
}
