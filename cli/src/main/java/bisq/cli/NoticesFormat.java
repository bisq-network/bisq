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

package bisq.cli;

import bisq.proto.grpc.GetNoticesReply;
import bisq.proto.grpc.PendingNotice;
import bisq.proto.grpc.PendingNoticeEntry;

import java.time.Instant;

import java.util.stream.Collectors;

class NoticesFormat {

    static String format(GetNoticesReply reply) {
        String banList = !reply.hasBanListAccepted() ? "enabled until you decide" :
                reply.getBanListAccepted() ? "enabled" : "disabled";
        String pausedTrades = reply.getPausedTradesList().isEmpty() ?
                "none" :
                String.join(", ", reply.getPausedTradesList());
        String notices = reply.getPendingNoticesList().isEmpty() ?
                "No Security Advisories need a response." :
                reply.getPendingNoticesList().stream()
                        .map(NoticesFormat::format)
                        .collect(Collectors.joining("\n\n"));
        return "New Security Advisories: " + reply.getArrivalChoice() + "\n" +
                "Trading exclusion list:  " + banList + "\n" +
                "Paused trades:           " + pausedTrades + "\n\n" +
                notices;
    }

    private static String format(PendingNotice notice) {
        return "Advisory type: " + notice.getType() + "\n" +
                "Advisory ID:   " + notice.getId() + "\n" +
                "Issued:        " + Instant.ofEpochMilli(notice.getDate()) + "\n" +
                "Signing key:   " + notice.getSignerKey() + "\n" +
                "Entries:\n" +
                notice.getEntriesList().stream()
                        .map(NoticesFormat::format)
                        .collect(Collectors.joining("\n"));
    }

    // The node selects them at its start
    private static boolean isAvoidedOnlyAfterRestart(PendingNoticeEntry entry) {
        return entry.getKind().equals("SEED_NODE") || entry.getKind().equals("BTC_NODE");
    }

    private static String format(PendingNoticeEntry entry) {
        return "  " + entry.getKind() +
                (entry.getValue().isEmpty() ? "" : " " + entry.getValue()) +
                (entry.getStopGoesOn() ? " (This restriction stays in effect until you decide. Declining lifts it.)" : "") +
                (isAvoidedOnlyAfterRestart(entry) ? " (restart after accepting to exclude this default node)" : "");
    }
}
