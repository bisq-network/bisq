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

import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.locale.Res;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.FluentProtocol;
import bisq.core.trade.protocol.TradeMessage;
import bisq.core.trade.protocol.TradeProtocol;
import bisq.core.trade.protocol.TradeTaskRunner;
import bisq.core.trade.protocol.bisq_v1.messages.CounterCurrencyTransferStartedMessage;
import bisq.core.trade.protocol.bisq_v1.messages.DelayedPayoutTxSignatureRequest;
import bisq.core.trade.protocol.bisq_v1.messages.DelayedPayoutTxSignatureResponse;
import bisq.core.trade.protocol.bisq_v1.messages.DepositTxAndDelayedPayoutTxMessage;
import bisq.core.trade.protocol.bisq_v1.messages.DepositTxMessage;
import bisq.core.trade.protocol.bisq_v1.messages.MediatedPayoutTxPublishedMessage;
import bisq.core.trade.protocol.bisq_v1.messages.MediatedPayoutTxSignatureMessage;
import bisq.core.trade.protocol.bisq_v1.messages.PeerPublishedDelayedPayoutTxMessage;
import bisq.core.trade.protocol.bisq_v1.messages.ShareBuyerPaymentAccountMessage;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.protocol.bisq_v1.tasks.ProcessPeerPublishedDelayedPayoutTxMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.arbitration.PublishedDelayedPayoutTx;
import bisq.core.trade.protocol.bisq_v1.tasks.arbitration.SendPeerPublishedDelayedPayoutTxMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.mediation.BroadcastMediatedPayoutTx;
import bisq.core.trade.protocol.bisq_v1.tasks.mediation.FinalizeMediatedPayoutTx;
import bisq.core.trade.protocol.bisq_v1.tasks.mediation.ProcessMediatedPayoutSignatureMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.mediation.ProcessMediatedPayoutTxPublishedMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.mediation.SendMediatedPayoutSignatureMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.mediation.SendMediatedPayoutTxPublishedMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.mediation.SetupMediatedPayoutTxListener;
import bisq.core.trade.protocol.bisq_v1.tasks.mediation.SignMediatedPayoutTx;

import bisq.network.p2p.AckMessage;
import bisq.network.p2p.NodeAddress;

import bisq.common.UserThread;
import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.handlers.ResultHandler;

import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionConfidence;
import org.bitcoinj.core.listeners.NewBestBlockListener;

import com.google.common.annotations.VisibleForTesting;

import javafx.beans.value.ChangeListener;

import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

import javax.annotation.Nullable;

import static bisq.core.trade.validation.TradeValidation.checkTradeId;

@Slf4j
public class DisputeProtocol extends TradeProtocol {

    protected Trade trade;
    protected final ProcessModel processModel;
    // Set while a peer's signature of the mediated payout waits for our mediation result
    @Nullable
    private ChangeListener<Trade.DisputeState> mediationResultListener;
    // Set while the publication of the mediated payout waits for the wallet
    @Nullable
    private NewBestBlockListener walletReadyListener;

    // The own next step of the take offer process which waits for the end of a hold. The peer cannot answer it before
    // it has run, so a message which comes meanwhile does not replace it.
    @Nullable
    private Runnable heldContinuation;
    // The last message which moves the take offer process forward and came during a hold
    @Nullable
    private Runnable heldMessageHandler;
    // Both traders have signed the mediated payout, and its publication waits for the end of a hold
    private boolean isMediatedPayoutHeld;

    enum DisputeEvent implements FluentProtocol.Event {
        STARTUP,
        MEDIATION_RESULT_ACCEPTED,
        MEDIATION_RESULT_REJECTED,
        ARBITRATION_REQUESTED
    }

    // Phases in which a trader accepts the MediatedPayoutTxPublishedMessage. Both traders can publish the
    // mediated payout, so the message can arrive after our own payout was published. We keep our payout then.
    @VisibleForTesting
    public static final Trade.Phase[] MEDIATED_PAYOUT_TX_PUBLISHED_MSG_PHASES = {
            Trade.Phase.DEPOSIT_CONFIRMED,
            Trade.Phase.FIAT_SENT,
            Trade.Phase.FIAT_RECEIVED,
            Trade.Phase.PAYOUT_PUBLISHED
    };

    public DisputeProtocol(Trade trade) {
        super(trade);
        this.trade = trade;
        this.processModel = trade.getProcessModel();
    }

    @Override
    protected void handleTaskRunnerSuccess(TradeMessage message) {
        super.handleTaskRunnerSuccess(message);
        updateHold();
    }

    @Override
    protected void onInitialized() {
        super.onInitialized();
        updateHold();
        processModel.applyPaymentAccount(trade);

        // A trader who has accepted the mediation result also detects the peer's payout in the wallet, as the
        // MediatedPayoutTxPublishedMessage can be lost. The listener is set up at the acceptance and again at startup.
        given(anyPhase(Trade.Phase.DEPOSIT_CONFIRMED,
                Trade.Phase.FIAT_SENT,
                Trade.Phase.FIAT_RECEIVED)
                .with(DisputeEvent.STARTUP)
                .preCondition(processModel.getMediatedPayoutTxSignature() != null))
                .setup(tasks(SetupMediatedPayoutTxListener.class))
                .executeTasks();
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Hold, see docs/specifications/trade/trade-holds.md
    ///////////////////////////////////////////////////////////////////////////////////////////

    // Called when a ban, a security advisory or a decision about security advisories has changed
    public void onPolicyChanged() {
        updateHold();
        if (isMediatedPayoutHeld && trade.getHoldOfMediatedPayout().isEmpty()) {
            isMediatedPayoutHeld = false;
            maybeFinalizeMediatedPayout();
        }
        if (!trade.consumeEndOfHold()) {
            return;
        }

        log.info("The hold of the trade has ended. tradeId={}", trade.getId());
        Runnable continuation = heldContinuation;
        Runnable handler = heldMessageHandler;
        heldContinuation = null;
        heldMessageHandler = null;
        // After the timeout, the peer has given up the take offer process as well
        if ((continuation != null || handler != null) && isTimeoutRunning()) {
            // They also start the steps which follow, so they must not run twice
            if (continuation != null) {
                continuation.run();
            }
            // A failure of the continuation stops the timeout, and the take offer process has ended then
            if (handler != null && isTimeoutRunning()) {
                handler.run();
            }
        } else {
            runResumableSteps();
        }
    }

    // Also called when the node learns something about the peer which a ban can concern
    protected void updateHold() {
        TradeHold.updateError(trade);
        var tradeManager = processModel.getTradeManager();
        var openTrades = tradeManager != null ? tradeManager.getObservableList() : null;
        if ((openTrades == null || openTrades.contains(trade)) &&
                trade.recordHold(System.currentTimeMillis()) &&
                tradeManager != null) {
            tradeManager.requestPersistence();
        }
    }

    // Steps which run at the start and at the end of a hold
    protected void runResumableSteps() {
    }

    protected void runResumableStepsUnlessOnHold() {
        if (trade.holdStep()) {
            log.info("The trade is on hold. tradeId={}", trade.getId());
        } else {
            trade.consumeEndOfHold();
            runResumableSteps();
        }
    }

    // Defers an in-flight take-offer continuation while a hold applies; onPolicyChanged runs it if the hold ends
    // before the take-offer timeout expires.
    public boolean holdContinuation(Runnable continuation) {
        if (trade.holdStep()) {
            log.warn("The trade is on hold, so the next step waits. tradeId={}", trade.getId());
            heldContinuation = continuation;
            return true;
        }
        return false;
    }

    // All other messages report what the peer has done, or belong to a dispute. The peer does not send them again after
    // they have arrived, so they are processed also during a hold. The first message of the taker and the answer of the
    // maker belong to a new trade, whose tasks check the stop of new trades.
    @VisibleForTesting
    static boolean isHeldDuringHold(TradeMessage message) {
        return message instanceof DepositTxMessage ||
                message instanceof DelayedPayoutTxSignatureRequest ||
                message instanceof DelayedPayoutTxSignatureResponse;
    }

    @Override
    protected void onDirectTradeMessage(TradeMessage message, NodeAddress peer) {
        if (isHeldDuringHold(message) && trade.holdStep()) {
            log.warn("The trade is on hold, so the {} waits. tradeId={}",
                    message.getClass().getSimpleName(), trade.getId());
            heldMessageHandler = () -> onDirectTradeMessage(message, peer);
            updateHold();
            return;
        }
        super.onDirectTradeMessage(message, peer);
    }

    // For a step which the user starts
    protected boolean isRefusedByHold(ErrorMessageHandler errorMessageHandler) {
        return isRefusedByHold(trade.getHold(), errorMessageHandler);
    }

    private boolean isRefusedByHold(Optional<TradeHold> hold, ErrorMessageHandler errorMessageHandler) {
        hold.ifPresent(reason -> errorMessageHandler.handleErrorMessage(reason.getDescription(trade)));
        return hold.isPresent();
    }

    @Override
    protected void onStartupMailboxMessagesHandled() {
        maybeFinalizeMediatedPayout();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // TradeProtocol implementation
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    protected void onAckMessage(AckMessage ackMessage, NodeAddress peer) {
        // Each retried message has its own acknowledgment.
        if (ackMessage.getSourceMsgClassName().equals(CounterCurrencyTransferStartedMessage.class.getSimpleName())) {
            processModel.setPaymentStartedAckMessage(ackMessage);
        } else if (ackMessage.getSourceMsgClassName().equals(DepositTxAndDelayedPayoutTxMessage.class.getSimpleName())) {
            processModel.setDepositTxSentAckMessage(ackMessage);
        } else if (ackMessage.isSuccess() &&
                ackMessage.getSourceMsgClassName().equals(ShareBuyerPaymentAccountMessage.class.getSimpleName())) {
            processModel.getBuyerPaymentAccountAckUidProperty().set(ackMessage.getSourceUid());
        }

        if (ackMessage.isSuccess()) {
            log.info("Received AckMessage for {} from {} with tradeId {} and uid {}",
                    ackMessage.getSourceMsgClassName(), peer, tradeModel.getId(), ackMessage.getSourceUid());
        } else {
            log.warn("Received AckMessage with error state for {} from {} with tradeId {} and errorMessage={}",
                    ackMessage.getSourceMsgClassName(), peer, tradeModel.getId(), ackMessage.getErrorMessage());
        }
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // User interaction: Trader accepts mediation result
    ///////////////////////////////////////////////////////////////////////////////////////////

    // Trader has not yet received the peer's signature but has clicked the accept button.
    public void onAcceptMediationResult(ResultHandler resultHandler, ErrorMessageHandler errorMessageHandler) {
        if (isRefusedByHold(trade.getHoldOfMediatedPayout(), errorMessageHandler)) {
            return;
        }

        DisputeEvent event = DisputeEvent.MEDIATION_RESULT_ACCEPTED;
        expect(anyPhase(Trade.Phase.DEPOSIT_CONFIRMED,
                Trade.Phase.FIAT_SENT,
                Trade.Phase.FIAT_RECEIVED)
                .with(event)
                .preCondition(
                        (trade.getProcessModel().getTradePeer().getMediatedPayoutTxSignature() == null) ||
                        (trade.getPayoutTx() == null),
                        () -> errorMessageHandler.handleErrorMessage("We either have received already the signature from the peer or payout tx is already published."))
                )
                .setup(tasks(SignMediatedPayoutTx.class,
                        SendMediatedPayoutSignatureMessage.class,
                        SetupMediatedPayoutTxListener.class)
                        .using(new TradeTaskRunner(trade,
                                () -> {
                                    resultHandler.handleResult();
                                    handleTaskRunnerSuccess(event);
                                },
                                errorMessage -> {
                                    errorMessageHandler.handleErrorMessage(errorMessage);
                                    handleTaskRunnerFault(event, errorMessage);
                                })))
                .executeTasks();
    }

    // Trader has already received the peer's signature and has clicked the accept button as well.
    public void onFinalizeMediationResultPayout(ResultHandler resultHandler, ErrorMessageHandler errorMessageHandler) {
        if (isRefusedByHold(trade.getHoldOfMediatedPayout(), errorMessageHandler)) {
            return;
        }

        finalizeMediatedPayout(resultHandler, errorMessageHandler, true);
    }

    // Without tradeErrorOnFailure, for a publication that the trader did not start, a failed task is only logged
    private void finalizeMediatedPayout(ResultHandler resultHandler,
                                        ErrorMessageHandler errorMessageHandler,
                                        boolean tradeErrorOnFailure) {
        DisputeEvent event = DisputeEvent.MEDIATION_RESULT_ACCEPTED;
        expect(anyPhase(Trade.Phase.DEPOSIT_CONFIRMED,
                Trade.Phase.FIAT_SENT,
                Trade.Phase.FIAT_RECEIVED)
                .with(event)
                .preCondition(trade.getPayoutTx() == null,
                        () -> errorMessageHandler.handleErrorMessage("Payout tx is already published.")))
                .setup(tasks(SignMediatedPayoutTx.class,
                        FinalizeMediatedPayoutTx.class,
                        BroadcastMediatedPayoutTx.class,
                        SendMediatedPayoutTxPublishedMessage.class)
                        .using(new TradeTaskRunner(trade,
                                () -> {
                                    resultHandler.handleResult();
                                    handleTaskRunnerSuccess(event);
                                },
                                errorMessage -> {
                                    errorMessageHandler.handleErrorMessage(errorMessage);
                                    handleTaskRunnerFault(event, errorMessage);
                                },
                                tradeErrorOnFailure)))
                .executeTasks();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Mediation: incoming message
    ///////////////////////////////////////////////////////////////////////////////////////////

    protected void handle(MediatedPayoutTxSignatureMessage message, NodeAddress peer) {
        if (isBeforeMediationResult()) {
            handleOnceMediationResultIsApplied(message, peer);
            return;
        }

        expect(anyPhase(Trade.Phase.DEPOSIT_CONFIRMED,
                Trade.Phase.FIAT_SENT,
                Trade.Phase.FIAT_RECEIVED)
                .with(message)
                .from(peer)
                // After a resync of the wallet, the deposit tx is only in the wallet once the wallet has synced its
                // block, and the peer's signature can only be checked against it. A rejected mailbox message is
                // applied again at the next start.
                .preCondition(trade.getDepositTx() != null))
                .setup(tasks(ProcessMediatedPayoutSignatureMessage.class)
                        .using(new TradeTaskRunner(trade,
                                () -> {
                                    handleTaskRunnerSuccess(message);
                                    maybeFinalizeMediatedPayout();
                                },
                                errorMessage -> handleTaskRunnerFault(message, errorMessage))))
                .executeTasks();
    }

    protected void handle(MediatedPayoutTxPublishedMessage message, NodeAddress peer) {
        expect(anyPhase(MEDIATED_PAYOUT_TX_PUBLISHED_MSG_PHASES)
                .with(message)
                .from(peer)
                // In PAYOUT_PUBLISHED only if we have our own payout. Without it, the trade was closed otherwise, for
                // example by the refund agent, or the wallet does not know our payout yet, and the message must not
                // set a payout.
                .preCondition(trade.getTradePhase() != Trade.Phase.PAYOUT_PUBLISHED || trade.getPayoutTx() != null)
                // After a resync of the wallet, the deposit tx is only in the wallet once the wallet has synced its
                // block, and the payout can only be checked against it
                .preCondition(trade.getPayoutTx() != null || trade.getDepositTx() != null)
                // During a refund request only a payout that our wallet has as confirmed
                .preCondition(trade.getDisputeState().acceptsMediatedPayout(
                        () -> isConfirmedInWallet(message.getPayoutTx()))))
                .setup(tasks(ProcessMediatedPayoutTxPublishedMessage.class))
                .executeTasks();
    }

    private boolean isConfirmedInWallet(byte[] serializedTx) {
        try {
            BtcWalletService btcWalletService = processModel.getBtcWalletService();
            Transaction tx = btcWalletService.getTxFromSerializedTx(serializedTx);
            TransactionConfidence confidence = btcWalletService.getConfidenceForTxId(tx.getTxId().toString());
            return confidence != null &&
                    confidence.getConfidenceType() == TransactionConfidence.ConfidenceType.BUILDING;
        } catch (RuntimeException e) {
            log.warn("The payout tx in the MediatedPayoutTxPublishedMessage is invalid. tradeId={}, error={}",
                    trade.getId(), e.toString());
            return false;
        }
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Mediation: peer's signature before our mediation result
    ///////////////////////////////////////////////////////////////////////////////////////////

    // No dispute yet, or a mediation without result: the peer's signature cannot be checked yet.
    private boolean isBeforeMediationResult() {
        Trade.DisputeState disputeState = trade.getDisputeState();
        return disputeState == Trade.DisputeState.NO_DISPUTE ||
                disputeState == Trade.DisputeState.MEDIATION_REQUESTED ||
                disputeState == Trade.DisputeState.MEDIATION_STARTED_BY_PEER;
    }

    // Our copy of the mediation result can arrive after the peer's signature: the mediator sends it to each trader
    // separately, and at startup our mailbox messages can be handled first. As the signature is checked against
    // the result, we keep the message until the result is applied. A newer message replaces it.
    private void handleOnceMediationResultIsApplied(MediatedPayoutTxSignatureMessage message, NodeAddress peer) {
        log.info("We received the MediatedPayoutTxSignatureMessage before the mediation result and handle it " +
                "once the result is applied. tradeId={}", trade.getId());
        if (mediationResultListener != null) {
            trade.disputeStateProperty().removeListener(mediationResultListener);
        }
        mediationResultListener = (observable, oldValue, newValue) -> {
            if (newValue == Trade.DisputeState.MEDIATION_CLOSED) {
                trade.disputeStateProperty().removeListener(mediationResultListener);
                mediationResultListener = null;
                // We handle the message after the mediation result has been processed completely
                UserThread.execute(() -> handleKeptMessage(message, peer));
            }
        };
        trade.disputeStateProperty().addListener(mediationResultListener);
    }

    // A newer signature can be handled before the kept one. Once a signature of the peer has passed the check and is
    // stored, the kept message is not needed anymore.
    private void handleKeptMessage(MediatedPayoutTxSignatureMessage message, NodeAddress peer) {
        if (processModel.getTradePeer().getMediatedPayoutTxSignature() != null) {
            log.info("We drop the kept MediatedPayoutTxSignatureMessage as we have stored a signature of the peer " +
                    "already. tradeId={}", trade.getId());
            removeMailboxMessageAfterProcessing(message);
            return;
        }

        handle(message, peer);
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Mediation: both traders have signed
    ///////////////////////////////////////////////////////////////////////////////////////////

    // A trader who has signed the mediated payout and has the peer's signature publishes it. The peer's
    // signature can arrive after our own acceptance, and a trade can be in that state at startup. The
    // check runs after the current event is handled, at startup after the mailbox messages of the trade.
    private void maybeFinalizeMediatedPayout() {
        UserThread.execute(() -> {
            if (!isMediatedPayoutReadyToFinalize(trade)) {
                return;
            }

            BtcWalletService btcWalletService = processModel.getBtcWalletService();
            // The dispute managers apply their messages, such as a refund request of the peer, only with this
            // wallet state (SupportManager.isReady). Before, the deposit tx can also be missing, for example after
            // a resync.
            if (!btcWalletService.isDownloadComplete() || !btcWalletService.hasSufficientPeersForBroadcast()) {
                log.info("We have both signatures of the mediated payout and publish it once the wallet is synced. " +
                        "tradeId={}", trade.getId());
                checkAgainAtNextBlock(btcWalletService);
                return;
            }

            if (isDelayedPayoutTxPublished(btcWalletService)) {
                log.warn("We have both signatures of the mediated payout, but do not publish it as the delayed " +
                        "payout tx is published. tradeId={}", trade.getId());
                return;
            }

            // A security advisory can have been accepted since our own acceptance
            if (trade.getHoldOfMediatedPayout().isPresent()) {
                log.warn("We have both signatures of the mediated payout and publish it only after the hold of the " +
                        "trade. tradeId={}", trade.getId());
                isMediatedPayoutHeld = true;
                return;
            }

            log.info("We have both signatures of the mediated payout and publish it. tradeId={}", trade.getId());
            // The trader did not start this, so a failure is no error of the trade
            finalizeMediatedPayout(() -> {
                        if (trade.getPayoutTx() != null) {
                            processModel.getTradeManager().closeDisputedTrade(trade.getId(),
                                    Trade.DisputeState.MEDIATION_CLOSED);
                        }
                    },
                    errorMessage -> log.warn("Publishing the mediated payout without a click failed. tradeId={}, " +
                            "errorMessage={}", trade.getId(), errorMessage),
                    false);
        });
    }

    private void checkAgainAtNextBlock(BtcWalletService btcWalletService) {
        if (walletReadyListener != null) {
            return;
        }

        // The trade protocols are initialized after the wallet, so the chain for the listener is there
        walletReadyListener = block -> {
            btcWalletService.removeNewBestBlockListener(walletReadyListener);
            walletReadyListener = null;
            maybeFinalizeMediatedPayout();
        };
        btcWalletService.addNewBestBlockListener(walletReadyListener);
    }

    // The wallet gets the delayed payout tx only once it is published: by us, or by the peer, who sends it to us
    // with the PeerPublishedDelayedPayoutTxMessage.
    private boolean isDelayedPayoutTxPublished(BtcWalletService btcWalletService) {
        Transaction delayedPayoutTx = trade.getDelayedPayoutTx();
        return delayedPayoutTx != null &&
                btcWalletService.getConfidenceForTxId(delayedPayoutTx.getTxId().toString()) != null;
    }

    @VisibleForTesting
    public static boolean isMediatedPayoutReadyToFinalize(Trade trade) {
        return trade.getDisputeState() == Trade.DisputeState.MEDIATION_CLOSED &&
                !trade.isPayoutPublished() &&
                trade.getPayoutTx() == null &&
                trade.isMediatedPayoutSignedByBothTraders();
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Delayed payout tx
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void onPublishDelayedPayoutTx(ResultHandler resultHandler, ErrorMessageHandler errorMessageHandler) {
        // Only the refund agent can reimburse the bitcoin which this transaction pays out
        if (processModel.getFilterPolicyService().isRefundAgentBanned(trade.getRefundAgentNodeAddress())) {
            errorMessageHandler.handleErrorMessage(Res.get("trade.suspendedAgent.refundAgent"));
            return;
        }

        DisputeEvent event = DisputeEvent.ARBITRATION_REQUESTED;
        expect(anyPhase(Trade.Phase.DEPOSIT_CONFIRMED,
                Trade.Phase.FIAT_SENT,
                Trade.Phase.FIAT_RECEIVED)
                .with(event)
                .preCondition(trade.getDelayedPayoutTx() != null))
                .setup(tasks(PublishedDelayedPayoutTx.class,
                        SendPeerPublishedDelayedPayoutTxMessage.class)
                        .using(new TradeTaskRunner(trade,
                                () -> {
                                    resultHandler.handleResult();
                                    handleTaskRunnerSuccess(event);
                                },
                                errorMessage -> {
                                    errorMessageHandler.handleErrorMessage(errorMessage);
                                    handleTaskRunnerFault(event, errorMessage);
                                })))
                .executeTasks();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Peer has published the delayed payout tx
    ///////////////////////////////////////////////////////////////////////////////////////////

    private void handle(PeerPublishedDelayedPayoutTxMessage message, NodeAddress peer) {
        expect(anyPhase(Trade.Phase.DEPOSIT_CONFIRMED,
                Trade.Phase.FIAT_SENT,
                Trade.Phase.FIAT_RECEIVED)
                .with(message)
                .from(peer))
                .setup(tasks(ProcessPeerPublishedDelayedPayoutTxMessage.class))
                .executeTasks();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Dispatcher
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    protected void onTradeMessage(TradeMessage message, NodeAddress peer) {
        checkTradeId(processModel.getOfferId(), message);

        if (message instanceof MediatedPayoutTxSignatureMessage) {
            handle((MediatedPayoutTxSignatureMessage) message, peer);
        } else if (message instanceof MediatedPayoutTxPublishedMessage) {
            handle((MediatedPayoutTxPublishedMessage) message, peer);
        } else if (message instanceof PeerPublishedDelayedPayoutTxMessage) {
            handle((PeerPublishedDelayedPayoutTxMessage) message, peer);
        }
    }

    @Override
    protected void onMailboxMessage(TradeMessage message, NodeAddress peer) {
        checkTradeId(processModel.getOfferId(), message);

        super.onMailboxMessage(message, peer);
        if (message instanceof MediatedPayoutTxSignatureMessage) {
            handle((MediatedPayoutTxSignatureMessage) message, peer);
        } else if (message instanceof MediatedPayoutTxPublishedMessage) {
            handle((MediatedPayoutTxPublishedMessage) message, peer);
        } else if (message instanceof PeerPublishedDelayedPayoutTxMessage) {
            handle((PeerPublishedDelayedPayoutTxMessage) message, peer);
        }
    }
}
