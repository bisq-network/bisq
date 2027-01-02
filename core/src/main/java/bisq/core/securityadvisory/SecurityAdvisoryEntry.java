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
import java.util.Set;

/**
 * One thing which a security advisory asks for. The user answers about each entry once, also if a newer security advisory contains it again,
 * see docs/specifications/application/security-advisory-decisions.md for the exceptions.
 */
public record SecurityAdvisoryEntry(Kind kind, String value) {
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

    boolean isStopBelowVersion() {
        return getType() == SecurityAdvisoryType.SOFTWARE && !value.isEmpty();
    }

    /**
     * @param key the key of an answer
     * @return whether the answer is about this stop with a version which the node has not reached
     */
    boolean isStopBelowVersionOf(String key) {
        String prefix = kind.name() + "/";
        if (!isStopBelowVersion() || !key.startsWith(prefix)) {
            return false;
        }
        String version = key.substring(prefix.length());
        return Version.isValid(version) && Version.isNewVersion(version);
    }

    // Identifies the answer of the user in the persisted data
    String getKey() {
        return kind.name() + "/" + value;
    }
}
