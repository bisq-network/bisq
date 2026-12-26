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

package bisq.core.trade.protocol.bisq_v1;

import bisq.core.payment.payload.PaymentAccountPayload;
import bisq.core.testutil.ManualTimer;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.bisq_v1.BuyerAsMakerTrade;
import bisq.core.trade.protocol.TradeTaskRunner;
import bisq.core.trade.protocol.bisq_v1.messages.DepositTxAndDelayedPayoutTxMessage;
import bisq.core.trade.protocol.bisq_v1.messages.ShareBuyerPaymentAccountMessage;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerSendsShareBuyerPaymentAccountMessage;

import bisq.network.p2p.AckMessage;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.SendMailboxMessageListener;
import bisq.network.p2p.mailbox.MailboxMessageService;

import bisq.common.FrameRateTimer;
import bisq.common.UserThread;
import bisq.common.crypto.PubKeyRing;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.*;

class BuyerAccountAcknowledgmentTest {
    @AfterEach
    void tearDown() {
        UserThread.setTimerClass(FrameRateTimer.class);
        ManualTimer.clear();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onlyAnAcknowledgmentOfTheAccountMessageEndsItsRetries(boolean retry) {
        UserThread.setTimerClass(ManualTimer.class);
        BuyerAsMakerTrade trade = mock(BuyerAsMakerTrade.class);
        ProcessModel model = spy(new ProcessModel("trade-id", "account-id", mock(PubKeyRing.class)));
        when(trade.getProcessModel()).thenReturn(model);
        when(trade.getTradeProtocolModel()).thenReturn(model);
        doReturn(new NodeAddress("me.onion:9999")).when(model).getMyNodeAddress();
        doReturn(mock(PaymentAccountPayload.class)).when(model).getPaymentAccountPayload(trade);
        doReturn(mock(TradeManager.class)).when(model).getTradeManager();
        P2PService p2P = mock(P2PService.class);
        doReturn(p2P).when(model).getP2PService();
        MailboxMessageService mailbox = mock(MailboxMessageService.class);
        when(p2P.getMailboxMessageService()).thenReturn(mailbox);
        var uid = new AtomicReference<String>();
        doAnswer(invocation -> {
            uid.set(invocation.<ShareBuyerPaymentAccountMessage>getArgument(2).getUid());
            invocation.<SendMailboxMessageListener>getArgument(3).onStoredInMailbox();
            return null;
        }).when(mailbox).sendEncryptedMailboxMessage(any(), any(), any(), any());

        var protocol = new BuyerAsMakerProtocol(trade);
        var completions = new AtomicInteger();
        var runner = new TradeTaskRunner(trade, completions::incrementAndGet, error -> fail(error));
        runner.addTasks(BuyerSendsShareBuyerPaymentAccountMessage.class);
        runner.run();
        if (retry) {
            ManualTimer.firePendingTimers();
        }

        NodeAddress peer = new NodeAddress("peer.onion:9999");
        AckMessage ack = mock(AckMessage.class);
        when(ack.getSourceMsgClassName()).thenReturn(ShareBuyerPaymentAccountMessage.class.getSimpleName());
        when(ack.getSourceUid()).thenReturn(uid.get());
        protocol.onAckMessage(ack, peer);
        when(ack.isSuccess()).thenReturn(true);
        when(ack.getSourceUid()).thenReturn("different-message");
        protocol.onAckMessage(ack, peer);
        when(ack.getSourceUid()).thenReturn(uid.get());
        when(ack.getSourceMsgClassName()).thenReturn(DepositTxAndDelayedPayoutTxMessage.class.getSimpleName());
        protocol.onAckMessage(ack, peer);
        assertEquals(0, completions.get());

        when(ack.getSourceMsgClassName()).thenReturn(ShareBuyerPaymentAccountMessage.class.getSimpleName());
        protocol.onAckMessage(ack, peer);
        ManualTimer.firePendingTimers();
        assertEquals(1, completions.get());
        verify(mailbox, times(retry ? 2 : 1)).sendEncryptedMailboxMessage(any(), any(), any(), any());
    }
}
