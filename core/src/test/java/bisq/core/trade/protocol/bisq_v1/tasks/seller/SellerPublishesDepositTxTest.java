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

package bisq.core.trade.protocol.bisq_v1.tasks.seller;

import bisq.core.btc.exceptions.TxBroadcastException;
import bisq.core.btc.listeners.AddressConfidenceListener;
import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.TradeWalletService;
import bisq.core.btc.wallet.TxBroadcaster;
import bisq.core.offer.Offer;
import bisq.core.locale.Res;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.SellerDepositTxService;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.TradeModel;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.statistics.ReferralIdService;
import bisq.core.trade.statistics.TradeStatistics3;

import bisq.network.p2p.P2PService;

import bisq.common.taskrunner.TaskRunner;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.PeerAddress;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionConfidence;
import org.bitcoinj.core.TransactionWitness;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.script.Script;
import org.bitcoinj.script.ScriptBuilder;

import java.net.InetAddress;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SellerPublishesDepositTxTest {
    @Test
    void fiatDepositIsNotBroadcastBeforeBuyerAccountValidation() {
        ProcessModel processModel = processModel(false, true);
        TaskResult result = runTask(trade(processModel));

        assertTrue(result.completed());
        assertNull(result.errorMessage());
        verify(processModel, never()).getTradeWalletService();
    }

    @Test
    void fiatDepositIsNotBroadcastBeforeDepositMessageDelivery() {
        ProcessModel processModel = processModel(true, false);
        TaskResult result = runTask(trade(processModel));

        assertTrue(result.completed());
        assertNull(result.errorMessage());
        verify(processModel, never()).getTradeWalletService();
    }

    @Test
    void fiatDepositIsBroadcastWhenBothGatesComplete() {
        ProcessModel processModel = processModel(true, true);
        Transaction depositTx = new Transaction(MainNetParams.get());
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);

        TaskResult result = runTask(trade(processModel));

        assertFalse(result.completed());
        assertNull(result.errorMessage());
        verify(tradeWalletService).broadcastTx(same(depositTx), any(TxBroadcaster.Callback.class));
    }

    @Test
    void fiatDepositIsNotBroadcastDuringAHold() {
        ProcessModel processModel = processModel(true, true);
        Trade trade = trade(processModel);
        when(trade.holdStep()).thenReturn(true);
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));
        Res.setup();

        TaskResult result = runTask(trade);

        // The user sees why the trade waits and can move it to the failed trades
        verify(trade).setHoldError(Res.get("trade.hold.SECURITY_ADVISORY_WAITS"));

        assertTrue(result.completed());
        assertNull(result.errorMessage());
        verify(processModel, never()).getTradeWalletService();
    }

    // The buyer has the deposit tx already
    @Test
    void cryptoDepositIsBroadcastDuringAHold() {
        ProcessModel processModel = processModel(true, true);
        Transaction depositTx = new Transaction(MainNetParams.get());
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        Trade trade = trade(processModel, false);
        when(trade.holdStep()).thenReturn(true);

        runTask(trade);

        verify(tradeWalletService).broadcastTx(same(depositTx), any(TxBroadcaster.Callback.class));
    }

    @Test
    void anOverlappingCryptoTaskRunnerDoesNotBroadcastTheDepositASecondTime() {
        ProcessModel processModel = processModel(true, true);
        Transaction depositTx = new Transaction(MainNetParams.get());
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        when(processModel.getBtcWalletService()).thenReturn(mock(BtcWalletService.class));
        Trade trade = trade(processModel, false);

        when(trade.hasFailed()).thenReturn(true);
        when(trade.getErrorMessage()).thenReturn("Timeout reached. Protocol did not complete in 120 sec.");

        // The callback of the first broadcast stays pending, so the trade phase does not advance yet.
        TaskResult firstResult = runTask(trade);
        TaskResult overlappingResult = runTask(trade);

        assertTrue(overlappingResult.completed());
        assertNull(overlappingResult.errorMessage());
        ArgumentCaptor<TxBroadcaster.Callback> callback = ArgumentCaptor.forClass(TxBroadcaster.Callback.class);
        verify(tradeWalletService).broadcastTx(same(depositTx), callback.capture());

        callback.getValue().onSuccess(depositTx);

        assertTrue(firstResult.completed());
        verify(trade).applyDepositTx(same(depositTx));
        verify(trade).setErrorMessage(null);

        // The callback releases the guard. The mock deliberately keeps the persisted phase unpublished so a third
        // task proves that publication can be retried after the in-flight operation ended.
        runTask(trade);
        verify(tradeWalletService, times(2)).broadcastTx(same(depositTx), any(TxBroadcaster.Callback.class));
    }

    @Test
    void aFailedBroadcastReleasesTheGuardSoPublicationCanBeRetried() {
        ProcessModel processModel = processModel(true, true);
        Transaction depositTx = new Transaction(MainNetParams.get());
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        Trade trade = trade(processModel);

        runTask(trade);
        ArgumentCaptor<TxBroadcaster.Callback> callback = ArgumentCaptor.forClass(TxBroadcaster.Callback.class);
        verify(tradeWalletService).broadcastTx(same(depositTx), callback.capture());
        callback.getValue().onFailure(new TxBroadcastException("broadcast failed"));

        runTask(trade);

        verify(tradeWalletService, times(2)).broadcastTx(same(depositTx), any(TxBroadcaster.Callback.class));
    }

    @Test
    void aBroadcastWhichThrowsReleasesTheGuardSoPublicationCanBeRetried() {
        ProcessModel processModel = processModel(true, true);
        Transaction depositTx = new Transaction(MainNetParams.get());
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        doThrow(new IllegalStateException("The wallet is not ready")).doNothing()
                .when(tradeWalletService).broadcastTx(any(), any());
        Trade trade = trade(processModel);

        assertNotNull(runTask(trade).errorMessage());
        assertNull(runTask(trade).errorMessage());

        verify(tradeWalletService, times(2)).broadcastTx(same(depositTx), any(TxBroadcaster.Callback.class));
    }

    // Peers can announce the tx of our own broadcast before the broadcaster has called back
    @Test
    void theOwnPendingBroadcastIsNotTakenForAPublicationByTheBuyer() {
        ProcessModel processModel = processModel(true, true);
        Transaction depositTx = depositTxWithOutput();
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        when(btcWalletService.getParams()).thenReturn(MainNetParams.get());
        when(tradeWalletService.getWalletTx(depositTx.getTxId())).thenReturn(depositTx);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        Trade trade = trade(processModel);
        runTask(trade);
        ArgumentCaptor<AddressConfidenceListener> listener = ArgumentCaptor.forClass(AddressConfidenceListener.class);
        verify(btcWalletService).addAddressConfidenceListener(listener.capture());
        ArgumentCaptor<TxBroadcaster.Callback> callback = ArgumentCaptor.forClass(TxBroadcaster.Callback.class);
        verify(tradeWalletService).broadcastTx(same(depositTx), callback.capture());
        TransactionConfidence confidence = new TransactionConfidence(depositTx.getTxId());
        confidence.setConfidenceType(TransactionConfidence.ConfidenceType.PENDING);
        confidence.setSource(TransactionConfidence.Source.NETWORK);

        listener.getValue().onTransactionConfidenceChanged(confidence);
        verify(trade, never()).applyDepositTx(any());

        callback.getValue().onFailure(new TxBroadcastException("broadcast failed"));
        listener.getValue().onTransactionConfidenceChanged(confidence);
        verify(trade).applyDepositTx(same(depositTx));
    }

    // The protocol and two of its tasks start the watch
    @Test
    void theDepositIsNotWatchedTwiceAtTheSameTime() {
        ProcessModel processModel = processModel(false, true);
        Transaction depositTx = depositTxWithOutput();
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        when(btcWalletService.getParams()).thenReturn(MainNetParams.get());
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(processModel.getTradeWalletService()).thenReturn(mock(TradeWalletService.class));
        Trade trade = trade(processModel);

        runTask(trade);
        runTask(trade);
        ArgumentCaptor<AddressConfidenceListener> listener = ArgumentCaptor.forClass(AddressConfidenceListener.class);
        verify(btcWalletService).addAddressConfidenceListener(listener.capture());

        // The mock keeps the phase unpublished, so a third task proves that the end of the watch allows a new one
        TransactionConfidence confidence = new TransactionConfidence(depositTx.getTxId());
        confidence.setConfidenceType(TransactionConfidence.ConfidenceType.BUILDING);
        listener.getValue().onTransactionConfidenceChanged(confidence);
        runTask(trade);
        verify(btcWalletService, times(2)).addAddressConfidenceListener(any());
    }

    @Test
    void concurrentValidationErrorDuringBroadcastIsPreserved() {
        Res.setup();
        ProcessModel processModel = processModel(true, true);
        Transaction depositTx = new Transaction(MainNetParams.get());
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        when(processModel.getBtcWalletService()).thenReturn(mock(BtcWalletService.class));
        Trade trade = trade(processModel, false);

        runTask(trade);
        ArgumentCaptor<TxBroadcaster.Callback> callback = ArgumentCaptor.forClass(TxBroadcaster.Callback.class);
        verify(tradeWalletService).broadcastTx(same(depositTx), callback.capture());

        // An unrelated concurrent task fails while the deposit broadcast is in flight
        when(trade.hasFailed()).thenReturn(true);
        when(trade.getErrorMessage()).thenReturn("Hash of payment account is invalid");

        callback.getValue().onSuccess(depositTx);

        verify(trade).applyDepositTx(same(depositTx));
        verify(trade, never()).setErrorMessage(null);
    }

    // The user can move the trade to the failed trades while the seller still waits to publish the deposit
    @Test
    void aFailedTradeIsReopenedOnceTheSellerHasPublishedTheDeposit() {
        ProcessModel processModel = processModel(true, true);
        Transaction depositTx = new Transaction(MainNetParams.get());
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        when(processModel.getBtcWalletService()).thenReturn(mock(BtcWalletService.class));
        Trade trade = trade(processModel);
        runTask(trade);
        ArgumentCaptor<TxBroadcaster.Callback> callback = ArgumentCaptor.forClass(TxBroadcaster.Callback.class);
        verify(tradeWalletService).broadcastTx(same(depositTx), callback.capture());
        verify(processModel.getTradeManager(), never()).reopenIfFailed(trade);

        callback.getValue().onSuccess(depositTx);

        verify(processModel.getTradeManager()).reopenIfFailed(trade);
    }

    @Test
    void heldFiatDepositWatcherDetectsPeerBroadcastAndClearsHoldError() {
        Res.setup();
        ProcessModel processModel = processModel(true, true);
        Transaction depositTx = depositTxWithOutput();
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        when(btcWalletService.getParams()).thenReturn(MainNetParams.get());
        when(tradeWalletService.getWalletTx(depositTx.getTxId())).thenReturn(depositTx);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        Trade trade = trade(processModel, true);
        when(trade.holdStep()).thenReturn(true);
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.BANNED));
        String holdError = TradeHold.BANNED.getDescription(trade);
        when(trade.hasFailed()).thenReturn(true);
        when(trade.getErrorMessage()).thenReturn(holdError);
        when(trade.isHoldError()).thenReturn(true);
        doAnswer(invocation -> {
            when(trade.isDepositPublished()).thenReturn(true);
            return null;
        }).when(trade).setState(Trade.State.SELLER_PUBLISHED_DEPOSIT_TX);

        runTask(trade);

        ArgumentCaptor<AddressConfidenceListener> listenerCaptor =
                ArgumentCaptor.forClass(AddressConfidenceListener.class);
        verify(btcWalletService).addAddressConfidenceListener(listenerCaptor.capture());

        TransactionConfidence confidence = new TransactionConfidence(depositTx.getTxId());
        confidence.setConfidenceType(TransactionConfidence.ConfidenceType.PENDING);
        confidence.setSource(TransactionConfidence.Source.NETWORK);
        listenerCaptor.getValue().onTransactionConfidenceChanged(confidence);

        verify(trade).applyDepositTx(same(depositTx));
        verify(trade).setState(Trade.State.SELLER_PUBLISHED_DEPOSIT_TX);
        verify(trade).setErrorMessage(null);
        verify(btcWalletService).swapTradeEntryToAvailableEntry("offer-id", AddressEntry.Context.RESERVED_FOR_TRADE);
        verify(btcWalletService).removeAddressConfidenceListener(same(listenerCaptor.getValue()));
        verify(processModel.getTradeManager()).reopenIfFailed(trade);
    }

    @Test
    void heldFiatDepositWatcherAppliesAlreadyConfirmedDepositOnStartup() {
        Res.setup();
        ProcessModel processModel = processModel(true, true);
        Transaction depositTx = depositTxWithOutput();
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        TransactionConfidence confidence = new TransactionConfidence(depositTx.getTxId());
        confidence.setConfidenceType(TransactionConfidence.ConfidenceType.BUILDING);
        when(btcWalletService.getParams()).thenReturn(MainNetParams.get());
        when(btcWalletService.getConfidenceForAddress(any())).thenReturn(confidence);
        when(tradeWalletService.getWalletTx(depositTx.getTxId())).thenReturn(depositTx);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        Trade trade = trade(processModel, true);
        AtomicBoolean depositConfirmed = new AtomicBoolean(false);
        when(trade.isDepositConfirmed()).thenAnswer(invocation -> depositConfirmed.get());
        doAnswer(invocation -> {
            depositConfirmed.set(true);
            return null;
        }).when(trade).applyDepositTx(same(depositTx));
        when(trade.hasFailed()).thenReturn(true);
        String holdError = TradeHold.SECURITY_ADVISORY_WAITS.getDescription(trade);
        when(trade.getErrorMessage()).thenReturn(holdError);
        when(trade.isHoldError()).thenReturn(true);

        processModel.getTradeManager().getSellerDepositTxService().watchFinalizedDepositTx(trade);

        ArgumentCaptor<AddressConfidenceListener> listenerCaptor =
                ArgumentCaptor.forClass(AddressConfidenceListener.class);
        verify(btcWalletService).addAddressConfidenceListener(listenerCaptor.capture());
        verify(btcWalletService).removeAddressConfidenceListener(same(listenerCaptor.getValue()));
        verify(trade).applyDepositTx(same(depositTx));
        verify(trade, never()).setState(Trade.State.SELLER_PUBLISHED_DEPOSIT_TX);
        verify(trade).setErrorMessage(null);
    }

    @Test
    void fiatPublishTaskCompletesWithoutBroadcastWhenWatcherObservesConfirmedDeposit() {
        Res.setup();
        ProcessModel processModel = processModel(true, true);
        Transaction depositTx = depositTxWithOutput();
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        TransactionConfidence confidence = new TransactionConfidence(depositTx.getTxId());
        confidence.setConfidenceType(TransactionConfidence.ConfidenceType.BUILDING);
        when(btcWalletService.getParams()).thenReturn(MainNetParams.get());
        when(btcWalletService.getConfidenceForAddress(any())).thenReturn(confidence);
        when(tradeWalletService.getWalletTx(depositTx.getTxId())).thenReturn(depositTx);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        Trade trade = trade(processModel, true);
        AtomicBoolean depositPublished = new AtomicBoolean(false);
        AtomicBoolean depositConfirmed = new AtomicBoolean(false);
        when(trade.isDepositPublished()).thenAnswer(invocation -> depositPublished.get());
        when(trade.isDepositConfirmed()).thenAnswer(invocation -> depositConfirmed.get());
        doAnswer(invocation -> {
            depositPublished.set(true);
            depositConfirmed.set(true);
            return null;
        }).when(trade).applyDepositTx(same(depositTx));

        TaskResult result = runTask(trade);

        assertTrue(result.completed());
        assertNull(result.errorMessage());
        verify(trade, times(1)).applyDepositTx(same(depositTx));
        verify(trade, never()).setState(Trade.State.SELLER_PUBLISHED_DEPOSIT_TX);
        verify(tradeWalletService, never()).broadcastTx(any(), any());
    }

    @Test
    void fiatDepositWatcherRegistersBeforeAccountValidationAndDetectsPeerBroadcast() {
        Res.setup();
        ProcessModel processModel = processModel(false, true);
        Transaction depositTx = depositTxWithOutput();
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        when(btcWalletService.getParams()).thenReturn(MainNetParams.get());
        when(tradeWalletService.getWalletTx(depositTx.getTxId())).thenReturn(depositTx);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        Trade trade = trade(processModel, true);

        TaskResult result = runTask(trade);

        assertTrue(result.completed());
        verify(tradeWalletService, never()).broadcastTx(any(), any());
        ArgumentCaptor<AddressConfidenceListener> listenerCaptor =
                ArgumentCaptor.forClass(AddressConfidenceListener.class);
        verify(btcWalletService).addAddressConfidenceListener(listenerCaptor.capture());

        TransactionConfidence confidence = new TransactionConfidence(depositTx.getTxId());
        confidence.setConfidenceType(TransactionConfidence.ConfidenceType.PENDING);
        confidence.setSource(TransactionConfidence.Source.NETWORK);
        listenerCaptor.getValue().onTransactionConfidenceChanged(confidence);

        verify(trade).applyDepositTx(same(depositTx));
        verify(trade).setState(Trade.State.SELLER_PUBLISHED_DEPOSIT_TX);
        verify(btcWalletService).removeAddressConfidenceListener(same(listenerCaptor.getValue()));
    }

    @Test
    void localWalletCommitPendingConfidenceDoesNotSuppressRetryAfterBroadcastFailure() {
        Res.setup();
        ProcessModel processModel = processModel(true, true);
        Transaction depositTx = depositTxWithOutput();
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        TransactionConfidence localCommit = new TransactionConfidence(depositTx.getTxId());
        localCommit.setConfidenceType(TransactionConfidence.ConfidenceType.PENDING);
        localCommit.setSource(TransactionConfidence.Source.SELF);
        when(btcWalletService.getParams()).thenReturn(MainNetParams.get());
        when(btcWalletService.getConfidenceForAddress(any())).thenReturn(localCommit);
        when(tradeWalletService.getWalletTx(depositTx.getTxId())).thenReturn(depositTx);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        Trade trade = trade(processModel, true);

        // First attempt: TxBroadcaster commits locally (Source.SELF, 0 peers) and peer broadcast fails
        runTask(trade);
        ArgumentCaptor<AddressConfidenceListener> listenerCaptor =
                ArgumentCaptor.forClass(AddressConfidenceListener.class);
        verify(btcWalletService).addAddressConfidenceListener(listenerCaptor.capture());
        ArgumentCaptor<TxBroadcaster.Callback> firstCallback = ArgumentCaptor.forClass(TxBroadcaster.Callback.class);
        verify(tradeWalletService, times(1)).broadcastTx(same(depositTx), firstCallback.capture());

        // Local commit confidence event while broadcast is in flight must not mark trade published
        listenerCaptor.getValue().onTransactionConfidenceChanged(localCommit);
        verify(trade, never()).applyDepositTx(any());

        firstCallback.getValue().onFailure(new TxBroadcastException("broadcast failed"));

        // Retry (and restart with fresh ProcessModel) must still broadcast despite Source.SELF PENDING tx in wallet
        ProcessModel restartedProcessModel = processModel(true, true);
        when(restartedProcessModel.getDepositTx()).thenReturn(depositTx);
        when(restartedProcessModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(restartedProcessModel.getTradeWalletService()).thenReturn(tradeWalletService);
        Trade restartedTrade = trade(restartedProcessModel, true);

        runTask(restartedTrade);
        verify(restartedTrade, never()).applyDepositTx(any());
        verify(tradeWalletService, times(2)).broadcastTx(same(depositTx), any(TxBroadcaster.Callback.class));
    }

    // Anyone who knows the deposit address can pay to it
    @Test
    void anotherTransactionToTheDepositAddressIsNotTakenForTheDeposit() {
        Transaction depositTx = depositTxWithOutput();
        TransactionConfidence otherTx = new TransactionConfidence(depositTxWithOutput().getTxId());
        otherTx.setConfidenceType(TransactionConfidence.ConfidenceType.BUILDING);

        verify(observe(depositTx, otherTx, depositTx), never()).applyDepositTx(any());
    }

    // After a restart, the wallet does not know anymore from where it got the transaction
    @Test
    void aDepositWhichPeersHaveAnnouncedIsApplied() {
        Transaction depositTx = depositTxWithOutput();
        TransactionConfidence confidence = new TransactionConfidence(depositTx.getTxId());
        confidence.setConfidenceType(TransactionConfidence.ConfidenceType.PENDING);
        confidence.setSource(TransactionConfidence.Source.UNKNOWN);
        confidence.markBroadcastBy(new PeerAddress(MainNetParams.get(), InetAddress.getLoopbackAddress()));

        verify(observe(depositTx, confidence, depositTx)).applyDepositTx(same(depositTx));
    }

    // The tx ID does not cover the witnesses. A node checks them before it mines the tx, but a peer can relay any.
    @Test
    void aCopyOfTheDepositWithOtherSignaturesCountsOnlyInABlock() {
        Transaction depositTx = depositTxWithWitness(1);
        Transaction copy = depositTxWithWitness(2);
        copy.clearOutputs();
        copy.addOutput(depositTx.getOutput(0));
        assertEquals(depositTx.getTxId(), copy.getTxId());
        TransactionConfidence confidence = new TransactionConfidence(depositTx.getTxId());
        confidence.setConfidenceType(TransactionConfidence.ConfidenceType.PENDING);
        confidence.setSource(TransactionConfidence.Source.NETWORK);
        verify(observe(depositTx, confidence, copy), never()).applyDepositTx(any());
        verify(observe(depositTx, confidence, null), never()).applyDepositTx(any());

        confidence.setConfidenceType(TransactionConfidence.ConfidenceType.BUILDING);
        verify(observe(depositTx, confidence, copy)).applyDepositTx(same(copy));
    }

    private static Trade observe(Transaction depositTx, TransactionConfidence confidence, Transaction walletTx) {
        ProcessModel processModel = processModel(false, true);
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        when(btcWalletService.getParams()).thenReturn(MainNetParams.get());
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        when(tradeWalletService.getWalletTx(depositTx.getTxId())).thenReturn(walletTx);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        Trade trade = trade(processModel, true);
        processModel.getTradeManager().getSellerDepositTxService().watchFinalizedDepositTx(trade);
        ArgumentCaptor<AddressConfidenceListener> listener = ArgumentCaptor.forClass(AddressConfidenceListener.class);
        verify(btcWalletService).addAddressConfidenceListener(listener.capture());
        listener.getValue().onTransactionConfidenceChanged(confidence);
        return trade;
    }

    @Test
    void lateBroadcastFailureIsIgnoredAfterIndependentBlockConfirmation() {
        Res.setup();
        ProcessModel processModel = processModel(true, true);
        Transaction depositTx = depositTxWithOutput();
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        when(btcWalletService.getParams()).thenReturn(MainNetParams.get());
        when(tradeWalletService.getWalletTx(depositTx.getTxId())).thenReturn(depositTx);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        Trade trade = trade(processModel, true);
        AtomicBoolean published = new AtomicBoolean(false);
        AtomicBoolean confirmed = new AtomicBoolean(false);
        when(trade.isDepositPublished()).thenAnswer(invocation -> published.get());
        when(trade.isDepositConfirmed()).thenAnswer(invocation -> confirmed.get());
        doAnswer(invocation -> {
            published.set(true);
            confirmed.set(true);
            return null;
        }).when(trade).applyDepositTx(same(depositTx));

        TaskResult result = runTask(trade);
        ArgumentCaptor<AddressConfidenceListener> listenerCaptor =
                ArgumentCaptor.forClass(AddressConfidenceListener.class);
        verify(btcWalletService).addAddressConfidenceListener(listenerCaptor.capture());
        ArgumentCaptor<TxBroadcaster.Callback> callback = ArgumentCaptor.forClass(TxBroadcaster.Callback.class);
        verify(tradeWalletService).broadcastTx(same(depositTx), callback.capture());

        // Deposit confirms in a block while local broadcast is still pending
        TransactionConfidence building = new TransactionConfidence(depositTx.getTxId());
        building.setConfidenceType(TransactionConfidence.ConfidenceType.BUILDING);
        listenerCaptor.getValue().onTransactionConfidenceChanged(building);
        verify(trade).applyDepositTx(same(depositTx));

        // Late broadcast failure must not overwrite confirmed trade with an error
        callback.getValue().onFailure(new TxBroadcastException("late failure"));
        assertTrue(result.completed());
        assertNull(result.errorMessage());
    }

    @Test
    void priorDepositTaskErrorClearsAfterRestartWhileUnrelatedTaskErrorStays() {
        Res.setup();
        ProcessModel firstProcessModel = processModel(true, true);
        Transaction depositTx = new Transaction(MainNetParams.get());
        TradeWalletService firstWalletService = mock(TradeWalletService.class);
        when(firstProcessModel.getDepositTx()).thenReturn(depositTx);
        when(firstProcessModel.getTradeWalletService()).thenReturn(firstWalletService);
        Trade firstTrade = trade(firstProcessModel, false);

        TaskResult failedResult = runTask(firstTrade);
        ArgumentCaptor<TxBroadcaster.Callback> firstCallback = ArgumentCaptor.forClass(TxBroadcaster.Callback.class);
        verify(firstWalletService).broadcastTx(same(depositTx), firstCallback.capture());
        firstCallback.getValue().onFailure(new TxBroadcastException("broadcast failed"));

        // Fresh ProcessModel simulates restart with persisted SellerPublishesDepositTx error
        ProcessModel restartedProcessModel = processModel(true, true);
        TradeWalletService restartedWalletService = mock(TradeWalletService.class);
        when(restartedProcessModel.getDepositTx()).thenReturn(depositTx);
        when(restartedProcessModel.getTradeWalletService()).thenReturn(restartedWalletService);
        when(restartedProcessModel.getBtcWalletService()).thenReturn(mock(BtcWalletService.class));
        Trade restartedTrade = trade(restartedProcessModel, false);
        when(restartedTrade.hasFailed()).thenReturn(true);
        when(restartedTrade.getErrorMessage()).thenReturn(failedResult.errorMessage());

        runTask(restartedTrade);
        ArgumentCaptor<TxBroadcaster.Callback> retryCallback = ArgumentCaptor.forClass(TxBroadcaster.Callback.class);
        verify(restartedWalletService).broadcastTx(same(depositTx), retryCallback.capture());
        retryCallback.getValue().onSuccess(depositTx);

        verify(restartedTrade).setErrorMessage(null);

        // The error of the task before, which sends the deposit tx to the buyer
        when(restartedTrade.getErrorMessage()).thenReturn(
                "An error occurred at task: SellerSendsDepositTxAndDelayedPayoutTxMessage\nNo ACK message");
        runTask(restartedTrade);
        verify(restartedWalletService, times(2)).broadcastTx(same(depositTx), retryCallback.capture());
        retryCallback.getValue().onSuccess(depositTx);
        verify(restartedTrade, times(2)).setErrorMessage(null);

        // Fresh ProcessModel with an unrelated persisted task error must preserve it
        ProcessModel unrelatedProcessModel = processModel(true, true);
        TradeWalletService unrelatedWalletService = mock(TradeWalletService.class);
        when(unrelatedProcessModel.getDepositTx()).thenReturn(depositTx);
        when(unrelatedProcessModel.getTradeWalletService()).thenReturn(unrelatedWalletService);
        when(unrelatedProcessModel.getBtcWalletService()).thenReturn(mock(BtcWalletService.class));
        Trade unrelatedTrade = trade(unrelatedProcessModel, false);
        when(unrelatedTrade.hasFailed()).thenReturn(true);
        when(unrelatedTrade.getErrorMessage()).thenReturn(
                "An error occurred at task: SellerProcessShareBuyerPaymentAccountMessage\nHash mismatch");

        runTask(unrelatedTrade);
        ArgumentCaptor<TxBroadcaster.Callback> unrelatedCallback = ArgumentCaptor.forClass(TxBroadcaster.Callback.class);
        verify(unrelatedWalletService).broadcastTx(same(depositTx), unrelatedCallback.capture());
        unrelatedCallback.getValue().onSuccess(depositTx);

        verify(unrelatedTrade, never()).setErrorMessage(null);
    }

    // After the broadcast of the seller the next task publishes the trade statistics. A deposit which the buyer has
    // published while the seller waited can be applied outside of a task run.
    @Test
    void aDepositWhichTheBuyerHasPublishedGetsItsTradeStatistics() {
        ProcessModel processModel = processModel(false, true);
        Transaction depositTx = depositTxWithOutput();
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        when(btcWalletService.getParams()).thenReturn(MainNetParams.get());
        when(tradeWalletService.getWalletTx(depositTx.getTxId())).thenReturn(depositTx);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        P2PService p2PService = mock(P2PService.class);
        when(processModel.getP2PService()).thenReturn(p2PService);
        ReferralIdService referralIdService = mock(ReferralIdService.class);
        when(referralIdService.getOptionalReferralId()).thenReturn(Optional.empty());
        when(processModel.getReferralIdService()).thenReturn(referralIdService);
        Trade trade = trade(processModel, true);
        doAnswer(invocation -> when(trade.getDepositTx()).thenReturn(depositTx)).when(trade).applyDepositTx(depositTx);
        runTask(trade);
        ArgumentCaptor<AddressConfidenceListener> listenerCaptor =
                ArgumentCaptor.forClass(AddressConfidenceListener.class);
        verify(btcWalletService).addAddressConfidenceListener(listenerCaptor.capture());
        TransactionConfidence confidence = new TransactionConfidence(depositTx.getTxId());
        confidence.setConfidenceType(TransactionConfidence.ConfidenceType.PENDING);
        confidence.setSource(TransactionConfidence.Source.NETWORK);
        TradeStatistics3 tradeStatistics = mock(TradeStatistics3.class);
        when(tradeStatistics.isValid()).thenReturn(true);

        try (MockedStatic<TradeStatistics3> statistics = mockStatic(TradeStatistics3.class)) {
            statistics.when(() -> TradeStatistics3.from(trade, null, false)).thenReturn(tradeStatistics);
            listenerCaptor.getValue().onTransactionConfidenceChanged(confidence);
        }

        verify(trade).applyDepositTx(same(depositTx));
        verify(p2PService).addPersistableNetworkPayload(tradeStatistics, true);
    }

    private static Transaction depositTxWithOutput() {
        Transaction depositTx = new Transaction(MainNetParams.get());
        depositTx.addOutput(Coin.valueOf(10_000),
                ScriptBuilder.createP2WPKHOutputScript(new ECKey().getPubKeyHash()));
        return depositTx;
    }

    private static Transaction depositTxWithWitness(int witness) {
        Transaction depositTx = depositTxWithOutput();
        depositTx.addInput(Sha256Hash.ZERO_HASH, 0, new Script(new byte[0]));
        TransactionWitness transactionWitness = new TransactionWitness(1);
        transactionWitness.setPush(0, new byte[]{(byte) witness});
        depositTx.getInput(0).setWitness(transactionWitness);
        return depositTx;
    }

    private static ProcessModel processModel(boolean accountValidated, boolean messageDelivered) {
        ProcessModel processModel = mock(ProcessModel.class);
        when(processModel.isBuyerPaymentAccountValidated()).thenReturn(accountValidated);
        when(processModel.isDepositTxAndDelayedPayoutTxMessageDelivered()).thenReturn(messageDelivered);
        TradeManager tradeManager = mock(TradeManager.class);
        when(tradeManager.getSellerDepositTxService()).thenReturn(new SellerDepositTxService());
        when(processModel.getTradeManager()).thenReturn(tradeManager);
        return processModel;
    }

    private static Trade trade(ProcessModel processModel) {
        return trade(processModel, true);
    }

    private static Trade trade(ProcessModel processModel, boolean isFiatOffer) {
        Offer offer = mock(Offer.class);
        when(offer.isFiatOffer()).thenReturn(isFiatOffer);
        when(offer.getId()).thenReturn("offer-id");
        when(processModel.getOffer()).thenReturn(offer);
        Trade trade = mock(Trade.class);
        when(trade.getOffer()).thenReturn(offer);
        when(trade.getProcessModel()).thenReturn(processModel);
        return trade;
    }

    @SuppressWarnings("unchecked")
    private static TaskResult runTask(Trade trade) {
        AtomicBoolean completed = new AtomicBoolean();
        AtomicReference<String> errorMessage = new AtomicReference<>();
        TaskRunner<TradeModel> taskRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                () -> completed.set(true),
                errorMessage::set);
        taskRunner.addTasks(SellerPublishesDepositTx.class);
        taskRunner.run();
        return new TaskResult(completed, errorMessage);
    }

    private record TaskResult(AtomicBoolean completedState, AtomicReference<String> errorMessageState) {
        private boolean completed() {
            return completedState.get();
        }

        private String errorMessage() {
            return errorMessageState.get();
        }
    }
}
