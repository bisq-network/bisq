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

package bisq.core.trade.model.bisq_v1;

/**
 * A time during which a trade was on hold. The user can show it to a mediator, who does not see otherwise why the trade
 * was delayed. It does not decide whether a trade is on hold.
 *
 * @param reason the name of the TradeHold, which a later version can have removed
 * @param endedAt 0 while the hold lasts
 */
public record TradeHoldPeriod(String reason, long startedAt, long endedAt) {
    public boolean isOngoing() {
        return endedAt == 0;
    }

    TradeHoldPeriod end(long timestamp) {
        // The clock can have been set back
        return new TradeHoldPeriod(reason, startedAt, Math.max(startedAt, timestamp));
    }

    protobuf.TradeHoldPeriod toProtoMessage() {
        return protobuf.TradeHoldPeriod.newBuilder()
                .setReason(reason)
                .setStartedAt(startedAt)
                .setEndedAt(endedAt)
                .build();
    }

    static TradeHoldPeriod fromProto(protobuf.TradeHoldPeriod proto) {
        return new TradeHoldPeriod(proto.getReason(), proto.getStartedAt(), proto.getEndedAt());
    }
}
