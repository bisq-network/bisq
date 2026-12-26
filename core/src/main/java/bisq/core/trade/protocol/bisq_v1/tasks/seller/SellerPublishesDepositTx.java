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

import bisq.core.trade.bisq_v1.SellerDepositTxService;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.tasks.TradeTask;

import bisq.common.taskrunner.TaskRunner;

import org.bitcoinj.core.Transaction;

import lombok.extern.slf4j.Slf4j;

import static bisq.core.trade.validation.DepositTxValidation.checkCanonicalDepositTxFields;
import static com.google.common.base.Preconditions.checkNotNull;

@Slf4j
public class SellerPublishesDepositTx extends TradeTask {
    public SellerPublishesDepositTx(TaskRunner<Trade> taskHandler, Trade trade) {
        super(taskHandler, trade);
    }

    @Override
    protected void run() {
        try {
            runInterceptHook();

            SellerDepositTxService depositTxService = processModel.getTradeManager().getSellerDepositTxService();
            if (trade.isDepositPublished()) {
                complete();
                return;
            }
            if (checkNotNull(trade.getOffer()).isFiatOffer()) {
                // The buyer already receives the finalized deposit transaction before the seller broadcasts it, so
                // watch for an independent publication even while validation, delivery, or hold gates keep broadcast off
                depositTxService.watchFinalizedDepositTx(trade);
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
            if (!depositTxService.broadcastDepositTx(trade, depositTx, this::complete, this::failed)) {
                log.info("A broadcast of the deposit tx is already pending, so we do not broadcast it again.");
                complete();
            }
        } catch (Throwable t) {
            failed(t);
        }
    }
}
