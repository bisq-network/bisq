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

import bisq.core.trade.model.bisq_v1.BuyerTrade;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.FluentProtocol;
import bisq.core.trade.protocol.TradeMessage;
import bisq.core.trade.protocol.TradeTaskRunner;
import bisq.core.trade.protocol.bisq_v1.messages.DelayedPayoutTxSignatureRequest;
import bisq.core.trade.protocol.bisq_v1.messages.DepositTxAndDelayedPayoutTxMessage;
import bisq.core.trade.protocol.bisq_v1.messages.PayoutTxPublishedMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.ApplyFilter;
import bisq.core.trade.protocol.bisq_v1.tasks.TradeTask;
import bisq.core.trade.protocol.bisq_v1.tasks.VerifyPeersAccountAgeWitness;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerAddsDepositTxToWallet;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerProcessDepositTxAndDelayedPayoutTxMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerProcessPayoutTxPublishedMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerSendCounterCurrencyTransferStartedMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerSendsShareBuyerPaymentAccountMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerSetupDepositTxListener;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerSetupPayoutTxListener;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerSignPayoutTx;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerVerifiesFinalDelayedPayoutTx;

import bisq.network.p2p.NodeAddress;

import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.handlers.ResultHandler;

import com.google.common.annotations.VisibleForTesting;

import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

@Slf4j
public abstract class BuyerProtocol extends DisputeProtocol {
    enum BuyerEvent implements FluentProtocol.Event {
        STARTUP,
        PAYMENT_SENT
    }

    // States at which STARTUP re-runs BuyerSendCounterCurrencyTransferStartedMessage.
    // BUYER_SENT_FIAT_PAYMENT_INITIATED_MSG is included because it means we have not
    // received the seller's AckMessage yet. The in-memory resend timer of
    // BuyerSendCounterCurrencyTransferStartedMessage does not survive a restart, so
    // without re-running the task here a restart before the ACK arrives would leave
    // the trade without any resend attempts (buyer stuck at "Please send confirmation
    // again", seller never learns the payment was started).
    // Shared with BuyerStartupResendConditionTest so the regression test exercises
    // the same state list production uses.
    @VisibleForTesting
    public static final Trade.State[] STARTUP_RESEND_PAYMENT_STARTED_STATES = {
            Trade.State.BUYER_SENT_FIAT_PAYMENT_INITIATED_MSG,
            Trade.State.BUYER_STORED_IN_MAILBOX_FIAT_PAYMENT_INITIATED_MSG,
            Trade.State.BUYER_SEND_FAILED_FIAT_PAYMENT_INITIATED_MSG
    };

    // Phases in which the buyer accepts the DepositTxAndDelayedPayoutTxMessage.
    // DEPOSIT_CONFIRMED is included because the deposit can confirm through the
    // wallet listener before the (mailbox) message is processed. A message
    // arriving after the first confirmation must still be accepted, otherwise the
    // seller's payment account payload is never stored, the contract stays
    // hash-only and the trade is permanently stuck. The symmetric seller handler
    // for ShareBuyerPaymentAccountMessage accepts the same set.
    // Shared with BuyerDepositTxMessagePhaseTest so the regression test exercises
    // the same phase list production uses.
    @VisibleForTesting
    public static final Trade.Phase[] DEPOSIT_TX_AND_DELAYED_PAYOUT_TX_MSG_PHASES = {
            Trade.Phase.TAKER_FEE_PUBLISHED,
            Trade.Phase.DEPOSIT_PUBLISHED,
            Trade.Phase.DEPOSIT_CONFIRMED
    };

    // The last send of the payment started message. It goes on until the seller confirms the message, which can take
    // days, so the next send has to end it.
    @Nullable
    private TradeTaskRunner paymentStartedSend;

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor
    ///////////////////////////////////////////////////////////////////////////////////////////

    public BuyerProtocol(BuyerTrade trade) {
        super(trade);
    }

    @Override
    protected void onInitialized() {
        super.onInitialized();
        // Restored trades that already received and verified the seller's payment account without failing
        // already passed ApplyFilter in a previous session
        if (!trade.hasFailed() &&
                ((processModel.getTradePeer() != null &&
                        processModel.getTradePeer().getPaymentAccountPayload() != null) ||
                        trade.getTradeState() == Trade.State.BUYER_RECEIVED_DEPOSIT_TX_PUBLISHED_MSG)) {
            trade.setSellerPaymentAccountScreened(true);
        }
        // We get called the constructor with any possible state and phase. As we don't want to log an error for such
        // cases we use the alternative 'given' method instead of 'expect'.
        given(phase(Trade.Phase.TAKER_FEE_PUBLISHED)
                .with(BuyerEvent.STARTUP))
                .setup(tasks(BuyerSetupDepositTxListener.class))
                .executeTasks();

        given(anyPhase(Trade.Phase.FIAT_SENT, Trade.Phase.FIAT_RECEIVED)
                .with(BuyerEvent.STARTUP))
                .setup(tasks(BuyerSetupPayoutTxListener.class))
                .executeTasks();

        runResumableStepsUnlessOnHold();
    }

    @Override
    protected void runResumableSteps() {
        sendPaymentStartedMessage(anyPhase(Trade.Phase.FIAT_SENT, Trade.Phase.FIAT_RECEIVED)
                        .anyState(STARTUP_RESEND_PAYMENT_STARTED_STATES)
                        .with(BuyerEvent.STARTUP),
                () -> handleTaskRunnerSuccess(BuyerEvent.STARTUP),
                errorMessage -> handleTaskRunnerFault(BuyerEvent.STARTUP, errorMessage));
    }

    @Override
    public void onMailboxMessage(TradeMessage message, NodeAddress peer) {
        super.onMailboxMessage(message, peer);

        if (message instanceof DepositTxAndDelayedPayoutTxMessage) {
            handle((DepositTxAndDelayedPayoutTxMessage) message, peer);
        } else if (message instanceof PayoutTxPublishedMessage) {
            handle((PayoutTxPublishedMessage) message, peer);
        }
    }

    protected abstract void handle(DelayedPayoutTxSignatureRequest message, NodeAddress peer);

    // The DepositTxAndDelayedPayoutTxMessage is a mailbox message. Earlier we used only the deposit tx which can
    // be set also when received by the network once published by the peer so that message was not mandatory and could
    // have arrived as mailbox message.
    // Now we send the delayed payout tx as well and with that this message is mandatory for continuing the protocol.
    // We do not support mailbox message handling during the take offer process as it is expected that both peers
    // are online.
    // For backward compatibility and extra resilience we still keep DepositTxAndDelayedPayoutTxMessage as a
    // mailbox message but the stored in mailbox case is not expected and the seller would try to send the message again
    // in the hope to reach the buyer directly in case of network issues.
    protected void handle(DepositTxAndDelayedPayoutTxMessage message, NodeAddress peer) {
        expect(anyPhase(DEPOSIT_TX_AND_DELAYED_PAYOUT_TX_MSG_PHASES)
                .with(message)
                .from(peer)
                .preCondition(trade.getDepositTx() == null || processModel.getTradePeer().getPaymentAccountPayload() == null,
                        () -> {
                            log.warn("We received a DepositTxAndDelayedPayoutTxMessage but we have already processed the deposit and " +
                                    "delayed payout tx so we ignore the message. This can happen if the ACK message to the peer did not " +
                                    "arrive and the peer repeats sending us the message. We send another ACK msg.");
                            stopTimeout();
                            sendAckMessage(message, true, null);
                            removeMailboxMessageAfterProcessing(message);
                        }))
                .setup(tasks(BuyerProcessDepositTxAndDelayedPayoutTxMessage.class,
                        ApplyFilter.class,
                        VerifyPeersAccountAgeWitness.class,
                        BuyerAddsDepositTxToWallet.class,
                        BuyerSendsShareBuyerPaymentAccountMessage.class,
                        BuyerVerifiesFinalDelayedPayoutTx.class)
                        .using(new TradeTaskRunner(trade,
                                () -> {
                                    stopTimeout();
                                    // A non-fatal timeout earlier in the protocol sets an error message, which is not
                                    // cleared and keeps blocking the payment started step (BuyerStep2View, the API).
                                    // The deposit and delayed payout tx are now processed and verified, so the trade is
                                    // healthy and a stale error must not stop the buyer from confirming payment started.
                                    if (trade.hasFailed()) {
                                        trade.setErrorMessage(null);
                                        processModel.getTradeManager().requestPersistence();
                                    }
                                    handleTaskRunnerSuccess(message);
                                    trade.setSellerPaymentAccountScreened(true);
                                },
                                errorMessage -> {
                                    handleTaskRunnerFault(message, errorMessage);
                                    updateHold();
                                })))
                .executeTasks();
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // User interaction
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void onPaymentStarted(ResultHandler resultHandler, ErrorMessageHandler errorMessageHandler) {
        sendPaymentStarted(Trade.Phase.DEPOSIT_CONFIRMED, resultHandler, errorMessageHandler);
    }

    public void retryPaymentStarted(ResultHandler resultHandler, ErrorMessageHandler errorMessageHandler) {
        sendPaymentStarted(Trade.Phase.FIAT_SENT, resultHandler, errorMessageHandler);
    }

    private void sendPaymentStarted(Trade.Phase expectedPhase,
                                    ResultHandler resultHandler,
                                    ErrorMessageHandler errorMessageHandler) {
        if (isRefusedByHold(errorMessageHandler)) {
            return;
        }

        BuyerEvent event = BuyerEvent.PAYMENT_SENT;
        ErrorMessageHandler faultHandler = errorMessage -> {
            errorMessageHandler.handleErrorMessage(errorMessage);
            handleTaskRunnerFault(event, errorMessage);
        };
        // The send has its own runner, so that an earlier send goes on if one of these tasks fails
        expect(phase(expectedPhase)
                .with(event)
                .preCondition(trade.confirmPermitted()))
                .setup(tasks(getVerifyPeersFeePaymentClass(),
                        BuyerSignPayoutTx.class,
                        BuyerSetupPayoutTxListener.class)
                        .using(new TradeTaskRunner(trade,
                                () -> sendPaymentStartedMessage(new FluentProtocol.Condition(trade).with(event),
                                        () -> {
                                            resultHandler.handleResult();
                                            handleTaskRunnerSuccess(event);
                                        },
                                        faultHandler),
                                faultHandler)))
                .run(() -> {
                    // A retry keeps the state. From BUYER_SEND_FAILED_FIAT_PAYMENT_INITIATED_MSG the next start resends
                    // the message also if a task before the send fails, which it would not do from
                    // BUYER_CONFIRMED_IN_UI_FIAT_PAYMENT_INITIATED.
                    if (expectedPhase == Trade.Phase.DEPOSIT_CONFIRMED) {
                        trade.setState(Trade.State.BUYER_CONFIRMED_IN_UI_FIAT_PAYMENT_INITIATED);
                        processModel.getTradeManager().requestPersistence();
                    }
                })
                .executeTasks();
    }

    private void sendPaymentStartedMessage(FluentProtocol.Condition condition,
                                           ResultHandler resultHandler,
                                           ErrorMessageHandler errorMessageHandler) {
        TradeTaskRunner taskRunner = new TradeTaskRunner(trade, resultHandler, errorMessageHandler);
        given(condition)
                .setup(tasks(BuyerSendCounterCurrencyTransferStartedMessage.class)
                        .using(taskRunner))
                .run(() -> {
                    if (paymentStartedSend != null) {
                        paymentStartedSend.cancel();
                    }
                    paymentStartedSend = taskRunner;
                })
                .executeTasks();
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Incoming message Payout tx
    ///////////////////////////////////////////////////////////////////////////////////////////

    protected void handle(PayoutTxPublishedMessage message, NodeAddress peer) {
        expect(anyPhase(Trade.Phase.FIAT_SENT, Trade.Phase.PAYOUT_PUBLISHED)
                .with(message)
                .from(peer)
                // After a resync of the wallet, the deposit tx is only in the wallet once the wallet has synced its
                // block, and the payout can only be checked against it. A rejected mailbox message is applied again
                // at the next start, and until then the payout listener watches the payout address.
                .preCondition(trade.getPayoutTx() != null || trade.getDepositTx() != null))
                .setup(tasks(BuyerProcessPayoutTxPublishedMessage.class))
                .executeTasks();

    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Message dispatcher
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    protected void onTradeMessage(TradeMessage message, NodeAddress peer) {
        super.onTradeMessage(message, peer);

        log.info("Received {} from {} with tradeId {} and uid {}",
                message.getClass().getSimpleName(), peer, message.getTradeId(), message.getUid());

        if (message instanceof DelayedPayoutTxSignatureRequest) {
            handle((DelayedPayoutTxSignatureRequest) message, peer);
        } else if (message instanceof DepositTxAndDelayedPayoutTxMessage) {
            handle((DepositTxAndDelayedPayoutTxMessage) message, peer);
        } else if (message instanceof PayoutTxPublishedMessage) {
            handle((PayoutTxPublishedMessage) message, peer);
        }
    }

    abstract protected Class<? extends TradeTask> getVerifyPeersFeePaymentClass();
}
