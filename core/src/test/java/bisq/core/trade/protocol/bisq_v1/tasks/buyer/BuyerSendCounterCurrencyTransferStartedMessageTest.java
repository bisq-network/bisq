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

package bisq.core.trade.protocol.bisq_v1.tasks.buyer;

import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.network.MessageState;
import bisq.core.payment.payload.PaymentAccountPayload;
import bisq.core.testutil.ManualTimer;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.TradeModel;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.protocol.bisq_v1.model.TradingPeer;

import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.SendMailboxMessageListener;
import bisq.network.p2p.mailbox.MailboxMessageService;

import bisq.common.FrameRateTimer;
import bisq.common.Timer;
import bisq.common.UserThread;
import bisq.common.crypto.Encryption;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.Sig;
import bisq.common.taskrunner.TaskRunner;

import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ChangeListener;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Covers the short-circuit in BuyerSendCounterCurrencyTransferStartedMessage#run:
 * when the seller's ACK was already processed while no task instance was listening
 * (it can arrive after a restart, before the task is re-created at startup), the
 * task must not send again but only apply the BUYER_SAW_ARRIVED state transition
 * the ACK would have triggered.
 */
public class BuyerSendCounterCurrencyTransferStartedMessageTest {

    private Trade trade;
    private ProcessModel processModel;
    private ObjectProperty<MessageState> paymentStartedMessageState;
    private final AtomicBoolean completed = new AtomicBoolean();
    private final AtomicReference<String> errorMessage = new AtomicReference<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    public void setUp() {
        trade = mock(Trade.class);
        processModel = mock(ProcessModel.class);
        ProcessModel realState = new ProcessModel("offer-id", "account-id",
                new PubKeyRing(Sig.generateKeyPair().getPublic(), Encryption.generateKeyPair().getPublic()));
        paymentStartedMessageState = realState.getPaymentStartedMessageStateProperty();

        when(trade.getProcessModel()).thenReturn(processModel);
        when(processModel.getPaymentStartedMessageStateProperty()).thenReturn(paymentStartedMessageState);
        when(processModel.getTradeManager()).thenReturn(mock(TradeManager.class));
        when(processModel.startPaymentStartedAttempt()).thenAnswer(invocation -> realState.startPaymentStartedAttempt());
        when(processModel.isCurrentPaymentStartedAttempt(anyInt())).thenAnswer(
                invocation -> realState.isCurrentPaymentStartedAttempt(invocation.getArgument(0)));
        doAnswer(invocation -> {
            realState.setPaymentStartedResendTimer(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(processModel).setPaymentStartedResendTimer(anyInt(), any(Timer.class));
        doAnswer(invocation -> {
            realState.stopPaymentStartedResendTimer(invocation.getArgument(0));
            return null;
        }).when(processModel).stopPaymentStartedResendTimer(anyInt());
        doAnswer(invocation -> {
            realState.replacePaymentStartedAckListener(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(processModel).replacePaymentStartedAckListener(anyInt(), any());
        doAnswer(invocation -> {
            realState.clearPaymentStartedAttempt(invocation.getArgument(0));
            return null;
        }).when(processModel).clearPaymentStartedAttempt(anyInt());
    }

    @SuppressWarnings("unchecked")
    private void runTask() {
        // same unchecked narrowing as TradeTaskRunner: tasks declare (TaskRunner, Trade)
        // constructors, so the runner must look them up with Trade.class
        TaskRunner<TradeModel> taskRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                () -> completed.set(true),
                errorMessage::set);
        taskRunner.addTasks(BuyerSendCounterCurrencyTransferStartedMessage.class);
        taskRunner.run();
    }

    @Test
    public void alreadyAcknowledgedMessageIsNotSentAgainButStateIsApplied() {
        paymentStartedMessageState.set(MessageState.ACKNOWLEDGED);

        runTask();

        verify(trade).setStateIfValidTransitionTo(Trade.State.BUYER_SAW_ARRIVED_FIAT_PAYMENT_INITIATED_MSG);
        // no send attempt: the wallet (payout address lookup for the message) is never touched
        verify(processModel, never()).getBtcWalletService();
        assertTrue(completed.get());
        assertNull(errorMessage.get());
    }

    @Test
    public void withoutAckTheSendPathIsTaken() {
        paymentStartedMessageState.set(MessageState.SENT);

        runTask();

        // the send path is attempted (and fails in this stripped-down environment,
        // proving the task did not short-circuit) and no ACK state transition happens
        verify(trade, never()).setStateIfValidTransitionTo(any());
        verify(processModel).getBtcWalletService();
        assertFalse(completed.get());
        assertNotNull(errorMessage.get());
    }

    @AfterEach
    public void tearDown() {
        UserThread.setTimerClass(FrameRateTimer.class);
        ManualTimer.clear();
    }

    @Test
    public void keepsObservingAckWhenResendTimerFiresDuringHold() throws Exception {
        UserThread.setTimerClass(ManualTimer.class);
        when(trade.holdStep()).thenReturn(true);
        @SuppressWarnings("unchecked")
        TaskRunner<TradeModel> taskRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                () -> completed.set(true),
                errorMessage::set);
        BuyerSendCounterCurrencyTransferStartedMessage task =
                new BuyerSendCounterCurrencyTransferStartedMessage((TaskRunner<Trade>) (TaskRunner<?>) taskRunner, trade);

        Method tryToSendAgainLater = BuyerSendCounterCurrencyTransferStartedMessage.class
                .getDeclaredMethod("tryToSendAgainLater");
        tryToSendAgainLater.setAccessible(true);
        tryToSendAgainLater.invoke(task);

        // Resend timer fires during hold: outbound send is skipped, but ACK listener remains registered
        ManualTimer.latest().fire();
        verify(processModel, never()).getBtcWalletService();
        verify(trade, never()).setStateIfValidTransitionTo(any());

        paymentStartedMessageState.set(MessageState.ACKNOWLEDGED);

        verify(trade).setStateIfValidTransitionTo(Trade.State.BUYER_SAW_ARRIVED_FIAT_PAYMENT_INITIATED_MSG);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void replacementTaskReplacesHeldAckListenerSoLateAckAppliesOnce() throws Exception {
        UserThread.setTimerClass(ManualTimer.class);
        when(trade.holdStep()).thenReturn(true);
        AtomicInteger completions = new AtomicInteger();

        TaskRunner<TradeModel> firstRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                completions::incrementAndGet,
                errorMessage::set);
        BuyerSendCounterCurrencyTransferStartedMessage firstTask =
                new BuyerSendCounterCurrencyTransferStartedMessage((TaskRunner<Trade>) (TaskRunner<?>) firstRunner, trade);

        Method tryToSendAgainLater = BuyerSendCounterCurrencyTransferStartedMessage.class
                .getDeclaredMethod("tryToSendAgainLater");
        tryToSendAgainLater.setAccessible(true);
        tryToSendAgainLater.invoke(firstTask);
        ManualTimer.latest().fire();

        // A second hold cycle starts and replaces the first task's listener
        TaskRunner<TradeModel> secondRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                completions::incrementAndGet,
                errorMessage::set);
        BuyerSendCounterCurrencyTransferStartedMessage secondTask =
                new BuyerSendCounterCurrencyTransferStartedMessage((TaskRunner<Trade>) (TaskRunner<?>) secondRunner, trade);
        tryToSendAgainLater.invoke(secondTask);
        ManualTimer.latest().fire();

        // After the hold ends, a replacement task starts and registers its own ACK listener
        when(trade.holdStep()).thenReturn(false);
        TaskRunner<TradeModel> thirdRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                completions::incrementAndGet,
                errorMessage::set);
        BuyerSendCounterCurrencyTransferStartedMessage thirdTask =
                new BuyerSendCounterCurrencyTransferStartedMessage((TaskRunner<Trade>) (TaskRunner<?>) thirdRunner, trade);
        tryToSendAgainLater.invoke(thirdTask);

        paymentStartedMessageState.set(MessageState.ACKNOWLEDGED);

        verify(trade, times(1)).setStateIfValidTransitionTo(Trade.State.BUYER_SAW_ARRIVED_FIAT_PAYMENT_INITIATED_MSG);
        assertEquals(1, completions.get());

        // Subsequent ACK notifications must not trigger any retained listener
        paymentStartedMessageState.set(MessageState.SENT);
        paymentStartedMessageState.set(MessageState.ACKNOWLEDGED);
        verify(trade, times(1)).setStateIfValidTransitionTo(Trade.State.BUYER_SAW_ARRIVED_FIAT_PAYMENT_INITIATED_MSG);
        assertEquals(1, completions.get());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void replacementTaskRunRetiresEarlierHeldAckListenerImmediately() throws Exception {
        UserThread.setTimerClass(ManualTimer.class);
        when(trade.holdStep()).thenReturn(true);
        AtomicInteger completions = new AtomicInteger();

        TaskRunner<TradeModel> firstRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                completions::incrementAndGet,
                errorMessage::set);
        BuyerSendCounterCurrencyTransferStartedMessage firstTask =
                new BuyerSendCounterCurrencyTransferStartedMessage((TaskRunner<Trade>) (TaskRunner<?>) firstRunner, trade);
        Method tryToSendAgainLater = BuyerSendCounterCurrencyTransferStartedMessage.class
                .getDeclaredMethod("tryToSendAgainLater");
        tryToSendAgainLater.setAccessible(true);
        tryToSendAgainLater.invoke(firstTask);
        ManualTimer.latest().fire();

        // Replacement runs while ACK is already present: old listener must be retired before completing
        paymentStartedMessageState.set(MessageState.SENT);
        when(trade.holdStep()).thenReturn(false);
        runTask();

        // Even after replacement attempt failed in the stripped-down harness, old listener is gone
        paymentStartedMessageState.set(MessageState.ACKNOWLEDGED);
        assertEquals(0, completions.get());
        verify(trade, never()).setStateIfValidTransitionTo(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void supersededAttemptTimerAndLateCallbackCannotReclaimAckListener() throws Exception {
        UserThread.setTimerClass(ManualTimer.class);
        when(trade.holdStep()).thenReturn(false);
        AtomicInteger aCompletions = new AtomicInteger();
        AtomicInteger bCompletions = new AtomicInteger();

        TaskRunner<TradeModel> runnerA = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                aCompletions::incrementAndGet,
                errorMessage::set);
        BuyerSendCounterCurrencyTransferStartedMessage attemptA =
                new BuyerSendCounterCurrencyTransferStartedMessage((TaskRunner<Trade>) (TaskRunner<?>) runnerA, trade);
        Method tryToSendAgainLater = BuyerSendCounterCurrencyTransferStartedMessage.class
                .getDeclaredMethod("tryToSendAgainLater");
        tryToSendAgainLater.setAccessible(true);
        Method sendAgainUnlessOnHold = BuyerSendCounterCurrencyTransferStartedMessage.class
                .getDeclaredMethod("sendAgainUnlessOnHold");
        sendAgainUnlessOnHold.setAccessible(true);

        // Attempt A schedules its retry timer while NOT on hold
        tryToSendAgainLater.invoke(attemptA);
        ManualTimer timerA = ManualTimer.latest();
        assertFalse(timerA.isStopped());

        // Attempt B replaces A before A's timer fires (for example via manual retry after 10 seconds)
        TaskRunner<TradeModel> runnerB = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                bCompletions::incrementAndGet,
                errorMessage::set);
        BuyerSendCounterCurrencyTransferStartedMessage attemptB =
                new BuyerSendCounterCurrencyTransferStartedMessage((TaskRunner<Trade>) (TaskRunner<?>) runnerB, trade);
        tryToSendAgainLater.invoke(attemptB);
        ManualTimer timerB = ManualTimer.latest();

        // A's timer is stopped immediately when B takes over
        assertTrue(timerA.isStopped());
        assertFalse(timerB.isStopped());

        // Even if A's stale timer runnable or a late transport callback arrives, it must not send or reclaim ACK
        sendAgainUnlessOnHold.invoke(attemptA);
        attemptA.setStateFault();
        attemptA.setStateStoredInMailbox();
        attemptA.setStateArrived();
        verify(processModel, never()).getBtcWalletService();
        verify(trade, never()).setStateIfValidTransitionTo(any());
        assertFalse(timerB.isStopped());

        // Delivering the ACK completes only B once
        paymentStartedMessageState.set(MessageState.ACKNOWLEDGED);
        verify(trade, times(1)).setStateIfValidTransitionTo(Trade.State.BUYER_SAW_ARRIVED_FIAT_PAYMENT_INITIATED_MSG);
        assertEquals(0, aCompletions.get());
        assertEquals(1, bCompletions.get());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void inlineSendFaultPreservesRetryTimerAndAckListener() {
        UserThread.setTimerClass(ManualTimer.class);
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        AddressEntry payoutEntry = mock(AddressEntry.class);
        when(payoutEntry.getAddressString()).thenReturn("bc1qtestpayout");
        when(btcWalletService.getOrCreateAddressEntry(any(), any())).thenReturn(payoutEntry);
        P2PService p2PService = mock(P2PService.class);
        MailboxMessageService mailboxService = mock(MailboxMessageService.class);
        when(p2PService.getMailboxMessageService()).thenReturn(mailboxService);
        TradingPeer tradePeer = mock(TradingPeer.class);
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(processModel.getP2PService()).thenReturn(p2PService);
        when(processModel.getTradePeer()).thenReturn(tradePeer);
        when(processModel.getOfferId()).thenReturn("offer-id");
        when(processModel.getMyNodeAddress()).thenReturn(new NodeAddress("me.onion:9999"));
        when(processModel.getPayoutTxSignature()).thenReturn(new byte[]{1});
        when(trade.getTradingPeerNodeAddress()).thenReturn(new NodeAddress("peer.onion:9999"));
        when(trade.getTradeState()).thenReturn(Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);

        AtomicInteger sends = new AtomicInteger();
        doAnswer(invocation -> {
            SendMailboxMessageListener listener = invocation.getArgument(3);
            if (sends.incrementAndGet() == 1) {
                // Synchronous inline fault (for example when P2P has no active connections)
                listener.onFault("no connections");
            } else {
                listener.onStoredInMailbox();
            }
            return null;
        }).when(mailboxService).sendEncryptedMailboxMessage(any(), any(), any(), any());

        runTask();

        // Retry timer and ACK listener installed by inline onFault must survive run()'s return
        assertEquals(1, sends.get());
        ManualTimer retryTimer = ManualTimer.latest();
        assertFalse(retryTimer.isStopped());

        // Firing the timer retries cleanly, and ACK completes the task once
        retryTimer.fire();
        assertEquals(2, sends.get());
        paymentStartedMessageState.set(MessageState.ACKNOWLEDGED);
        verify(trade, times(1)).setStateIfValidTransitionTo(Trade.State.BUYER_SAW_ARRIVED_FIAT_PAYMENT_INITIATED_MSG);
        assertTrue(completed.get());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void buyerShareAccountIsSentAgainAfterASendWhichFailedAtOnce() {
        UserThread.setTimerClass(ManualTimer.class);
        P2PService p2PService = mock(P2PService.class);
        MailboxMessageService mailboxService = mock(MailboxMessageService.class);
        when(p2PService.getMailboxMessageService()).thenReturn(mailboxService);
        when(processModel.getP2PService()).thenReturn(p2PService);
        when(processModel.getTradePeer()).thenReturn(mock(TradingPeer.class));
        when(processModel.getOfferId()).thenReturn("offer-id");
        when(processModel.getMyNodeAddress()).thenReturn(new NodeAddress("me.onion:9999"));
        when(processModel.getPaymentAccountPayload(trade)).thenReturn(mock(PaymentAccountPayload.class));
        when(processModel.getDepositTxMessageStateProperty())
                .thenReturn(new SimpleObjectProperty<>(MessageState.UNDEFINED));
        doAnswer(invocation -> {
            invocation.<SendMailboxMessageListener>getArgument(3).onFault("no connections");
            return null;
        }).when(mailboxService).sendEncryptedMailboxMessage(any(), any(), any(), any());
        TaskRunner<TradeModel> taskRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                () -> completed.set(true),
                errorMessage::set);
        taskRunner.addTasks(BuyerSendsShareBuyerPaymentAccountMessage.class);

        taskRunner.run();
        ManualTimer.latest().fire();

        verify(mailboxService, times(2)).sendEncryptedMailboxMessage(any(), any(), any(), any());
        assertNull(errorMessage.get());
    }

    // The buyer is asked to pay only after the tasks which follow, so the task must end in both cases
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @SuppressWarnings("unchecked")
    public void buyerShareAccountCompletesWithoutArrivalWhenDepositAlreadyConfirmed(boolean isStoredInMailbox) {
        UserThread.setTimerClass(ManualTimer.class);
        P2PService p2PService = mock(P2PService.class);
        MailboxMessageService mailboxService = mock(MailboxMessageService.class);
        when(p2PService.getMailboxMessageService()).thenReturn(mailboxService);
        TradingPeer tradePeer = mock(TradingPeer.class);
        when(processModel.getP2PService()).thenReturn(p2PService);
        when(processModel.getTradePeer()).thenReturn(tradePeer);
        when(processModel.getOfferId()).thenReturn("offer-id");
        when(processModel.getMyNodeAddress()).thenReturn(new NodeAddress("me.onion:9999"));
        when(processModel.getPaymentAccountPayload(trade)).thenReturn(mock(PaymentAccountPayload.class));
        when(trade.getTradingPeerNodeAddress()).thenReturn(new NodeAddress("peer.onion:9999"));
        when(trade.isDepositConfirmed()).thenReturn(true);

        doAnswer(invocation -> {
            SendMailboxMessageListener listener = invocation.getArgument(3);
            if (isStoredInMailbox) {
                listener.onStoredInMailbox();
            } else {
                // One send can report its failure several times
                listener.onFault("no connections");
                listener.onFault("no connections");
            }
            return null;
        }).when(mailboxService).sendEncryptedMailboxMessage(any(), any(), any(), any());

        AtomicInteger completions = new AtomicInteger();
        TaskRunner<TradeModel> taskRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                completions::incrementAndGet,
                errorMessage::set);
        taskRunner.addTasks(BuyerSendsShareBuyerPaymentAccountMessage.class);
        taskRunner.run();

        assertEquals(1, completions.get());
        assertNull(errorMessage.get());
    }
}
