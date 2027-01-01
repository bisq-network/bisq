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

import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryPolicy;
import bisq.core.offer.TradeKind;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Decisions about security advisories which a test sets directly.
 */
public class TestSecurityAdvisoryPolicy implements SecurityAdvisoryPolicy {
    public boolean banListApplied = true;
    public Set<TradeKind> pausedTrades = Set.of();
    public final Map<SecurityAdvisoryEntry.Kind, List<String>> appliedValues = new EnumMap<>(SecurityAdvisoryEntry.Kind.class);
    public final List<PaymentAccountFilter> bannedPaymentAccounts = new ArrayList<>();
    private final List<Runnable> listeners = new ArrayList<>();

    public void apply(SecurityAdvisoryEntry.Kind kind, String... values) {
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
    public Set<TradeKind> getPausedTrades() {
        return pausedTrades;
    }

    @Override
    public List<String> getAppliedValues(SecurityAdvisoryEntry.Kind kind) {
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
