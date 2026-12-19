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

package bisq.core.notice;

import bisq.core.filter.PaymentAccountFilter;

import java.util.List;

/**
 * Which entries of the notices the node follows, as the user has decided.
 */
public interface NoticePolicy {
    // No notice has arrived and the user has not decided anything
    NoticePolicy NONE = new NoticePolicy() {
        @Override
        public boolean isBanListApplied() {
            return true;
        }

        @Override
        public boolean isHaltApplied() {
            return true;
        }

        @Override
        public boolean isNewTradePaused() {
            return false;
        }

        @Override
        public List<String> getAppliedValues(NoticeEntry.Kind kind) {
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

    boolean isHaltApplied();

    boolean isNewTradePaused();

    List<String> getAppliedValues(NoticeEntry.Kind kind);

    default boolean isApplied(NoticeEntry.Kind kind) {
        return !getAppliedValues(kind).isEmpty();
    }

    List<PaymentAccountFilter> getBannedPaymentAccounts();

    // Called when a notice or a decision has changed
    void addListener(Runnable listener);
}
