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

package bisq.core.provider.mempool;

import bisq.core.dao.governance.param.Param;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.Tx;

import bisq.common.util.Tuple2;

import org.bitcoinj.core.Coin;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;

import java.util.List;
import java.util.Optional;

import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import org.jetbrains.annotations.Nullable;

import static bisq.core.util.coin.CoinUtil.maxCoin;
import static bisq.core.util.coin.CoinUtil.minCoin;

@Slf4j
@Getter
public class TxValidator {
    private final static double FEE_TOLERANCE = 0.5;     // we expect fees to be at least 50% of target
    // The payer uses the fee of the time when it creates the fee tx. The tx can get confirmed after the DAO has changed the
    // fee. Bitcoin nodes drop a tx which stays unconfirmed for 2 weeks.
    private static final int MAX_BLOCKS_TO_CONFIRM = 2016;

    private final DaoStateService daoStateService;
    private long feePaymentBlockHeight; // applicable to maker and taker fees
    private FeeValidationStatus status;
    private final String txId;
    private Coin amount;
    @Nullable
    private Boolean isFeeCurrencyBtc;
    private Long chainHeight;
    @Setter
    private String jsonTxt;

    public TxValidator(DaoStateService daoStateService,
                       String txId,
                       Coin amount,
                       boolean isFeeCurrencyBtc,
                       long feePaymentBlockHeight) {
        this.daoStateService = daoStateService;
        this.txId = txId;
        this.amount = amount;
        this.isFeeCurrencyBtc = isFeeCurrencyBtc;
        this.feePaymentBlockHeight = feePaymentBlockHeight;
        this.chainHeight = (long) daoStateService.getChainHeight();
        this.jsonTxt = "";
        this.status = FeeValidationStatus.NOT_CHECKED_YET;
    }

    public TxValidator(DaoStateService daoStateService, String txId) {
        this.daoStateService = daoStateService;
        this.txId = txId;
        this.chainHeight = (long) daoStateService.getChainHeight();
        this.jsonTxt = "";
        this.status = FeeValidationStatus.NOT_CHECKED_YET;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // API
    ///////////////////////////////////////////////////////////////////////////////////////////

    public TxValidator parseJsonValidateMakerFeeTx(String jsonTxt, List<String> btcFeeReceivers) {
        this.jsonTxt = jsonTxt;
        FeeValidationStatus status;
        try {
            status = initialSanityChecks(txId, jsonTxt);
            if (status.pass()) {
                status = checkFeeAddressBTC(jsonTxt, btcFeeReceivers);
                if (status.pass()) {
                    status = checkFeeAmountBTC(jsonTxt, amount, true, getFeePaymentHeight(jsonTxt));
                }
            }
        } catch (JsonSyntaxException e) {
            String s = "The maker fee tx JSON validation failed with reason: " + e.toString();
            log.info(s);
            status = FeeValidationStatus.NACK_JSON_ERROR;
        }
        return endResult("Maker tx validation (BTC)", status);
    }

    public TxValidator validateBsqFeeTx(boolean isMaker) {
        Optional<Tx> tx = daoStateService.getTx(txId);
        String statusStr = (isMaker ? "Maker" : "Taker") + " tx validation (BSQ)";
        if (tx.isEmpty()) {
            long txAge = this.chainHeight - this.feePaymentBlockHeight;
            if (txAge > 48) {
                // still unconfirmed after 8 hours grace period we assume there may be SPV wallet issue.
                // see github.com/bisq-network/bisq/issues/6603
                statusStr = String.format("BSQ tx %s not found, age=%d: FAIL.", txId, txAge);
                return endResult(statusStr, FeeValidationStatus.NACK_BSQ_FEE_NOT_FOUND);
            } else {
                log.info("DAO does not yet have the tx {} (age={}), bypassing check of burnt BSQ amount.", txId, txAge);
                return endResult(statusStr, FeeValidationStatus.ACK_BSQ_TX_IS_NEW);
            }
        } else {
            return endResult(statusStr, checkFeeAmountBSQ(tx.get(), amount, isMaker));
        }
    }

    public TxValidator parseJsonValidateTakerFeeTx(String jsonTxt, List<String> btcFeeReceivers) {
        this.jsonTxt = jsonTxt;
        FeeValidationStatus status;
        try {
            status = initialSanityChecks(txId, jsonTxt);
            if (status.pass()) {
                status = checkFeeAddressBTC(jsonTxt, btcFeeReceivers);
                if (status.pass()) {
                    status = checkFeeAmountBTC(jsonTxt, amount, false, getFeePaymentHeight(jsonTxt));
                }
            }
        } catch (JsonSyntaxException e) {
            String s = "The taker fee tx JSON validation failed with reason: " + e.toString();
            log.info(s);
            status = FeeValidationStatus.NACK_JSON_ERROR;
        }
        return endResult("Taker tx validation (BTC)", status);
    }

    public long parseJsonValidateTx() {
        try {
            if (!initialSanityChecks(txId, jsonTxt).pass()) {
                return -1;
            }
            return getTxConfirms(jsonTxt, chainHeight);
        } catch (JsonSyntaxException e) {
            return -1;
        }
    }

    ///////////////////////////////////////////////////////////////////////////////////////////

    private FeeValidationStatus checkFeeAddressBTC(String jsonTxt, List<String> btcFeeReceivers) {
        try {
            JsonArray jsonVout = getVinAndVout(jsonTxt).second;
            JsonObject jsonVout0 = jsonVout.get(0).getAsJsonObject();
            JsonElement jsonFeeAddress = jsonVout0.get("scriptpubkey_address");
            log.debug("fee address: {}", jsonFeeAddress.getAsString());
            if (btcFeeReceivers.contains(jsonFeeAddress.getAsString())) {
                return FeeValidationStatus.ACK_FEE_OK;
            } else {
                String error = "fee address: " + jsonFeeAddress.getAsString() + " was not a known BTC fee receiver";
                log.info(error);
                log.info("Known BTC fee receivers: {}", btcFeeReceivers.toString());
                return FeeValidationStatus.NACK_UNKNOWN_FEE_RECEIVER;
            }
        } catch (JsonSyntaxException e) {
            log.warn(e.toString());
        }
        return FeeValidationStatus.NACK_JSON_ERROR;
    }

    private FeeValidationStatus checkFeeAmountBTC(String jsonTxt, Coin tradeAmount, boolean isMaker, long blockHeight) {
        JsonArray jsonVin = getVinAndVout(jsonTxt).first;
        JsonArray jsonVout = getVinAndVout(jsonTxt).second;
        JsonObject jsonVin0 = jsonVin.get(0).getAsJsonObject();
        JsonObject jsonVout0 = jsonVout.get(0).getAsJsonObject();

        JsonObject jsonVin0PreVout = jsonVin0.getAsJsonObject("prevout");
        if (jsonVin0PreVout == null) {
            throw new JsonSyntaxException("vin[0].prevout missing");
        }

        JsonElement jsonVIn0Value = jsonVin0PreVout.get("value");
        JsonElement jsonFeeValue = jsonVout0.get("value");
        if (jsonVIn0Value == null || jsonFeeValue == null) {
            throw new JsonSyntaxException("vin/vout missing data");
        }
        long feeValue = jsonFeeValue.getAsLong();
        log.debug("BTC fee: {}", feeValue);

        Coin expectedFee = getExpectedFee(tradeAmount,
                isMaker ? Param.DEFAULT_MAKER_FEE_BTC : Param.DEFAULT_TAKER_FEE_BTC,
                isMaker ? Param.MIN_MAKER_FEE_BTC : Param.MIN_TAKER_FEE_BTC,
                blockHeight);

        Coin feeValueAsCoin = Coin.valueOf(feeValue);
        long expectedFeeAsLong = expectedFee.getValue();
        String description = "Expected BTC fee: " + expectedFee + " sats , actual fee paid: " +
                feeValueAsCoin + " sats";
        if (expectedFeeAsLong == feeValue) {
            log.debug("The fee matched. " + description);
            return FeeValidationStatus.ACK_FEE_OK;
        }

        if (expectedFeeAsLong < feeValue) {
            log.info("The fee was more than what we expected: " + description);
            return FeeValidationStatus.ACK_FEE_OK;
        }

        double leniencyCalc = feeValue / (double) expectedFeeAsLong;
        if (leniencyCalc > FEE_TOLERANCE) {
            log.info("Leniency rule: the fee was low, but above {} of what was expected {} {}",
                    FEE_TOLERANCE, leniencyCalc, description);
            return FeeValidationStatus.ACK_FEE_OK;
        }

        String feeUnderpaidMessage = "UNDERPAID. " + description;
        log.info(feeUnderpaidMessage);
        return isMaker ? FeeValidationStatus.NACK_MAKER_FEE_TOO_LOW : FeeValidationStatus.NACK_TAKER_FEE_TOO_LOW;
    }

    private FeeValidationStatus checkFeeAmountBSQ(Tx bsqTx, Coin tradeAmount, boolean isMaker) {
        long expectedFeeAsLong = getExpectedFee(tradeAmount,
                isMaker ? Param.DEFAULT_MAKER_FEE_BSQ : Param.DEFAULT_TAKER_FEE_BSQ,
                isMaker ? Param.MIN_MAKER_FEE_BSQ : Param.MIN_TAKER_FEE_BSQ,
                bsqTx.getBlockHeight()).getValue();

        long feeValue = bsqTx.getBurntBsq();
        log.debug("BURNT BSQ maker fee: {} BSQ ({} sats)", (double) feeValue / 100.0, feeValue);
        String description = String.format("Expected fee: %.2f BSQ, actual fee paid: %.2f BSQ, Trade amount: %s",
                (double) expectedFeeAsLong / 100.0, (double) feeValue / 100.0, tradeAmount.toPlainString());

        if (expectedFeeAsLong == feeValue) {
            log.debug("The fee matched. " + description);
            return FeeValidationStatus.ACK_FEE_OK;
        }

        if (expectedFeeAsLong < feeValue) {
            log.info("The fee was more than what we expected. " + description + " Tx:" + bsqTx.getId());
            return FeeValidationStatus.ACK_FEE_OK;
        }

        double leniencyCalc = feeValue / (double) expectedFeeAsLong;
        if (leniencyCalc > FEE_TOLERANCE) {
            log.info("Leniency rule: the fee was low, but above {} of what was expected {} {}", FEE_TOLERANCE, leniencyCalc, description);
            return FeeValidationStatus.ACK_FEE_OK;
        }

        log.info(description);
        return isMaker ? FeeValidationStatus.NACK_MAKER_FEE_TOO_LOW : FeeValidationStatus.NACK_TAKER_FEE_TOO_LOW;
    }

    private static Tuple2<JsonArray, JsonArray> getVinAndVout(String jsonTxt) throws JsonSyntaxException {
        // there should always be "vout" at the top level
        // check that there are 2 or 3 vout elements: the fee, the reserved for trade, optional change
        JsonObject json = new Gson().fromJson(jsonTxt, JsonObject.class);
        if (json.get("vin") == null || json.get("vout") == null) {
            throw new JsonSyntaxException("missing vin/vout");
        }

        try {
            JsonArray jsonVin = json.get("vin").getAsJsonArray();
            JsonArray jsonVout = json.get("vout").getAsJsonArray();
            if (jsonVin == null || jsonVout == null || jsonVin.size() < 1 || jsonVout.size() < 2) {
                throw new JsonSyntaxException("not enough vins/vouts");
            }
            return new Tuple2<>(jsonVin, jsonVout);
        } catch (IllegalStateException e) {
            throw new JsonSyntaxException("vin/vout no as JSON Array", e);
        }
    }

    private static FeeValidationStatus initialSanityChecks(String txId, String jsonTxt) {
        // there should always be "status" container element at the top level
        if (jsonTxt == null || jsonTxt.length() == 0) {
            return FeeValidationStatus.NACK_JSON_ERROR;
        }
        JsonObject json = new Gson().fromJson(jsonTxt, JsonObject.class);
        if (json.get("status") == null) {
            return FeeValidationStatus.NACK_JSON_ERROR;
        }
        // there should always be "txid" string element at the top level
        if (json.get("txid") == null) {
            return FeeValidationStatus.NACK_JSON_ERROR;
        }
        // txid should match what we requested
        if (!txId.equals(json.get("txid").getAsString())) {
            return FeeValidationStatus.NACK_JSON_ERROR;
        }
        JsonObject jsonStatus = json.get("status").getAsJsonObject();
        JsonElement jsonConfirmed = jsonStatus.get("confirmed");
        return (jsonConfirmed != null ? FeeValidationStatus.ACK_FEE_OK : FeeValidationStatus.NACK_JSON_ERROR);
        // the json is valid and it contains a "confirmed" field then tx is known to mempool.space
        // we don't care if it is confirmed or not, just that it exists.
    }

    private static long getTxConfirms(String jsonTxt, long chainHeight) {
        long blockHeight = getTxBlockHeight(jsonTxt);
        if (blockHeight > 0) {
            return (chainHeight - blockHeight) + 1; // if it is in the current block it has 1 conf
        }
        return 0;  // 0 indicates unconfirmed
    }

    // The block in which the fee tx is confirmed, or the current block tip if it is not confirmed yet. The block height
    // in an offer is a statement of the maker, and the maker fee tx of a cloned offer is older than the offer.
    private long getFeePaymentHeight(String jsonTxt) {
        long txBlockHeight = getTxBlockHeight(jsonTxt);
        if (txBlockHeight > 0) {
            return txBlockHeight;
        }

        return daoStateService.getChainHeight();
    }

    // this would be useful for the arbitrator verifying that the delayed payout tx is confirmed
    private static long getTxBlockHeight(String jsonTxt) {
        // there should always be "status" container element at the top level
        JsonObject json = new Gson().fromJson(jsonTxt, JsonObject.class);
        if (json.get("status") == null) {
            return -1L;
        }
        JsonObject jsonStatus = json.get("status").getAsJsonObject();
        JsonElement jsonConfirmed = jsonStatus.get("confirmed");
        if (jsonConfirmed == null) {
            return -1L;
        }
        if (jsonConfirmed.getAsBoolean()) {
            // it is confirmed, lets get the block height
            JsonElement jsonBlockHeight = jsonStatus.get("block_height");
            if (jsonBlockHeight == null) {
                return -1L; // block height error
            }
            return (jsonBlockHeight.getAsLong());
        }
        return 0L;  // in mempool, not confirmed yet
    }

    // The fee at the block of the payment, or the fee before if it rose shortly before. A DAO cycle is longer than
    // MAX_BLOCKS_TO_CONFIRM, so the fee changes at most once in that time.
    private Coin getExpectedFee(Coin tradeAmount, Param feeRateParam, Param minFeeParam, long feePaymentHeight) {
        int height = (int) feePaymentHeight;
        int earliestHeight = Math.max(0, height - MAX_BLOCKS_TO_CONFIRM);
        return minCoin(calculateFee(tradeAmount, feeRateParam, minFeeParam, height),
                calculateFee(tradeAmount, feeRateParam, minFeeParam, earliestHeight));
    }

    private Coin calculateFee(Coin amount, Param feeRateParam, Param minFeeParam, int height) {
        double feePerBtcAsDouble = (double) daoStateService.getParamValueAsCoin(feeRateParam, height).value;
        double amountAsDouble = amount != null ? (double) amount.value : 0;
        double btcAsDouble = (double) Coin.COIN.value;
        double fact = amountAsDouble / btcAsDouble;
        Coin feePerBtc = Coin.valueOf(Math.round(feePerBtcAsDouble * fact));
        Coin minFee = daoStateService.getParamValueAsCoin(minFeeParam, height);
        return maxCoin(feePerBtc, minFee);
    }

    public TxValidator endResult(FeeValidationStatus status) {
        return endResult(status.toString(), status);
    }

    private TxValidator endResult(String title, FeeValidationStatus status) {
        this.status = status;
        if (status.pass()) {
            log.info("{} : {}", title, status);
        } else {
            log.warn("{} : {}", title, status);
        }
        return this;
    }

    public FeeValidationStatus getStatus() {
        return status;
    }

    public boolean getResult() {
        return status.pass();
    }

    public String toString() {
        return status.toString();
    }
}
