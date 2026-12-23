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

import bisq.common.app.Version;

/**
 * One thing which a notice asks for.
 */
public record NoticeEntry(Kind kind, String value) {
    /**
     * What an entry is about.
     */
    public enum Kind {
        TRADE_BELOW_VERSION(NoticeType.SOFTWARE),
        DAO_BELOW_VERSION(NoticeType.SOFTWARE),
        DAO(NoticeType.SOFTWARE),
        BSQ_SWAP(NoticeType.SOFTWARE),
        API(NoticeType.SOFTWARE),
        AUTO_CONF(NoticeType.SOFTWARE),
        TRADER(NoticeType.TRADE),
        PAYMENT_ACCOUNT(NoticeType.TRADE),
        MEDIATOR(NoticeType.NODE),
        REFUND_AGENT(NoticeType.NODE),
        SEED_NODE(NoticeType.NODE),
        BTC_NODE(NoticeType.NODE),
        PRICE_RELAY_NODE(NoticeType.NODE);

        private final NoticeType type;

        Kind(NoticeType type) {
            this.type = type;
        }

        public NoticeType getType() {
            return type;
        }
    }

    static NoticeEntry of(PaymentAccountFilter account) {
        return new NoticeEntry(Kind.PAYMENT_ACCOUNT,
                account.getPaymentMethodId() + "|" + account.getGetMethodName() + "|" + account.getValue());
    }

    public NoticeType getType() {
        return kind.getType();
    }

    // The node selects these nodes at its start, before it receives notices
    public boolean isAvoidedOnlyAfterRestart() {
        return kind == Kind.SEED_NODE || kind == Kind.BTC_NODE;
    }

    // All other entries name what they concern by their value
    boolean isStopWithoutVersion() {
        return getType() == NoticeType.SOFTWARE && value.isEmpty();
    }

    boolean isStopBelowVersion() {
        return getType() == NoticeType.SOFTWARE && !value.isEmpty();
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
