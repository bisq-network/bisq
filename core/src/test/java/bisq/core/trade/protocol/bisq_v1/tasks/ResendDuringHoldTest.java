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

package bisq.core.trade.protocol.bisq_v1.tasks;

import bisq.core.locale.Res;
import bisq.core.network.MessageState;
import bisq.core.offer.Offer;
import bisq.core.testutil.ManualTimer;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerSendCounterCurrencyTransferStartedMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.seller.SellerSendsDepositTxAndDelayedPayoutTxMessage;

import bisq.common.FrameRateTimer;
import bisq.common.Timer;
import bisq.common.UserThread;
import bisq.common.crypto.Encryption;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.Sig;
import bisq.common.taskrunner.TaskRunner;

import javafx.beans.property.SimpleObjectProperty;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Both messages are sent again until the peer has confirmed them, with the payment account or the payout signature
 * of the sender.
 */
class ResendDuringHoldTest {
    private final Trade trade = mock(Trade.class);
    private final Offer offer = mock(Offer.class);
    private final List<String> errors = new ArrayList<>();
    private int numSent;

    @BeforeEach
    void setUp() {
        Res.setup();
        UserThread.setTimerClass(ManualTimer.class);
        ProcessModel realState = new ProcessModel("offer-id", "account-id",
                new PubKeyRing(Sig.generateKeyPair().getPublic(), Encryption.generateKeyPair().getPublic()));
        ProcessModel processModel = mock(ProcessModel.class);
        when(processModel.getPaymentStartedMessageStateProperty())
                .thenReturn(realState.getPaymentStartedMessageStateProperty());
        when(processModel.getDepositTxMessageStateProperty())
                .thenReturn(new SimpleObjectProperty<>(MessageState.UNDEFINED));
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
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getOffer()).thenReturn(offer);
    }

    @AfterEach
    void tearDown() {
        UserThread.setTimerClass(FrameRateTimer.class);
        ManualTimer.clear();
    }

    @Test
    void theBuyerDoesNotReportThePaymentAgainDuringAHold() {
        var task = new BuyerSendCounterCurrencyTransferStartedMessage(taskRunner(), trade) {
            @Override
            protected void run() {
                numSent++;
            }

            void fail() {
                setStateFault();
            }
        };
        task.fail();

        assertEndsWithTheHold();
    }

    // A fiat trade waits for the end of the hold. An altcoin trade has no step which would send the message again.
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theSellerDoesNotSendTheDepositTxAgainDuringAHold(boolean isFiatOffer) {
        when(offer.isFiatOffer()).thenReturn(isFiatOffer);
        var task = new SellerSendsDepositTxAndDelayedPayoutTxMessage(taskRunner(), trade) {
            @Override
            protected void run() {
                numSent++;
            }

            @Override
            protected void failed(String message) {
                errors.add(message);
            }

            void fail() {
                setStateFault();
            }
        };
        task.fail();

        assertEndsWithTheHold();
        assertEquals(isFiatOffer ? List.of() : List.of(Res.get("trade.hold.NOTICE_WAITS")), errors);
    }

    // The protocol sends the message again after the hold, so the task must not do it as well
    private void assertEndsWithTheHold() {
        when(trade.holdStep()).thenReturn(true);
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.NOTICE_WAITS));
        ManualTimer timer = ManualTimer.latest();
        timer.fire();
        assertEquals(0, numSent);

        when(trade.holdStep()).thenReturn(false);
        assertSame(timer, ManualTimer.latest());
        ManualTimer.firePendingTimers();
        assertEquals(0, numSent);
    }

    @SuppressWarnings("unchecked")
    private static TaskRunner<Trade> taskRunner() {
        return mock(TaskRunner.class);
    }
}
