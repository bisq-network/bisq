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
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.protocol.bisq_v1.tasks.TradeTask;

import bisq.common.UserThread;
import bisq.common.taskrunner.TaskRunner;

import org.bitcoinj.core.Address;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionConfidence;

import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

import javax.annotation.Nullable;

import lombok.extern.slf4j.Slf4j;

import static bisq.core.trade.validation.DepositTxValidation.checkCanonicalDepositTxFields;
import static com.google.common.base.Preconditions.checkNotNull;

@Slf4j
public class SellerPublishesDepositTx extends TradeTask {
    private static final String TIMEOUT_ERROR_PREFIX = "Timeout reached.";
    private static final String DEPOSIT_PUBLISH_TASK_ERROR_PREFIX =
            "An error occurred at task: " + SellerPublishesDepositTx.class.getSimpleName();
    private static final String DEPOSIT_SEND_TASK_ERROR_PREFIX =
            "An error occurred at task: " + SellerSendsDepositTxAndDelayedPayoutTxMessage.class.getSimpleName();

    public SellerPublishesDepositTx(TaskRunner<Trade> taskHandler, Trade trade) {
        super(taskHandler, trade);
    }

    @Override
    protected void run() {
        try {
            runInterceptHook();

            if (trade.isDepositPublished()) {
                complete();
                return;
            }
            if (checkNotNull(trade.getOffer()).isFiatOffer()) {
                // The buyer already receives the finalized deposit transaction before the seller broadcasts it, so
                // watch for an independent publication even while validation, delivery, or hold gates keep broadcast off
                watchFinalizedDepositTx(trade);
                if (trade.isDepositPublished()) {
                    complete();
                    return;
                }
            }
            if (trade.getOffer().isFiatOffer() &&
                    (!processModel.isBuyerPaymentAccountValidated() ||
                            !processModel.isDepositTxAndDelayedPayoutTxMessageDelivered())) {
                log.info("Not publishing fiat deposit until the buyer account is validated and the deposit message is delivered");
                complete();
                return;
            }

            // The buyer of an altcoin trade got the deposit tx before we publish it, so a hold cannot stop it anymore
            if (trade.getOffer().isFiatOffer() && trade.holdStep()) {
                log.info("The trade is on hold, so the deposit tx is published once the hold has ended. tradeId={}",
                        trade.getId());
                TradeHold.showAsError(trade);
                complete();
                return;
            }

            Transaction depositTx = checkCanonicalDepositTxFields(processModel.getDepositTx());
            if (!processModel.tryStartDepositTxBroadcast()) {
                log.info("A broadcast of the deposit tx is already pending, so we do not broadcast it again.");
                complete();
                return;
            }

            broadcastDepositTx(depositTx);
        } catch (Throwable t) {
            failed(t);
        }
    }

    /**
     * Watches the deposit output once the seller's deposit transaction is finalized for delivery to the buyer, because
     * the buyer can broadcast it independently: while the seller of a fiat trade waits on validation, delivery, or a
     * hold, and after the seller of an altcoin trade has failed as the buyer has not confirmed the delivery.
     */
    public static void watchFinalizedDepositTx(Trade trade) {
        if (trade.isDepositPublished() || trade.getDepositTx() != null) {
            return;
        }
        ProcessModel processModel = trade.getProcessModel();
        Transaction depositTx = processModel.getDepositTx();
        if (depositTx == null || depositTx.getOutputs().isEmpty()) {
            return;
        }
        BtcWalletService walletService = processModel.getBtcWalletService();
        TradeWalletService tradeWalletService = processModel.getTradeWalletService();
        if (walletService == null || walletService.getParams() == null || tradeWalletService == null) {
            return;
        }
        if (!processModel.tryStartDepositTxWatcher()) {
            return;
        }

        NetworkParameters params = walletService.getParams();
        Address depositTxAddress = depositTx.getOutput(0).getScriptPubKey().getToAddress(params);

        AtomicReference<AddressConfidenceListener> listenerRef = new AtomicReference<>();
        AtomicReference<Subscription> stateSubscriptionRef = new AtomicReference<>();
        Runnable cleanup = () -> {
            Subscription subscription = stateSubscriptionRef.getAndSet(null);
            if (subscription != null) {
                subscription.unsubscribe();
            }
            AddressConfidenceListener listener = listenerRef.getAndSet(null);
            if (listener != null) {
                walletService.removeAddressConfidenceListener(listener);
            }
            processModel.finishDepositTxWatcher();
        };

        AddressConfidenceListener listener = new AddressConfidenceListener(depositTxAddress) {
            @Override
            public void onTransactionConfidenceChanged(TransactionConfidence confidence) {
                if (isMatchingVisibleDepositTx(confidence, depositTx, processModel)) {
                    cleanup.run();
                    if (!trade.isDepositPublished() && trade.getDepositTx() == null) {
                        applyObservedDepositTx(trade, processModel, depositTx, confidence);
                    }
                }
            }
        };
        listenerRef.set(listener);
        // Register the listener before checking existing wallet confidence so no event is missed between the two
        walletService.addAddressConfidenceListener(listener);

        TransactionConfidence currentConfidence = walletService.getConfidenceForAddress(depositTxAddress);
        if (isMatchingVisibleDepositTx(currentConfidence, depositTx, processModel)) {
            cleanup.run();
            if (!trade.isDepositPublished() && trade.getDepositTx() == null) {
                applyObservedDepositTx(trade, processModel, depositTx, currentConfidence);
            }
            return;
        }

        if (trade.stateProperty() != null) {
            stateSubscriptionRef.set(EasyBind.subscribe(trade.stateProperty(), state -> {
                if (trade.isDepositPublished()) {
                    UserThread.execute(cleanup);
                }
            }));
        }
    }

    private static boolean isMatchingVisibleDepositTx(@Nullable TransactionConfidence confidence,
                                                      Transaction depositTx,
                                                      ProcessModel processModel) {
        if (confidence == null || !depositTx.getTxId().equals(confidence.getTransactionHash())) {
            return false;
        }
        if (confidence.getConfidenceType() == TransactionConfidence.ConfidenceType.BUILDING) {
            return true;
        }
        // TxBroadcaster commits a local broadcast to the wallet as PENDING (Source.SELF, 0 broadcast peers)
        // before peerGroup.broadcastTransaction completes; require network evidence and no active local
        // broadcast before treating PENDING as independently observed so failed local broadcasts stay retryable.
        return !processModel.isDepositTxBroadcastPending() &&
                confidence.getConfidenceType() == TransactionConfidence.ConfidenceType.PENDING &&
                (confidence.getSource() == TransactionConfidence.Source.NETWORK ||
                        confidence.numBroadcastPeers() > 0) &&
                hasWalletSameSignatures(depositTx, processModel);
    }

    // An unconfirmed tx is only what a peer relayed, and its tx ID does not cover the witnesses. If we took a copy
    // without valid signatures for the published deposit tx, we would not publish our own one.
    private static boolean hasWalletSameSignatures(Transaction depositTx, ProcessModel processModel) {
        Transaction walletTx = processModel.getTradeWalletService().getWalletTx(depositTx.getTxId());
        return walletTx != null && Arrays.equals(walletTx.bitcoinSerialize(), depositTx.bitcoinSerialize());
    }

    private static void applyObservedDepositTx(Trade trade,
                                               ProcessModel processModel,
                                               Transaction depositTx,
                                               TransactionConfidence confidence) {
        Transaction walletTx = processModel.getTradeWalletService().getWalletTx(confidence.getTransactionHash());
        applyPublishedDepositTx(trade, processModel, walletTx != null ? walletTx : depositTx);
    }

    private static void applyPublishedDepositTx(Trade trade, ProcessModel processModel, Transaction depositTx) {
        trade.applyDepositTx(depositTx);
        if (!trade.isDepositConfirmed()) {
            trade.setState(Trade.State.SELLER_PUBLISHED_DEPOSIT_TX);
        }
        // Clear only hold, timeout, or prior deposit publication/send task errors so unrelated
        // task failures (such as buyer payment account validation errors) are preserved across
        // both concurrent callbacks and restarts
        if (isRecoverableDepositError(trade)) {
            trade.setErrorMessage(null);
        }
        processModel.getBtcWalletService().swapTradeEntryToAvailableEntry(processModel.getOffer().getId(),
                AddressEntry.Context.RESERVED_FOR_TRADE);
        processModel.getTradeManager().requestPersistence();
        processModel.getTradeManager().reopenIfFailed(trade);
    }

    private void broadcastDepositTx(Transaction depositTx) {
        try {
            processModel.getTradeWalletService().broadcastTx(depositTx,
                    new TxBroadcaster.Callback() {
                        @Override
                        public void onSuccess(Transaction transaction) {
                            processModel.finishDepositTxBroadcast();
                            if (completed) {
                                log.warn("We got the onSuccess callback called after the timeout has been triggered a complete().");
                                return;
                            }

                            // Now as we have published the deposit tx we set it in trade
                            applyPublishedDepositTx(trade, processModel, depositTx);
                            complete();
                        }

                        @Override
                        public void onFailure(TxBroadcastException exception) {
                            processModel.finishDepositTxBroadcast();
                            if (completed) {
                                log.warn("We got the onFailure callback called after the timeout has been triggered a complete().");
                                return;
                            }
                            if (trade.isDepositPublished() || trade.isDepositConfirmed()) {
                                log.info("Ignoring late deposit broadcast failure because the deposit is already observed on-chain.");
                                complete();
                                return;
                            }

                            failed(exception);
                        }
                    });
        } catch (Throwable t) {
            processModel.finishDepositTxBroadcast();
            throw t;
        }
    }

    private static boolean isRecoverableDepositError(Trade trade) {
        String error = trade.getErrorMessage();
        if (!trade.hasFailed() || error == null) {
            return false;
        }
        return trade.isHoldError() ||
                error.startsWith(TIMEOUT_ERROR_PREFIX) ||
                error.startsWith(DEPOSIT_PUBLISH_TASK_ERROR_PREFIX) ||
                error.startsWith(DEPOSIT_SEND_TASK_ERROR_PREFIX);
    }
}
