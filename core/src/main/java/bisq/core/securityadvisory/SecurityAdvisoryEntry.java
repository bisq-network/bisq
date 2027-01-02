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

import bisq.common.app.Version;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * One thing which a security advisory asks for. The user answers about each entry once, also if a newer security advisory contains it again,
 * see docs/specifications/application/security-advisory-decisions.md for the exceptions.
 */
public record SecurityAdvisoryEntry(Kind kind, String value) {
    // The signers can stop a feature on all versions or below one, and change from one to the other
    private static final List<Set<Kind>> STOPS_OF_ONE_FEATURE = List.of(
            EnumSet.of(Kind.TRADING, Kind.TRADE_BELOW_VERSION),
            EnumSet.of(Kind.DAO, Kind.DAO_BELOW_VERSION));

    /**
     * What an entry is about, and which trades pause while it waits for an answer. Seed, Bitcoin and price nodes pause
     * none, see docs/specifications/application/security-advisory-decisions.md.
     */
    public enum Kind {
        TRADING(SecurityAdvisoryType.SOFTWARE),
        TRADE_BELOW_VERSION(SecurityAdvisoryType.SOFTWARE),
        DAO_BELOW_VERSION(SecurityAdvisoryType.SOFTWARE),
        DAO(SecurityAdvisoryType.SOFTWARE),
        BSQ_SWAP(SecurityAdvisoryType.SOFTWARE, EnumSet.of(TradeKind.BSQ_SWAP)),
        API(SecurityAdvisoryType.SOFTWARE),
        AUTO_CONF(SecurityAdvisoryType.SOFTWARE, EnumSet.of(TradeKind.XMR)),
        TRADER(SecurityAdvisoryType.TRADE),
        PAYMENT_ACCOUNT(SecurityAdvisoryType.TRADE),
        MEDIATOR(SecurityAdvisoryType.NODE),
        REFUND_AGENT(SecurityAdvisoryType.NODE),
        SEED_NODE(SecurityAdvisoryType.NODE, EnumSet.noneOf(TradeKind.class)),
        BTC_NODE(SecurityAdvisoryType.NODE, EnumSet.noneOf(TradeKind.class)),
        PRICE_RELAY_NODE(SecurityAdvisoryType.NODE, EnumSet.noneOf(TradeKind.class));

        private final SecurityAdvisoryType type;
        private final Set<TradeKind> pausedTrades;

        Kind(SecurityAdvisoryType type) {
            this(type, EnumSet.allOf(TradeKind.class));
        }

        Kind(SecurityAdvisoryType type, Set<TradeKind> pausedTrades) {
            this.type = type;
            this.pausedTrades = Collections.unmodifiableSet(pausedTrades);
        }

        Set<TradeKind> getPausedTrades() {
            return pausedTrades;
        }

        public SecurityAdvisoryType getType() {
            return type;
        }
    }

    static SecurityAdvisoryEntry of(PaymentAccountFilter account) {
        return new SecurityAdvisoryEntry(Kind.PAYMENT_ACCOUNT,
                account.getPaymentMethodId() + "|" + account.getGetMethodName() + "|" + account.getValue());
    }

    public SecurityAdvisoryType getType() {
        return kind.getType();
    }

    // The node selects these nodes at its start, before it receives security advisories
    public boolean isAvoidedOnlyAfterRestart() {
        return kind == Kind.SEED_NODE || kind == Kind.BTC_NODE;
    }

    // All other entries name what they concern by their value
    boolean isStopWithoutVersion() {
        return getType() == SecurityAdvisoryType.SOFTWARE && value.isEmpty();
    }

    boolean isStopWhichCanChange() {
        return STOPS_OF_ONE_FEATURE.stream().anyMatch(kinds -> kinds.contains(kind));
    }

    /**
     * @param key the key of an answer
     * @return whether the answer is about a stop of the same feature, on all versions or below one which the node has
     * not reached
     */
    boolean isStopOfSameFeature(String key) {
        return STOPS_OF_ONE_FEATURE.stream()
                .filter(kinds -> kinds.contains(kind))
                .flatMap(Set::stream)
                .filter(otherKind -> key.startsWith(otherKind.name() + "/"))
                .map(otherKind -> key.substring(otherKind.name().length() + 1))
                .anyMatch(version -> version.isEmpty() || (Version.isValid(version) && Version.isNewVersion(version)));
    }

    // Identifies the answer of the user in the persisted data
    String getKey() {
        return kind.name() + "/" + value;
    }
}
