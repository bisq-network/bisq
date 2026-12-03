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

package bisq.core.trade.protocol.bsq_swap.tasks.seller_as_maker;

import bisq.core.trade.model.bsq_swap.BsqSwapTrade;
import bisq.core.trade.protocol.bsq_swap.tasks.BsqSwapTask;

import bisq.common.taskrunner.TaskRunner;

import lombok.extern.slf4j.Slf4j;

import static com.google.common.base.Preconditions.checkNotNull;

/**
 * Closes our offer and writes the open offers to disk before we send our signature of the swap tx. The taker can
 * publish the tx until we spend our inputs otherwise, so no other taker may get a signature for the offer.
 * See docs/specifications/trade/bsq-swap-seller-signing.md.
 */
@Slf4j
public class SellerAsMakerClosesOpenOffer extends BsqSwapTask {
    public SellerAsMakerClosesOpenOffer(TaskRunner<BsqSwapTrade> taskHandler, BsqSwapTrade bsqSwapTrade) {
        super(taskHandler, bsqSwapTrade);
    }

    @Override
    protected void run() {
        try {
            runInterceptHook();

            protocolModel.getOpenOfferManager().closeReservedBsqSwapOffer(checkNotNull(trade.getOffer()), () -> {
                // The protocol timeout can expire while the open offers are being written.
                if (!trade.hasFailed()) {
                    complete();
                }
            }, this::failed);
        } catch (Throwable t) {
            failed(t);
        }
    }
}
