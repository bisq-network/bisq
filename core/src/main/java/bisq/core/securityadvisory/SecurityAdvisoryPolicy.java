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

package bisq.core.securityadvisory;

import bisq.core.filter.PaymentAccountFilter;
import bisq.core.offer.TradeKind;

import java.util.List;
import java.util.Set;

/**
 * Which entries of the security advisories the node follows, as the user has decided.
 */
public interface SecurityAdvisoryPolicy {
    // No security advisory has arrived and the user has not decided anything
    SecurityAdvisoryPolicy NONE = new SecurityAdvisoryPolicy() {
        @Override
        public boolean isBanListApplied() {
            return true;
        }

        @Override
        public Set<TradeKind> getPausedTrades() {
            return Set.of();
        }

        @Override
        public List<String> getAppliedValues(SecurityAdvisoryEntry.Kind kind) {
            return List.of();
        }

        @Override
        public List<PaymentAccountFilter> getBannedPaymentAccounts() {
            return List.of();
        }

        @Override
        public void addListener(Runnable listener) {
        }
    };

    boolean isBanListApplied();

    // Of the entries which wait for an answer
    Set<TradeKind> getPausedTrades();

    List<String> getAppliedValues(SecurityAdvisoryEntry.Kind kind);

    default boolean isApplied(SecurityAdvisoryEntry.Kind kind) {
        return !getAppliedValues(kind).isEmpty();
    }

    List<PaymentAccountFilter> getBannedPaymentAccounts();

    // Called when a security advisory or a decision has changed
    void addListener(Runnable listener);
}
