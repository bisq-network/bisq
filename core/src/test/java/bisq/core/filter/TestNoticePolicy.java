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

package bisq.core.filter;

import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticePolicy;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Decisions about notices which a test sets directly.
 */
public class TestNoticePolicy implements NoticePolicy {
    public boolean banListApplied = true;
    public boolean haltApplied = true;
    public boolean newTradePaused;
    public final Map<NoticeEntry.Kind, List<String>> appliedValues = new EnumMap<>(NoticeEntry.Kind.class);
    public final List<PaymentAccountFilter> bannedPaymentAccounts = new ArrayList<>();
    private final List<Runnable> listeners = new ArrayList<>();

    public void apply(NoticeEntry.Kind kind, String... values) {
        appliedValues.put(kind, List.of(values));
        listeners.forEach(Runnable::run);
    }

    public void changed() {
        listeners.forEach(Runnable::run);
    }

    @Override
    public boolean isBanListApplied() {
        return banListApplied;
    }

    @Override
    public boolean isHaltApplied() {
        return haltApplied;
    }

    @Override
    public boolean isNewTradePaused() {
        return newTradePaused;
    }

    @Override
    public List<String> getAppliedValues(NoticeEntry.Kind kind) {
        return appliedValues.getOrDefault(kind, List.of());
    }

    @Override
    public List<PaymentAccountFilter> getBannedPaymentAccounts() {
        return bannedPaymentAccounts;
    }

    @Override
    public void addListener(Runnable listener) {
        listeners.add(listener);
    }
}
