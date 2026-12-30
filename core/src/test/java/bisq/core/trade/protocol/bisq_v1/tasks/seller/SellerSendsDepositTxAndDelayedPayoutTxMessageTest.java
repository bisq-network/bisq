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

import bisq.core.btc.listeners.AddressConfidenceListener;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.TradeWalletService;
import bisq.core.locale.Res;
import bisq.core.network.MessageState;
import bisq.core.offer.Offer;
import bisq.core.testutil.ManualTimer;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.SellerDepositTxService;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.messages.DepositTxAndDelayedPayoutTxMessage;
import bisq.core.trade.protocol.bisq_v1.messages.TradeMailboxMessage;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.protocol.bisq_v1.model.TradingPeer;

import bisq.network.p2p.P2PService;
import bisq.network.p2p.SendMailboxMessageListener;
import bisq.network.p2p.mailbox.MailboxMessageService;

import bisq.common.FrameRateTimer;
import bisq.common.UserThread;
import bisq.common.taskrunner.TaskRunner;

import javafx.beans.property.SimpleObjectProperty;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.script.ScriptBuilder;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class SellerSendsDepositTxAndDelayedPayoutTxMessageTest {
    @Test
    void duplicateDeliveryCallbacksDoNotPersistTheMarkerAgain() {
        ProcessModel processModel = mock(ProcessModel.class);
        TradeManager tradeManager = mock(TradeManager.class);
        AtomicBoolean messageDelivered = new AtomicBoolean();
        when(processModel.isDepositTxAndDelayedPayoutTxMessageDelivered()).thenAnswer(
                invocation -> messageDelivered.get());
        doAnswer(invocation -> {
            messageDelivered.set(invocation.getArgument(0));
            return null;
        }).when(processModel).setDepositTxAndDelayedPayoutTxMessageDelivered(true);
        when(processModel.getTradeManager()).thenReturn(tradeManager);
        Trade trade = mock(Trade.class);
        when(trade.getProcessModel()).thenReturn(processModel);
        TestTask task = new TestTask(mockTaskRunner(), trade);

        task.messageArrived();
        task.messageArrived();

        verify(processModel, times(1)).setDepositTxAndDelayedPayoutTxMessageDelivered(true);
        verify(tradeManager, times(1)).requestPersistence();
    }

    @AfterEach
    void tearDown() {
        UserThread.setTimerClass(FrameRateTimer.class);
        ManualTimer.clear();
    }

    @Test
    void resendDuringHoldStartsFinalizedFiatDepositWatcher() throws Exception {
        Res.setup();
        UserThread.setTimerClass(ManualTimer.class);
        ProcessModel processModel = mock(ProcessModel.class);
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        Offer offer = mock(Offer.class);
        when(offer.isFiatOffer()).thenReturn(true);
        Transaction depositTx = new Transaction(MainNetParams.get());
        depositTx.addOutput(Coin.valueOf(10_000),
                ScriptBuilder.createP2WPKHOutputScript(new ECKey().getPubKeyHash()));
        when(btcWalletService.getParams()).thenReturn(MainNetParams.get());
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        mockSellerDepositTxService(processModel);
        when(processModel.getDepositTxMessageStateProperty()).thenReturn(new SimpleObjectProperty<>(MessageState.SENT));
        Trade trade = mock(Trade.class);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getOffer()).thenReturn(offer);
        when(trade.holdStep()).thenReturn(true);
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));

        TestTask task = new TestTask(mockTaskRunner(), trade);
        Method tryToSendAgainLater = SellerSendsDepositTxAndDelayedPayoutTxMessage.class
                .getDeclaredMethod("tryToSendAgainLater");
        tryToSendAgainLater.setAccessible(true);
        tryToSendAgainLater.invoke(task);

        ManualTimer.latest().fire();

        verify(btcWalletService).addAddressConfidenceListener(any(AddressConfidenceListener.class));
        verify(trade).setHoldError(TradeHold.SECURITY_ADVISORY_WAITS.getDescription(trade));
    }

    // The buyer can publish the deposit tx on its own once it has got the message, also from its mailbox
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theSellerWatchesTheDepositTxWhichItSends(boolean isFiatOffer) {
        ProcessModel processModel = mock(ProcessModel.class);
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.getMailboxMessageService()).thenReturn(mock(MailboxMessageService.class));
        when(processModel.getP2PService()).thenReturn(p2PService);
        when(processModel.getTradePeer()).thenReturn(mock(TradingPeer.class));
        Transaction depositTx = new Transaction(MainNetParams.get());
        depositTx.addOutput(Coin.valueOf(10_000),
                ScriptBuilder.createP2WPKHOutputScript(new ECKey().getPubKeyHash()));
        when(processModel.getDepositTx()).thenReturn(depositTx);
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        when(btcWalletService.getParams()).thenReturn(MainNetParams.get());
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(processModel.getTradeWalletService()).thenReturn(mock(TradeWalletService.class));
        mockSellerDepositTxService(processModel);
        Offer offer = mock(Offer.class);
        when(offer.isFiatOffer()).thenReturn(isFiatOffer);
        Trade trade = mock(Trade.class);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getOffer()).thenReturn(offer);

        new TestTask(mockTaskRunner(), trade).start();

        verify(btcWalletService).addAddressConfidenceListener(any(AddressConfidenceListener.class));
        verify(p2PService.getMailboxMessageService()).sendEncryptedMailboxMessage(any(), any(), any(), any());
    }

    // A hold can end while the node has no connection. The send then fails before it returns.
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void acknowledgmentDuringOrAfterARetryStopsResendingAndRecordsDelivery(boolean duringSend) {
        UserThread.setTimerClass(ManualTimer.class);
        var messageState = new SimpleObjectProperty<>(MessageState.UNDEFINED);
        MailboxMessageService mailboxMessageService = mock(MailboxMessageService.class);
        doAnswer(invocation -> {
            invocation.<SendMailboxMessageListener>getArgument(3).onFault("No connection");
            return null;
        }).doAnswer(invocation -> {
            if (duringSend) {
                messageState.set(MessageState.ACKNOWLEDGED);
            }
            invocation.<SendMailboxMessageListener>getArgument(3).onStoredInMailbox();
            return null;
        }).when(mailboxMessageService).sendEncryptedMailboxMessage(any(), any(), any(), any());
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.getMailboxMessageService()).thenReturn(mailboxMessageService);
        ProcessModel processModel = mock(ProcessModel.class);
        when(processModel.getP2PService()).thenReturn(p2PService);
        when(processModel.getTradePeer()).thenReturn(mock(TradingPeer.class));
        when(processModel.getDepositTxMessageStateProperty()).thenReturn(messageState);
        mockSellerDepositTxService(processModel);
        Trade trade = mock(Trade.class);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getOffer()).thenReturn(mock(Offer.class));

        TestTask task = new TestTask(mockTaskRunner(), trade);
        task.start();
        verify(mailboxMessageService, times(1)).sendEncryptedMailboxMessage(any(), any(), any(), any());

        ManualTimer.firePendingTimers();
        verify(mailboxMessageService, times(2)).sendEncryptedMailboxMessage(any(), any(), any(), any());
        if (!duringSend) {
            verify(processModel, never()).setDepositTxAndDelayedPayoutTxMessageDelivered(true);
            messageState.set(MessageState.ACKNOWLEDGED);
        }
        task.setStateFault();
        ManualTimer.firePendingTimers();

        assertTrue(task.isComplete());
        verify(processModel).setDepositTxAndDelayedPayoutTxMessageDelivered(true);
        verify(processModel.getTradeManager(), atLeastOnce()).requestPersistence();
        verify(mailboxMessageService, times(2)).sendEncryptedMailboxMessage(any(), any(), any(), any());
        verify(trade, never()).setErrorMessage(any());
    }

    private static void mockSellerDepositTxService(ProcessModel processModel) {
        TradeManager tradeManager = mock(TradeManager.class);
        when(tradeManager.getSellerDepositTxService()).thenReturn(new SellerDepositTxService());
        when(processModel.getTradeManager()).thenReturn(tradeManager);
    }

    @SuppressWarnings("unchecked")
    private static TaskRunner<Trade> mockTaskRunner() {
        return mock(TaskRunner.class);
    }

    private static final class TestTask extends SellerSendsDepositTxAndDelayedPayoutTxMessage {
        private final DepositTxAndDelayedPayoutTxMessage message = mock(DepositTxAndDelayedPayoutTxMessage.class);

        private TestTask(TaskRunner<Trade> taskHandler, Trade trade) {
            super(taskHandler, trade);
        }

        @Override
        protected TradeMailboxMessage getTradeMailboxMessage(String tradeId) {
            return message;
        }

        private void start() {
            run();
        }

        private boolean isComplete() {
            return completed;
        }

        private void messageArrived() {
            setStateArrived();
        }
    }
}
