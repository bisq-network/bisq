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

package bisq.core.api.model.builder;

import bisq.core.api.model.ContractInfo;
import bisq.core.api.model.OfferInfo;
import bisq.core.api.model.TradeInfo;

import lombok.Getter;

/**
 * A builder helps avoid bungling use of a large TradeInfo constructor
 * argument list.  If consecutive argument values of the same type are not
 * ordered correctly, the compiler won't complain but the resulting bugs could
 * be hard to find and fix.
 */
@Getter
public final class TradeInfoV1Builder {

    private OfferInfo offer;
    private String tradeId;
    private String shortId;
    private long date;
    private String role;
    private boolean isCurrencyForTakerFeeBtc;
    private long txFeeAsLong;
    private long takerFeeAsLong;
    private String takerFeeTxId;
    private String depositTxId;
    private String payoutTxId;
    private long tradeAmountAsLong;
    private String tradePrice;
    private String tradeVolume;
    private String tradingPeerNodeAddress;
    private String state;
    private String phase;
    private String tradePeriodState;
    private boolean isDepositPublished;
    private boolean isDepositConfirmed;
    private boolean isPaymentStartedMessageSent;
    private boolean isPaymentReceivedMessageSent;
    private boolean isPayoutPublished;
    private boolean isCompleted;
    private boolean hasFailed;
    private String contractAsJson;
    private ContractInfo contract;
    private String closingStatus;
    private String errorMessage;
    private String hold;
    private String autoConfTxId;
    private String autoConfTxKey;

    public TradeInfoV1Builder withOffer(OfferInfo offer) {
        this.offer = offer;
        return this;
    }

    public TradeInfoV1Builder withTradeId(String tradeId) {
        this.tradeId = tradeId;
        return this;
    }

    public TradeInfoV1Builder withShortId(String shortId) {
        this.shortId = shortId;
        return this;
    }

    public TradeInfoV1Builder withDate(long date) {
        this.date = date;
        return this;
    }

    public TradeInfoV1Builder withRole(String role) {
        this.role = role;
        return this;
    }

    public TradeInfoV1Builder withIsCurrencyForTakerFeeBtc(boolean isCurrencyForTakerFeeBtc) {
        this.isCurrencyForTakerFeeBtc = isCurrencyForTakerFeeBtc;
        return this;
    }

    public TradeInfoV1Builder withTxFeeAsLong(long txFeeAsLong) {
        this.txFeeAsLong = txFeeAsLong;
        return this;
    }

    public TradeInfoV1Builder withTakerFeeAsLong(long takerFeeAsLong) {
        this.takerFeeAsLong = takerFeeAsLong;
        return this;
    }

    public TradeInfoV1Builder withTakerFeeTxId(String takerFeeTxId) {
        this.takerFeeTxId = takerFeeTxId;
        return this;
    }

    public TradeInfoV1Builder withDepositTxId(String depositTxId) {
        this.depositTxId = depositTxId;
        return this;
    }

    public TradeInfoV1Builder withPayoutTxId(String payoutTxId) {
        this.payoutTxId = payoutTxId;
        return this;
    }

    public TradeInfoV1Builder withTradeAmountAsLong(long tradeAmountAsLong) {
        this.tradeAmountAsLong = tradeAmountAsLong;
        return this;
    }

    public TradeInfoV1Builder withTradePrice(String tradePrice) {
        this.tradePrice = tradePrice;
        return this;
    }

    public TradeInfoV1Builder withTradeVolume(String tradeVolume) {
        this.tradeVolume = tradeVolume;
        return this;
    }

    public TradeInfoV1Builder withTradePeriodState(String tradePeriodState) {
        this.tradePeriodState = tradePeriodState;
        return this;
    }

    public TradeInfoV1Builder withState(String state) {
        this.state = state;
        return this;
    }

    public TradeInfoV1Builder withPhase(String phase) {
        this.phase = phase;
        return this;
    }

    public TradeInfoV1Builder withTradingPeerNodeAddress(String tradingPeerNodeAddress) {
        this.tradingPeerNodeAddress = tradingPeerNodeAddress;
        return this;
    }

    public TradeInfoV1Builder withIsDepositPublished(boolean isDepositPublished) {
        this.isDepositPublished = isDepositPublished;
        return this;
    }

    public TradeInfoV1Builder withIsDepositConfirmed(boolean isDepositConfirmed) {
        this.isDepositConfirmed = isDepositConfirmed;
        return this;
    }

    public TradeInfoV1Builder withIsPaymentStartedMessageSent(boolean isPaymentStartedMessageSent) {
        this.isPaymentStartedMessageSent = isPaymentStartedMessageSent;
        return this;
    }

    public TradeInfoV1Builder withIsPaymentReceivedMessageSent(boolean isPaymentReceivedMessageSent) {
        this.isPaymentReceivedMessageSent = isPaymentReceivedMessageSent;
        return this;
    }

    public TradeInfoV1Builder withIsPayoutPublished(boolean isPayoutPublished) {
        this.isPayoutPublished = isPayoutPublished;
        return this;
    }

    public TradeInfoV1Builder withIsCompleted(boolean isCompleted) {
        this.isCompleted = isCompleted;
        return this;
    }

    public TradeInfoV1Builder withHasFailed(boolean hasFailed) {
        this.hasFailed = hasFailed;
        return this;
    }

    public TradeInfoV1Builder withErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
        return this;
    }

    public TradeInfoV1Builder withHold(String hold) {
        this.hold = hold;
        return this;
    }

    public TradeInfoV1Builder withContractAsJson(String contractAsJson) {
        this.contractAsJson = contractAsJson;
        return this;
    }

    public TradeInfoV1Builder withContract(ContractInfo contract) {
        this.contract = contract;
        return this;
    }

    public TradeInfoV1Builder withClosingStatus(String closingStatus) {
        this.closingStatus = closingStatus;
        return this;
    }

    public TradeInfoV1Builder withAutoConfTxId(String autoConfTxId) {
        this.autoConfTxId = autoConfTxId;
        return this;
    }

    public TradeInfoV1Builder withAutoConfTxKey(String autoConfTxKey) {
        this.autoConfTxKey = autoConfTxKey;
        return this;
    }

    public TradeInfo build() {
        return new TradeInfo(this);
    }
}
