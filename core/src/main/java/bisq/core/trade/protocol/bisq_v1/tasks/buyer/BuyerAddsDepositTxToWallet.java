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
import bisq.core.btc.wallet.WalletService;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.messages.DepositTxAndDelayedPayoutTxMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.TradeTask;

import bisq.common.taskrunner.TaskRunner;

import org.bitcoinj.core.Transaction;

import lombok.extern.slf4j.Slf4j;

import static bisq.core.trade.model.bisq_v1.Trade.State.BUYER_RECEIVED_DEPOSIT_TX_PUBLISHED_MSG;
import static bisq.core.trade.model.bisq_v1.Trade.State.BUYER_SAW_DEPOSIT_TX_IN_NETWORK;
import static bisq.core.trade.validation.TransactionValidation.toVerifiedTransaction;
import static com.google.common.base.Preconditions.checkNotNull;

/**
 * Runs after the checks of the message, of the bans and of the account of the seller, as the wallet publishes the
 * deposit tx at its next start.
 */
@Slf4j
public class BuyerAddsDepositTxToWallet extends TradeTask {
    public BuyerAddsDepositTxToWallet(TaskRunner<Trade> taskHandler, Trade trade) {
        super(taskHandler, trade);
    }

    @Override
    protected void run() {
        try {
            runInterceptHook();

            var message = (DepositTxAndDelayedPayoutTxMessage) checkNotNull(processModel.getTradeMessage());
            BtcWalletService btcWalletService = processModel.getBtcWalletService();
            Transaction peersDepositTx = toVerifiedTransaction(message.getDepositTx(), btcWalletService);

            // To access tx confidence we need to add that tx into our wallet.
            Transaction committedDepositTx = WalletService.maybeAddSelfTxToWallet(peersDepositTx,
                    btcWalletService.getWallet());
            BtcWalletService.printTx("peersDepositTx received from peer", committedDepositTx);

            // update with full tx
            trade.applyDepositTx(committedDepositTx);

            // If we got already the confirmation we don't want to apply an earlier state
            if (trade.getTradeState().ordinal() < BUYER_SAW_DEPOSIT_TX_IN_NETWORK.ordinal()) {
                trade.setState(BUYER_RECEIVED_DEPOSIT_TX_PUBLISHED_MSG);
            }

            btcWalletService.swapTradeEntryToAvailableEntry(trade.getId(),
                    AddressEntry.Context.RESERVED_FOR_TRADE);

            processModel.getTradeManager().requestPersistence();

            complete();
        } catch (Throwable t) {
            failed(t);
        }
    }
}
