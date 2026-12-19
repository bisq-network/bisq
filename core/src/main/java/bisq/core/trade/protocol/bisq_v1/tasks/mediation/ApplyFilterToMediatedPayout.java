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

package bisq.core.trade.protocol.bisq_v1.tasks.mediation;

import bisq.core.filter.TradeFunds;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.tasks.ApplyFilter;

import bisq.common.taskrunner.TaskRunner;

/**
 * Checks the bans when a trader accepts the result of a mediation. A trade which a ban has halted waits for this
 * result, so the halt does not stop the trader here.
 */
public class ApplyFilterToMediatedPayout extends ApplyFilter {
    public ApplyFilterToMediatedPayout(TaskRunner<Trade> taskHandler, Trade trade) {
        super(taskHandler, trade);
    }

    @Override
    protected TradeFunds getTradeFunds() {
        return TradeFunds.RELEASED_BY_MEDIATOR;
    }
}
