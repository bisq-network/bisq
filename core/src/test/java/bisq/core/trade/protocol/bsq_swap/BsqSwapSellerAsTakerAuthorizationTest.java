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

import bisq.core.btc.model.RawTransactionInput;
import bisq.core.btc.wallet.WalletsManager;
import bisq.core.filter.FilterPolicyService;
import bisq.core.offer.TradeKind;
import bisq.core.testutil.ManualTimer;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.bsq_swap.BsqSwapSellerAsTakerTrade;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;
import bisq.core.trade.protocol.bsq_swap.messages.BsqSwapFinalizeTxRequest;
import bisq.core.trade.protocol.bsq_swap.messages.BsqSwapFinalizedTxMessage;
import bisq.core.trade.protocol.bsq_swap.model.BsqSwapProtocolModel;
import bisq.core.trade.protocol.bsq_swap.tasks.seller_as_taker.SellerAsTakerCreatesAndSignsTx;

import bisq.network.p2p.AckMessage;
import bisq.network.p2p.NetworkNotReadyException;
import bisq.network.p2p.SendDirectMessageListener;

import bisq.common.UserThread;
import bisq.common.crypto.PubKeyRing;
import bisq.common.taskrunner.TaskRunner;

import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.wallet.Wallet;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import org.mockito.ArgumentCaptor;

import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.BUYER;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.NUM_SELLERS_OUTPUTS;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.TRADE_AMOUNT;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.TX_FEE_PER_VBYTE;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.withForeignWitness;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.withoutWitnesses;
import static org.bitcoinj.core.TransactionConfidence.ConfidenceType.BUILDING;
import static org.bitcoinj.core.TransactionConfidence.ConfidenceType.PENDING;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The BTC seller of a BSQ swap as taker. The maker pays BSQ: it answers the take offer request with its BSQ inputs,
 * the seller signs the swap tx over its BTC inputs and sends it, and the maker signs its inputs and publishes the tx.
 * A signed tx stays valid until the seller spends its inputs otherwise, so the seller must sign only once for a trade.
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

    // A security advisory arrives after the first step, or its answer stops the swaps. The signature cannot be withdrawn later.
    @ParameterizedTest
    @EnumSource(Stop.class)
    void aStoppedSwapIsNotSigned(Stop stop) {
        FilterPolicyService filterPolicyService = env.provider.getFilterPolicyService();
        switch (stop) {
            case SECURITY_ADVISORY_WAITS -> when(filterPolicyService.isNewTradePaused(TradeKind.BSQ_SWAP)).thenReturn(true);
            case SWAPS_STOPPED -> when(filterPolicyService.isBsqSwapDisabled()).thenReturn(true);
            case UPDATE_REQUIRED -> when(filterPolicyService.requireUpdateToNewVersionForTrading()).thenReturn(true);
            case MAKER_BANNED -> when(filterPolicyService.isNodeAddressBanned(BUYER)).thenReturn(true);
        }

        receiveInputs();

        assertTrue(env.sentRequests.isEmpty());
        assertNull(trade.getBsqSwapProtocolModel().getTx());
        assertTrue(trade.hasFailed());
    }

    private enum Stop {
        SECURITY_ADVISORY_WAITS,
        SWAPS_STOPPED,
        UPDATE_REQUIRED,
        MAKER_BANNED
    }

    @Test
    void completesTheTradeWhenTheMakerPublishesTheSwapTx() {
        receiveInputs();
        Transaction published = env.buyerSigns(env.lastSentTx(), env.buyersKey);

        env.walletsReceive(published, PENDING);

        assertEquals(BsqSwapTrade.State.COMPLETED, trade.getTradeState());
        assertEquals(published.getTxId().toString(), trade.getTxId());
    }

    // The maker has not published the tx. The new inputs do not reach the model, which the watcher of the swap tx and
    // the maker's message with the tx are checked against.
    @Test
    void signsOnlyOnceAlthoughTheMakerSendsNewInputs() {
        receiveInputs();
        assertEquals(1, env.sentRequests.size());
        List<RawTransactionInput> signedInputs = trade.getBsqSwapProtocolModel().getTradePeer().getInputs();

        receiveInputs();

        assertEquals(1, env.sentRequests.size());
        assertEquals(signedInputs, trade.getBsqSwapProtocolModel().getTradePeer().getInputs());
        assertNull(trade.getErrorMessage());
        assertEquals(BsqSwapTrade.State.PREPARATION, trade.getTradeState());
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Test
    void theSigningTaskDoesNotSignASecondTime() {
        receiveInputs();
        byte[] signedTx = trade.getBsqSwapProtocolModel().getTx();

        AtomicReference<String> errorMessage = new AtomicReference<>();
        TaskRunner taskRunner = new TaskRunner(trade, BsqSwapTrade.class, () -> {
        }, errorMessage::set);
        taskRunner.addTasks(SellerAsTakerCreatesAndSignsTx.class);
        taskRunner.run();

        assertNotNull(errorMessage.get());
        assertArrayEquals(signedTx, trade.getBsqSwapProtocolModel().getTx());
    }

    // The take fails when the maker does not answer within 40 seconds. The user sees the take as failed.
    @Test
    void doesNotSignForInputsWhichArriveAfterTheTimeoutOfTheTake() {
        ManualTimer.firePendingTimers();
        assertNotNull(trade.getErrorMessage());

        receiveInputs();

        assertTrue(env.sentRequests.isEmpty());
        assertNull(trade.getBsqSwapProtocolModel().getTx());
    }

    // The maker pays with a legacy BSQ input, which would change the tx ID of the tx which we sign, publishes each tx
    // which we sign and sends new inputs
    @Test
    void aMakerWithLegacyBsqInputsGetsNoSwap() {
        for (int round = 0; round < NUM_SELLERS_OUTPUTS; round++) {
            receiveInputs(true);
            if (env.sentRequests.size() > round) {
                env.walletsReceive(env.buyerSigns(env.lastSentTx(), env.buyersKey), PENDING);
            }
        }

        assertTrue(env.sentRequests.isEmpty());
        assertEquals(0, env.numSellersOutputsSpent());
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

    @Test
    void repeatedInputsDoNotCancelTheDeliveryTimeout() {
        env.atSend.add(this::receiveInputs);
        env.atSend.add(ManualTimer::firePendingTimers);

        receiveInputs();

        assertEquals(1, env.sentRequests.size());
        assertTrue(trade.hasFailed());
    }

    // Until we have handed our signature to the network, a reply of the maker is ignored. It must leave the timeout
    // of the take in place, so that inputs which the maker sends later still find a failed take.
    @Test
    void anEarlyFinalizedMessageLeavesTheTimeoutOfTheTakeRunning() {
        protocol.onDirectMessage(env.finalizedMessage(new Transaction(BsqSwapSellerTestEnvironment.PARAMS)), BUYER);

        ManualTimer.firePendingTimers();
        receiveInputs();

        assertTrue(trade.hasFailed());
        assertTrue(env.sentRequests.isEmpty());
        assertNull(trade.getBsqSwapProtocolModel().getTx());
    }

    // The network layer refuses the message before it leaves our node, so the maker never gets our signature
    @Test
    void leavesNoWalletListenerIfTheSignedTxCannotBeHandedToTheNetwork() {
        doThrow(new NetworkNotReadyException()).when(env.p2PService)
                .sendEncryptedDirectMessage(any(), any(), isA(BsqSwapFinalizeTxRequest.class), any());

        receiveInputs();

        assertTrue(trade.hasFailed());
        assertEquals(0, env.numWatchedTxs());
    }

    @Test
    void aWalletSettlementSurvivesALateDeliveryFailure() {
        var delivery = new AtomicReference<SendDirectMessageListener>();
        doAnswer(invocation -> {
            env.sentRequests.add(invocation.getArgument(2));
            delivery.set(invocation.getArgument(3));
            return null;
        }).when(env.p2PService).sendEncryptedDirectMessage(any(), any(), isA(BsqSwapFinalizeTxRequest.class), any());
        receiveInputs();
        Transaction published = env.buyerSigns(env.lastSentTx(), env.buyersKey);
        env.walletsReceive(published, PENDING);

        ManualTimer.firePendingTimers();
        assertFalse(trade.hasFailed());
        delivery.get().onFault("Delivery acknowledgement was lost");

        assertFalse(trade.hasFailed());
        assertTrue(trade.isCompleted());
        assertEquals(published.getTxId().toString(), trade.getTxId());
    }

    @Test
    void acceptsTheMakersFinalizedTransactionAfterSendingTheSignature() {
        receiveInputs();
        Transaction finalized = env.buyerSigns(env.lastSentTx(), env.buyersKey);

        protocol.onDirectMessage(env.finalizedMessage(finalized), BUYER);

        assertEquals(finalized.getTxId().toString(), trade.getTxId());
        assertTrue(trade.isCompleted());
    }

    @ParameterizedTest
    @CsvSource({"true, true", "true, false", "false, true", "false, false"})
    void broadcastsTheVerifiedReplyWhenWalletsHoldOnlyPartialCopies(boolean btcHasPartial, boolean bsqHasPartial) {
        receiveInputs();
        Transaction partial = env.lastSentTx();
        Transaction finalized = env.buyerSigns(partial, env.buyersKey);
        partial.getConfidence().setConfidenceType(PENDING);
        when(env.btcWalletService.getTransaction(partial.getTxId())).thenReturn(btcHasPartial ? partial : null);
        when(env.bsqWalletService.getTransaction(partial.getTxId())).thenReturn(bsqHasPartial ? partial : null);
        Wallet btcWallet = mock(Wallet.class);
        when(env.btcWalletService.getWallet()).thenReturn(btcWallet);
        when(env.btcWalletService.getClonedTransaction(any())).thenReturn(finalized);
        when(env.provider.getWalletsManager()).thenReturn(new WalletsManager(env.btcWalletService,
                env.tradeWalletService, env.bsqWalletService, null));

        protocol.onDirectMessage(env.finalizedMessage(finalized), BUYER);

        var broadcast = ArgumentCaptor.forClass(Transaction.class);
        verify(env.bsqWalletService).broadcastTx(broadcast.capture(), any(), eq(1));
        assertArrayEquals(finalized.bitcoinSerialize(), broadcast.getValue().bitcoinSerialize());
        verify(btcWallet, times(btcHasPartial ? 0 : 1)).maybeCommitTx(same(finalized));
        assertFalse(trade.hasFailed());
    }

    @Test
    void skipsBroadcastWhenTheBsqWalletHasAConfirmedCopyWithoutWitnesses() {
        receiveInputs();
        Transaction finalized = env.buyerSigns(env.lastSentTx(), env.buyersKey);
        Transaction confirmed = withoutWitnesses(finalized);
        confirmed.getConfidence().setConfidenceType(BUILDING);
        when(env.bsqWalletService.getTransaction(confirmed.getTxId())).thenReturn(confirmed);
        when(env.provider.getWalletsManager()).thenReturn(new WalletsManager(env.btcWalletService,
                env.tradeWalletService, env.bsqWalletService, null));

        protocol.onDirectMessage(env.finalizedMessage(finalized), BUYER);

        verify(env.bsqWalletService, never()).broadcastTx(any(), any(), eq(1));
        assertTrue(trade.isCompleted());
        assertFalse(trade.hasFailed());
        verify(env.p2PService.getMailboxMessageService()).sendEncryptedMailboxMessage(any(), any(),
                argThat(message -> message instanceof AckMessage ack && ack.isSuccess() &&
                        ack.getSourceMsgClassName().equals(BsqSwapFinalizedTxMessage.class.getSimpleName())),
                any());
    }

    @Test
    void onlyWalletSettlementCompletesTheSwapAfterValidationFails() {
        receiveInputs();
        Transaction published = env.buyerSigns(env.lastSentTx(), env.buyersKey);
        protocol.onDirectMessage(env.finalizedMessage(env.lastSentTx()), BUYER);
        assertTrue(trade.hasFailed());
        var failedMessage = trade.getBsqSwapProtocolModel().getTradeMessage();

        protocol.onDirectMessage(env.finalizedMessage(published), BUYER);

        assertSame(failedMessage, trade.getBsqSwapProtocolModel().getTradeMessage());
        assertNull(trade.getTxId());

        // The desktop take-offer view sets this state when it displays a protocol error.
        trade.setState(BsqSwapTrade.State.FAILED);
        env.walletsReceive(published, PENDING);
        protocol.onDirectMessage(env.finalizedMessage(published), BUYER);

        assertSame(failedMessage, trade.getBsqSwapProtocolModel().getTradeMessage());
        assertEquals(published.getTxId().toString(), trade.getTxId());
        assertEquals(BsqSwapTrade.State.COMPLETED, trade.getTradeState());
        assertFalse(trade.hasFailed());
        assertEquals(0, env.numWatchedTxs());
    }

    private void receiveInputs() {
        receiveInputs(false);
    }

    private void receiveInputs(boolean legacyInput) {
        protocol.onDirectMessage(env.fromBuyer(env.txInputsMessage(env.newBuyersBsqInput(legacyInput, env.makerFee))),
                BUYER);
    }
}
