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

package bisq.core.trade.protocol.bsq_swap;

import bisq.core.testutil.ManualTimer;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.bsq_swap.BsqSwapSellerAsTakerTrade;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;
import bisq.core.trade.protocol.bsq_swap.model.BsqSwapProtocolModel;

import bisq.common.UserThread;
import bisq.common.crypto.PubKeyRing;

import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.Transaction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.BUYER;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.TRADE_AMOUNT;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.TX_FEE_PER_VBYTE;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.withForeignWitness;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.withoutWitnesses;
import static org.bitcoinj.core.TransactionConfidence.ConfidenceType.BUILDING;
import static org.bitcoinj.core.TransactionConfidence.ConfidenceType.PENDING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

/**
 * The BTC seller of a BSQ swap as taker. The maker pays BSQ: it answers the take offer request with its BSQ inputs,
 * the seller signs the swap tx over its BTC inputs and sends it, and the maker signs its inputs and publishes the tx.
 * The seller learns from its wallet that the maker has published the tx, also if the maker does not send it.
 * See docs/specifications/trade/bsq-swap-seller-signing.md.
 */
class BsqSwapSellerAsTakerAuthorizationTest {
    private BsqSwapSellerTestEnvironment env;
    private BsqSwapSellerAsTakerTrade trade;
    private BsqSwapSellerAsTakerProtocol protocol;

    @BeforeEach
    void setUp() {
        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        // We take a buy offer: the maker buys BTC for BSQ
        env = new BsqSwapSellerTestEnvironment(false);
        trade = new BsqSwapSellerAsTakerTrade(env.offer,
                TRADE_AMOUNT,
                BUYER,
                TX_FEE_PER_VBYTE,
                env.makerFee,
                env.takerFee,
                new BsqSwapProtocolModel(mock(PubKeyRing.class)));
        protocol = new BsqSwapSellerAsTakerProtocol(trade);
        protocol.initialize(env.provider, mock(TradeManager.class), env.offer);
        protocol.onTakeOffer();
    }

    @AfterEach
    void tearDown() {
        ManualTimer.clear();
        UserThread.resetForTests();
    }

    @Test
    void completesTheTradeWhenTheMakerPublishesTheSwapTx() {
        receiveInputs();
        Transaction published = env.buyerSigns(env.lastSentTx(), env.buyersKey);

        env.walletsReceive(published, PENDING);

        assertEquals(BsqSwapTrade.State.COMPLETED, trade.getTradeState());
        assertEquals(published.getTxId().toString(), trade.getTxId());
    }

    // A peer can relay an unconfirmed tx which can never be mined. The witnesses are not part of the tx ID.
    @Test
    void anUnconfirmedSwapTxWithAnInvalidBuyerSignatureDoesNotCompleteTheTrade() {
        receiveInputs();

        env.walletsReceive(env.buyerSigns(env.lastSentTx(), new ECKey()), PENDING);

        assertEquals(BsqSwapTrade.State.PREPARATION, trade.getTradeState());
        assertNull(trade.getTxId());
    }

    // Our input follows the maker's input
    @Test
    void anUnconfirmedSwapTxWithAnInvalidSellerSignatureDoesNotCompleteTheTrade() {
        receiveInputs();

        env.walletsReceive(withForeignWitness(env.buyerSigns(env.lastSentTx(), env.buyersKey), 1), PENDING);

        assertEquals(BsqSwapTrade.State.PREPARATION, trade.getTradeState());
        assertNull(trade.getTxId());
    }

    // A light wallet gets the txs of a block without witness data
    @Test
    void aConfirmedSwapTxWithoutWitnessCompletesTheTrade() {
        receiveInputs();
        Transaction confirmed = withoutWitnesses(env.buyerSigns(env.lastSentTx(), env.buyersKey));

        env.walletsReceive(confirmed, BUILDING);

        assertEquals(BsqSwapTrade.State.COMPLETED, trade.getTradeState());
        assertEquals(confirmed.getTxId().toString(), trade.getTxId());
    }

    // The wallet keeps the first tx with the tx ID which it saw
    @Test
    void completesTheTradeWhenTheSwapTxIsInABlockAfterAnInvalidUnconfirmedTxWithItsTxId() {
        receiveInputs();
        env.walletsReceive(env.buyerSigns(env.lastSentTx(), new ECKey()), PENDING);

        env.walletsReceive(withoutWitnesses(env.buyerSigns(env.lastSentTx(), env.buyersKey)), BUILDING);

        assertEquals(BsqSwapTrade.State.COMPLETED, trade.getTradeState());
    }

    private void receiveInputs() {
        protocol.onDirectMessage(env.fromBuyer(env.txInputsMessage(env.newBuyersBsqInput(false, env.makerFee))),
                BUYER);
    }
}
