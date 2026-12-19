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

package bisq.core.fee;

import bisq.core.dao.governance.param.Param;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.GenesisTxInfo;
import bisq.core.dao.state.model.DaoState;
import bisq.core.dao.state.model.blockchain.Tx;
import bisq.core.dao.state.model.governance.ParamChange;
import bisq.core.provider.mempool.FeeValidationStatus;
import bisq.core.provider.mempool.TxValidator;
import bisq.core.util.coin.BsqFormatter;

import org.bitcoinj.core.Coin;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * Which fee rate counts for the fee transaction of a trade. The low rate is a quarter of the high rate, so that the
 * tolerance of 50% does not hide which of them was used.
 */
public class TradeFeeRateTests {
    private static final int CHANGE_HEIGHT = 900_000;
    private static final int LAST_HEIGHT_WITH_EARLIER_RATE = CHANGE_HEIGHT + 2015;
    private static final int CHAIN_HEIGHT = 950_000;
    private static final Coin TRADE_AMOUNT = Coin.COIN;
    private static final String TX_ID = "e3607e971ead7d03619e3a9eeaa771ed5adba14c448839e0299f857f7bb4ec07";
    private static final String FEE_RECEIVER = "feeReceiver";

    private enum FeeTx {
        MAKER_FEE_IN_BTC(Param.DEFAULT_MAKER_FEE_BTC, Param.MIN_MAKER_FEE_BTC, "0.001", 100_000, "0.004", 400_000),
        TAKER_FEE_IN_BTC(Param.DEFAULT_TAKER_FEE_BTC, Param.MIN_TAKER_FEE_BTC, "0.001", 100_000, "0.004", 400_000),
        MAKER_FEE_IN_BSQ(Param.DEFAULT_MAKER_FEE_BSQ, Param.MIN_MAKER_FEE_BSQ, "10", 1_000, "40", 4_000),
        TAKER_FEE_IN_BSQ(Param.DEFAULT_TAKER_FEE_BSQ, Param.MIN_TAKER_FEE_BSQ, "10", 1_000, "40", 4_000);

        private final Param param;
        private final Param minFeeParam;
        private final String lowRate;
        private final long lowFee;
        private final String highRate;
        private final long highFee;

        FeeTx(Param param, Param minFeeParam, String lowRate, long lowFee, String highRate, long highFee) {
            this.param = param;
            this.minFeeParam = minFeeParam;
            this.lowRate = lowRate;
            this.lowFee = lowFee;
            this.highRate = highRate;
            this.highFee = highFee;
        }

        private boolean isMaker() {
            return this == MAKER_FEE_IN_BTC || this == MAKER_FEE_IN_BSQ;
        }

        private boolean isBtc() {
            return this == MAKER_FEE_IN_BTC || this == TAKER_FEE_IN_BTC;
        }

        private FeeValidationStatus tooLow() {
            return isMaker() ? FeeValidationStatus.NACK_MAKER_FEE_TOO_LOW : FeeValidationStatus.NACK_TAKER_FEE_TOO_LOW;
        }
    }

    @ParameterizedTest
    @EnumSource
    void theRateOfTheBlockOfThePaymentCounts(FeeTx feeTx) {
        DaoStateService daoStateService = rateRises(feeTx);

        assertEquals(FeeValidationStatus.ACK_FEE_OK,
                check(feeTx, daoStateService, feeTx.lowFee, CHANGE_HEIGHT - 1));
        assertEquals(FeeValidationStatus.ACK_FEE_OK,
                check(feeTx, daoStateService, feeTx.highFee, LAST_HEIGHT_WITH_EARLIER_RATE + 1));
    }

    // The payer has created the fee tx before the rate rose, and it was confirmed afterwards
    @ParameterizedTest
    @EnumSource
    void aLowerEarlierRateCountsForTwoWeeks(FeeTx feeTx) {
        DaoStateService daoStateService = rateRises(feeTx);

        assertEquals(FeeValidationStatus.ACK_FEE_OK,
                check(feeTx, daoStateService, feeTx.lowFee, CHANGE_HEIGHT));
        assertEquals(FeeValidationStatus.ACK_FEE_OK,
                check(feeTx, daoStateService, feeTx.lowFee, LAST_HEIGHT_WITH_EARLIER_RATE));
        assertEquals(feeTx.tooLow(),
                check(feeTx, daoStateService, feeTx.lowFee, LAST_HEIGHT_WITH_EARLIER_RATE + 1));
    }

    @ParameterizedTest
    @EnumSource
    void aLoweredRateCountsFromItsActivation(FeeTx feeTx) {
        DaoStateService daoStateService = rateFalls(feeTx);

        assertEquals(feeTx.tooLow(),
                check(feeTx, daoStateService, feeTx.lowFee, CHANGE_HEIGHT - 1));
        assertEquals(FeeValidationStatus.ACK_FEE_OK,
                check(feeTx, daoStateService, feeTx.lowFee, CHANGE_HEIGHT));
    }

    // Before the update, a node paid the fee at the rate of the filter, which can be lower than the one of the DAO.
    // Such an offer stays usable only if its fee is more than half of the fee at the rate of the DAO.
    @ParameterizedTest
    @EnumSource
    void aFeePaidAtTheRateOfTheFilterNeedsMoreThanHalfOfTheDaoFee(FeeTx feeTx) {
        DaoStateService daoStateService = rateRises(feeTx);
        int txHeight = LAST_HEIGHT_WITH_EARLIER_RATE + 1;

        assertEquals(FeeValidationStatus.ACK_FEE_OK,
                check(feeTx, daoStateService, feeTx.highFee / 2 + 1, txHeight));
        assertEquals(feeTx.tooLow(),
                check(feeTx, daoStateService, feeTx.highFee / 2, txHeight));
    }

    // The offer states the height of its creation and the trade a lock time. Neither tells when the fee was paid.
    @ParameterizedTest
    @EnumSource
    void aHeightStatedByThePeerDoesNotCount(FeeTx feeTx) {
        DaoStateService daoStateService = rateRises(feeTx);

        assertEquals(feeTx.tooLow(),
                check(feeTx, daoStateService, feeTx.lowFee, LAST_HEIGHT_WITH_EARLIER_RATE + 1, CHANGE_HEIGHT - 1));
        assertEquals(FeeValidationStatus.ACK_FEE_OK,
                check(feeTx, daoStateService, feeTx.lowFee, CHANGE_HEIGHT - 1, LAST_HEIGHT_WITH_EARLIER_RATE + 1));
    }

    @ParameterizedTest
    @EnumSource(names = {"MAKER_FEE_IN_BTC", "TAKER_FEE_IN_BTC"})
    void theRateOfTheChainTipCountsForAnUnconfirmedTx(FeeTx feeTx) {
        int unconfirmed = 0;

        assertEquals(feeTx.tooLow(),
                check(feeTx, rateRises(feeTx), feeTx.lowFee, unconfirmed, CHANGE_HEIGHT - 1));
        assertEquals(FeeValidationStatus.ACK_FEE_OK,
                check(feeTx, rateFalls(feeTx), feeTx.lowFee, unconfirmed, CHANGE_HEIGHT - 1));
    }

    // The fee of any trade is at least the minimum fee
    @ParameterizedTest
    @EnumSource
    void theMinimumFeeIsTheOneOfTheDao(FeeTx feeTx) {
        DaoStateService daoStateService = daoStateService(feeTx.minFeeParam, feeTx.lowRate, feeTx.highRate);
        Coin smallAmount = Coin.valueOf(1000);

        assertEquals(FeeValidationStatus.ACK_FEE_OK,
                check(feeTx, daoStateService, smallAmount, feeTx.lowFee, CHANGE_HEIGHT - 1, CHANGE_HEIGHT - 1));
        assertEquals(feeTx.tooLow(),
                check(feeTx, daoStateService, smallAmount, feeTx.lowFee / 4, CHANGE_HEIGHT - 1, CHANGE_HEIGHT - 1));
        assertEquals(feeTx.tooLow(),
                check(feeTx, daoStateService, smallAmount, feeTx.lowFee, CHAIN_HEIGHT, CHAIN_HEIGHT));
    }

    private static FeeValidationStatus check(FeeTx feeTx, DaoStateService daoStateService, long fee, int txHeight) {
        return check(feeTx, daoStateService, fee, txHeight, txHeight);
    }

    private static FeeValidationStatus check(FeeTx feeTx,
                                             DaoStateService daoStateService,
                                             long fee,
                                             int txHeight,
                                             int heightStatedByPeer) {
        return check(feeTx, daoStateService, TRADE_AMOUNT, fee, txHeight, heightStatedByPeer);
    }

    private static FeeValidationStatus check(FeeTx feeTx,
                                             DaoStateService daoStateService,
                                             Coin tradeAmount,
                                             long fee,
                                             int txHeight,
                                             int heightStatedByPeer) {
        TxValidator txValidator = new TxValidator(daoStateService, TX_ID, tradeAmount, feeTx.isBtc(), heightStatedByPeer);
        if (feeTx.isBtc()) {
            List<String> receivers = List.of(FEE_RECEIVER);
            String json = btcFeeTx(fee, txHeight);
            return feeTx.isMaker() ?
                    txValidator.parseJsonValidateMakerFeeTx(json, receivers).getStatus() :
                    txValidator.parseJsonValidateTakerFeeTx(json, receivers).getStatus();
        }

        Tx bsqTx = mock(Tx.class);
        when(bsqTx.getBurntBsq()).thenReturn(fee);
        when(bsqTx.getBlockHeight()).thenReturn(txHeight);
        doReturn(Optional.of(bsqTx)).when(daoStateService).getTx(TX_ID);
        return txValidator.validateBsqFeeTx(feeTx.isMaker()).getStatus();
    }

    private static String btcFeeTx(long fee, int txHeight) {
        String status = txHeight > 0 ?
                "{\"confirmed\":true,\"block_height\":" + txHeight + "}" :
                "{\"confirmed\":false}";
        return "{\"txid\":\"" + TX_ID + "\"," +
                "\"vin\":[{\"prevout\":{\"value\":100000000}}]," +
                "\"vout\":[{\"scriptpubkey_address\":\"" + FEE_RECEIVER + "\",\"value\":" + fee + "}," +
                "{\"scriptpubkey_address\":\"reservedFunds\",\"value\":90000000}]," +
                "\"status\":" + status + "}";
    }

    private static DaoStateService rateRises(FeeTx feeTx) {
        return daoStateService(feeTx.param, feeTx.lowRate, feeTx.highRate);
    }

    private static DaoStateService rateFalls(FeeTx feeTx) {
        return daoStateService(feeTx.param, feeTx.highRate, feeTx.lowRate);
    }

    private static DaoStateService daoStateService(Param param, String rateBefore, String rateAfter) {
        DaoState daoState = new DaoState();
        daoState.setChainHeight(CHAIN_HEIGHT);
        daoState.getParamChangeList().add(new ParamChange(param.name(), rateBefore, 800_000));
        daoState.getParamChangeList().add(new ParamChange(param.name(), rateAfter, CHANGE_HEIGHT));
        return spy(new DaoStateService(daoState, mock(GenesisTxInfo.class), new BsqFormatter()));
    }
}
