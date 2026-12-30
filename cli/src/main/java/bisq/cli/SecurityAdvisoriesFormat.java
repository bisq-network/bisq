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

import bisq.proto.grpc.GetSecurityAdvisoriesReply;
import bisq.proto.grpc.PendingSecurityAdvisory;
import bisq.proto.grpc.PendingSecurityAdvisoryEntry;

import java.time.Instant;

import java.util.stream.Collectors;

class SecurityAdvisoriesFormat {

    static String format(GetSecurityAdvisoriesReply reply) {
        String banList = !reply.hasBanListAccepted() ? "enabled until you decide" :
                reply.getBanListAccepted() ? "enabled" : "disabled";
        String pausedTrades = reply.getPausedTradesList().isEmpty() ?
                "none" :
                String.join(", ", reply.getPausedTradesList());
        String securityAdvisories = reply.getPendingSecurityAdvisoriesList().isEmpty() ?
                "No Security Advisories need a response." :
                reply.getPendingSecurityAdvisoriesList().stream()
                        .map(SecurityAdvisoriesFormat::format)
                        .collect(Collectors.joining("\n\n"));
        return "New Security Advisories: " + reply.getArrivalChoice() + "\n" +
                "Trading exclusion list:  " + banList + "\n" +
                "Paused trades:           " + pausedTrades + "\n\n" +
                securityAdvisories;
    }

    private static String format(PendingSecurityAdvisory securityAdvisory) {
        return "Advisory type: " + securityAdvisory.getType() + "\n" +
                "Advisory ID:   " + securityAdvisory.getId() + "\n" +
                "Issued:        " + Instant.ofEpochMilli(securityAdvisory.getDate()) + "\n" +
                "Signing key:   " + securityAdvisory.getSignerKey() + "\n" +
                "Entries:\n" +
                securityAdvisory.getEntriesList().stream()
                        .map(SecurityAdvisoriesFormat::format)
                        .collect(Collectors.joining("\n"));
    }

    // The node selects them at its start
    private static boolean isAvoidedOnlyAfterRestart(PendingSecurityAdvisoryEntry entry) {
        return entry.getKind().equals("SEED_NODE") || entry.getKind().equals("BTC_NODE");
    }

    private static String format(PendingSecurityAdvisoryEntry entry) {
        return "  " + entry.getKind() +
                (entry.getValue().isEmpty() ? "" : " " + entry.getValue()) +
                (entry.getStopGoesOn() ? " (This restriction stays in effect until you decide. Declining lifts it.)" : "") +
                (isAvoidedOnlyAfterRestart(entry) ? " (restart after accepting to exclude this default node)" : "");
    }
}
