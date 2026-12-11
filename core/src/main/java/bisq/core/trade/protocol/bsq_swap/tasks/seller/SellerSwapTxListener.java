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

package bisq.core.trade.protocol.bsq_swap.tasks.seller;

import bisq.core.btc.listeners.TxConfidenceListener;
import bisq.core.btc.model.RawTransactionInput;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;
import bisq.core.trade.protocol.bsq_swap.model.BsqSwapProtocolModel;

import bisq.common.UserThread;

import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionConfidence;

import java.util.List;

import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

import static bisq.core.trade.validation.TransactionValidation.checkBsqSwapInputSignatures;
import static com.google.common.base.Preconditions.checkNotNull;
import static org.bitcoinj.core.TransactionConfidence.ConfidenceType.BUILDING;
import static org.bitcoinj.core.TransactionConfidence.ConfidenceType.PENDING;

/**
 * Completes the trade when our wallet sees the swap tx in the network, also if the buyer does not send it to us.
 * See docs/specifications/trade/bsq-swap-seller-signing.md.
 */
@Slf4j
final class SellerSwapTxListener {
    private final BsqSwapTrade trade;
    private final BsqSwapProtocolModel protocolModel;
    @Nullable
    private TxConfidenceListener confidenceListener;

    SellerSwapTxListener(BsqSwapTrade trade) {
        this.trade = trade;
        this.protocolModel = trade.getBsqSwapProtocolModel();
    }

    void start(String txId) {
        BsqWalletService walletService = protocolModel.getBsqWalletService();
        if (trade.isCompleted() || processConfidence(walletService.getConfidenceForTxId(txId))) {
            return;
        }

        confidenceListener = new TxConfidenceListener(txId) {
            @Override
            public void onTransactionConfidenceChanged(TransactionConfidence confidence) {
                if (processConfidence(confidence)) {
                    stop();
                }
            }
        };
        walletService.addTxConfidenceListener(confidenceListener);
    }

    private boolean processConfidence(TransactionConfidence confidence) {
        if (!isInNetwork(confidence)) {
            return false;
        }

        Transaction walletTx = protocolModel.getBsqWalletService().getTransaction(confidence.getTransactionHash());
        if (walletTx == null) {
            return false;
        }

        if (confidence.getConfidenceType() == PENDING && !hasValidSignatures(walletTx)) {
            return false;
        }

        trade.completeFromWallet(walletTx);
        protocolModel.getTradeManager().onBsqSwapTradeCompleted(trade);

        log.info("Received buyers tx from network {}", walletTx);
        return true;
    }

    // A tx in a block has passed the consensus checks, and a light wallet gets it without witness data. An unconfirmed
    // tx is only what a peer relayed, and its tx ID does not cover the witnesses.
    private boolean hasValidSignatures(Transaction tx) {
        NetworkParameters params = protocolModel.getBsqWalletService().getParams();
        List<RawTransactionInput> buyersInputs = checkNotNull(protocolModel.getTradePeer().getInputs());
        List<RawTransactionInput> sellersInputs = checkNotNull(protocolModel.getInputs());
        try {
            checkBsqSwapInputSignatures(tx, 0, buyersInputs, params, "buyer");
            checkBsqSwapInputSignatures(tx, buyersInputs.size(), sellersInputs, params, "seller");
            return true;
        } catch (RuntimeException e) {
            log.warn("Ignoring an unconfirmed tx with the tx ID of our swap tx but without valid signatures. " +
                    "tradeId={}, txId={}, error={}", trade.getId(), tx.getTxId(), e.toString());
            return false;
        }
    }

    private boolean isInNetwork(TransactionConfidence confidence) {
        return confidence != null &&
                (confidence.getConfidenceType().equals(BUILDING) ||
                        confidence.getConfidenceType().equals(PENDING));
    }

    void stop() {
        UserThread.execute(() -> {
            if (confidenceListener != null) {
                protocolModel.getBsqWalletService().removeTxConfidenceListener(confidenceListener);
                confidenceListener = null;
            }
        });
    }
}
