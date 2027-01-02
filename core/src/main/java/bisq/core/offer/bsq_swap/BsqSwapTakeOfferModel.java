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

package bisq.core.offer.bsq_swap;

import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.Restrictions;
import bisq.core.dao.DaoFacade;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.monetary.Price;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferUtil;
import bisq.core.offer.TradeKind;
import bisq.core.provider.fee.FeeService;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.TradeResultHandler;
import bisq.core.trade.bsq_swap.BsqSwapCalculation;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;

import bisq.common.handlers.ErrorMessageHandler;

import org.bitcoinj.core.Coin;

import com.google.inject.Inject;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import static java.lang.String.format;

@Slf4j
public class BsqSwapTakeOfferModel extends BsqSwapOfferModel {
    private final TradeManager tradeManager;
    private final FilterPolicyService filterPolicyService;
    @Getter
    private Offer offer;


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    public BsqSwapTakeOfferModel(OfferUtil offerUtil,
                                 BtcWalletService btcWalletService,
                                 BsqWalletService bsqWalletService,
                                 DaoFacade daoFacade,
                                 FeeService feeService,
                                 TradeManager tradeManager,
                                 FilterPolicyService filterPolicyService) {
        super(offerUtil, btcWalletService, bsqWalletService, daoFacade, feeService);
        this.tradeManager = tradeManager;
        this.filterPolicyService = filterPolicyService;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // API
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void initWithData(Offer offer) {
        super.init(offer.getDirection(), false, offer);

        this.offer = offer;
        offer.resetState();
    }

    public void doActivate() {
        super.doActivate();
        tradeManager.checkOfferAvailability(offer,
                false,
                () -> {
                },
                log::error);
    }

    public void doDeactivate() {
        super.doDeactivate();

        if (offer != null) {
            offer.cancelAvailabilityRequest();
        }
    }

    public void applyAmount(Coin amount) {
        setBtcAmount(Coin.valueOf(Math.min(amount.value, getMaxTradeLimit())));
        calculateVolume();
        calculateInputAndPayout();
    }

    // The price and the amount must give a positive BSQ amount and payouts above dust for both peers. Checked before
    // the funds, as the funds needed for an invalid amount mean nothing. The buyer's payout is estimated with the
    // smallest buyer tx: one BSQ input and no change.
    public void verifySwapAmounts() {
        Price offerPrice = getPrice().get();
        if (offerPrice == null || !offerPrice.isPositive()) {
            throw new IllegalArgumentException(
                    format("offer with id '%s' has a non-positive price", offer.getId()));
        }
        Coin btcTradeAmount = getBtcAmount().get();
        Coin bsqTradeAmount = getBsqAmount().get();
        if (btcTradeAmount == null || !btcTradeAmount.isPositive()
                || bsqTradeAmount == null || !bsqTradeAmount.isPositive()) {
            throw new IllegalArgumentException(
                    format("intended trade amount %s results in an invalid bsq trade amount",
                            btcTradeAmount != null ? btcTradeAmount.toPlainString() : "0"));
        }
        long sellersTradeFee = (isBuyer() ? getMakerFee() : getTakerFee()).getValue();
        Coin sellersBsqPayout = BsqSwapCalculation.getSellersBsqPayoutValue(bsqTradeAmount.getValue(), sellersTradeFee);
        if (!Restrictions.isAboveDust(sellersBsqPayout)) {
            throw new IllegalArgumentException(
                    format("intended trade amount %s results in a seller bsq payout below the minimum non-dust amount",
                            btcTradeAmount.toPlainString()));
        }
        long buyersTradeFee = (isBuyer() ? getTakerFee() : getMakerFee()).getValue();
        Coin maxBuyersBtcPayout = BsqSwapCalculation.getBuyersBtcPayoutValue(btcTradeAmount.getValue(),
                getTxFeePerVbyte(),
                BsqSwapCalculation.MIN_SELLERS_TX_SIZE,
                buyersTradeFee);
        if (!Restrictions.isAboveDust(maxBuyersBtcPayout)) {
            throw new IllegalArgumentException(
                    format("intended trade amount %s results in a buyer btc payout below the minimum non-dust amount",
                            btcTradeAmount.toPlainString()));
        }
    }

    // The payout with the inputs which the wallet selects. A buyer with many small BSQ inputs pays a higher tx fee.
    public void verifyPayoutIsAboveDust() {
        Coin payout = getPayoutAmountAsCoin().get();
        if (payout == null || !Restrictions.isAboveDust(payout)) {
            Coin btcTradeAmount = getBtcAmount().get();
            throw new IllegalArgumentException(
                    format("intended trade amount %s results in a payout below the minimum non-dust amount",
                            btcTradeAmount != null ? btcTradeAmount.toPlainString() : "0"));
        }
    }

    public void onTakeOffer(TradeResultHandler<BsqSwapTrade> tradeResultHandler,
                            ErrorMessageHandler warningHandler,
                            ErrorMessageHandler errorHandler,
                            boolean isTakerApiUser) {
        // The desktop and the API refuse the same amounts, see take-offer-preconditions.md
        try {
            verifySwapAmounts();
            verifyPayoutIsAboveDust();
        } catch (IllegalArgumentException e) {
            warningHandler.handleErrorMessage(e.getMessage());
            return;
        }

        if (filterPolicyService.isCurrencyBanned(offer.getCurrencyCode())) {
            warningHandler.handleErrorMessage(Res.get("offerbook.warning.bannedCurrency"));
        } else if (filterPolicyService.isPaymentMethodBanned(offer.getPaymentMethod())) {
            warningHandler.handleErrorMessage(Res.get("offerbook.warning.bannedPaymentMethod"));
        } else if (filterPolicyService.isOfferIdBanned(offer.getId())) {
            warningHandler.handleErrorMessage(Res.get("offerbook.warning.offerBanned"));
        } else if (filterPolicyService.isNodeAddressBanned(offer.getMakerNodeAddress())) {
            warningHandler.handleErrorMessage(Res.get("offerbook.warning.traderBanned"));
        } else if (filterPolicyService.isBsqSwapDisabled()) {
            warningHandler.handleErrorMessage(Res.get("offerbook.warning.bsqSwapsStopped"));
        } else if (filterPolicyService.isTradingDisabledOnAllVersions()) {
            warningHandler.handleErrorMessage(Res.get("popup.warning.tradingStopped"));
        } else if (filterPolicyService.isTradingDisabled()) {
            warningHandler.handleErrorMessage(Res.get("offerbook.warning.requireUpdateToNewVersion"));
        } else if (filterPolicyService.isNewTradePaused(TradeKind.BSQ_SWAP)) {
            warningHandler.handleErrorMessage(Res.get("offerbook.warning.newTradesPaused"));
        } else if (tradeManager.wasOfferAlreadyUsedInTrade(offer.getId())) {
            warningHandler.handleErrorMessage(Res.get("offerbook.warning.offerWasAlreadyUsedInTrade"));
        } else {
            tradeManager.onTakeBsqSwapOffer(offer,
                    getBtcAmount().get(),
                    getTxFeePerVbyte(),
                    getMakerFee().getValue(),
                    getTakerFee().getValue(),
                    isTakerApiUser,
                    tradeResultHandler,
                    errorHandler
            );
        }
    }
}
