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


package bisq.desktop.main.notices;

import bisq.core.filter.PaymentAccountFilter;
import bisq.core.filter.PaymentAccountFilterMatcher;
import bisq.core.notice.NodeNotice;
import bisq.core.notice.NoticeContent;
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticeType;
import bisq.core.notice.SoftwareNotice;
import bisq.core.notice.TradeNotice;
import bisq.core.payment.PaymentAccount;
import bisq.core.payment.PaymentAccountFactory;
import bisq.core.payment.payload.PaymentMethod;

import com.google.common.base.Splitter;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The content of a notice as values per kind of entry, so that its signer can edit, check and compare it. A set flag
 * has one empty value.
 */
final class NoticeFields {
    private NoticeFields() {
    }

    record Changes(List<NoticeEntry> added, List<NoticeEntry> removed) {
        boolean isEmpty() {
            return added.isEmpty() && removed.isEmpty();
        }
    }

    // The added accounts are more likely typing errors, the kept ones can come from a later version
    record UnmatchedAccounts(List<String> added, List<String> kept) {
    }

    static List<NoticeEntry.Kind> getKinds(NoticeType type) {
        return Stream.of(NoticeEntry.Kind.values()).filter(kind -> kind.getType() == type).toList();
    }

    static boolean isFlag(NoticeEntry.Kind kind) {
        return switch (kind) {
            case DAO, BSQ_SWAP, API, AUTO_CONF -> true;
            default -> false;
        };
    }

    static boolean isVersion(NoticeEntry.Kind kind) {
        return kind == NoticeEntry.Kind.TRADE_BELOW_VERSION || kind == NoticeEntry.Kind.DAO_BELOW_VERSION;
    }

    // A list takes entries separated by commas or line breaks. A payment account has a line of its own, as the name of
    // its holder can contain a comma. A version field takes one version.
    static List<String> toValues(NoticeEntry.Kind kind, String text) {
        if (isVersion(kind)) {
            return text.isBlank() ? List.of() : List.of(text.trim());
        }
        String separators = kind == NoticeEntry.Kind.PAYMENT_ACCOUNT ? "\\n" : "[,\\n]";
        return Splitter.onPattern(separators).trimResults().omitEmptyStrings().splitToList(text);
    }

    static Map<NoticeEntry.Kind, List<String>> toFields(NoticeContent content) {
        Map<NoticeEntry.Kind, List<String>> fields = new EnumMap<>(NoticeEntry.Kind.class);
        switch (content) {
            case SoftwareNotice notice -> {
                fields.put(NoticeEntry.Kind.TRADE_BELOW_VERSION, toValues(notice.disableTradeBelowVersion()));
                fields.put(NoticeEntry.Kind.DAO_BELOW_VERSION, toValues(notice.disableDaoBelowVersion()));
                fields.put(NoticeEntry.Kind.DAO, toValues(notice.disableDao()));
                fields.put(NoticeEntry.Kind.BSQ_SWAP, toValues(notice.disableBsqSwap()));
                fields.put(NoticeEntry.Kind.API, toValues(notice.disableApi()));
                fields.put(NoticeEntry.Kind.AUTO_CONF, toValues(notice.disableAutoConf()));
            }
            case TradeNotice notice -> {
                fields.put(NoticeEntry.Kind.TRADER, notice.nodeAddressesBannedFromTrading());
                fields.put(NoticeEntry.Kind.PAYMENT_ACCOUNT, notice.bannedPaymentAccounts().stream()
                        .map(account -> String.join("|",
                                account.getPaymentMethodId(), account.getGetMethodName(), account.getValue()))
                        .toList());
            }
            case NodeNotice notice -> {
                fields.put(NoticeEntry.Kind.MEDIATOR, notice.mediators());
                fields.put(NoticeEntry.Kind.REFUND_AGENT, notice.refundAgents());
                fields.put(NoticeEntry.Kind.SEED_NODE, notice.seedNodes());
                fields.put(NoticeEntry.Kind.BTC_NODE, notice.btcNodes());
                fields.put(NoticeEntry.Kind.PRICE_RELAY_NODE, notice.priceRelayNodes());
            }
        }
        return fields;
    }

    /**
     * @throws IllegalArgumentException if a payment account is not written as payment method ID|method name|value
     */
    static NoticeContent toContent(NoticeType type, Map<NoticeEntry.Kind, List<String>> fields) {
        Function<NoticeEntry.Kind, List<String>> values = kind -> fields.getOrDefault(kind, List.of());
        return switch (type) {
            case SOFTWARE -> new SoftwareNotice(toVersion(values.apply(NoticeEntry.Kind.TRADE_BELOW_VERSION)),
                    toVersion(values.apply(NoticeEntry.Kind.DAO_BELOW_VERSION)),
                    !values.apply(NoticeEntry.Kind.DAO).isEmpty(),
                    !values.apply(NoticeEntry.Kind.BSQ_SWAP).isEmpty(),
                    !values.apply(NoticeEntry.Kind.API).isEmpty(),
                    !values.apply(NoticeEntry.Kind.AUTO_CONF).isEmpty());
            case TRADE -> new TradeNotice(values.apply(NoticeEntry.Kind.TRADER),
                    toPaymentAccounts(values.apply(NoticeEntry.Kind.PAYMENT_ACCOUNT)));
            case NODE -> new NodeNotice(values.apply(NoticeEntry.Kind.MEDIATOR),
                    values.apply(NoticeEntry.Kind.REFUND_AGENT),
                    values.apply(NoticeEntry.Kind.SEED_NODE),
                    values.apply(NoticeEntry.Kind.BTC_NODE),
                    values.apply(NoticeEntry.Kind.PRICE_RELAY_NODE));
        };
    }

    /**
     * @return the values which other nodes would refuse
     */
    static List<String> getInvalidValues(NoticeType type, Map<NoticeEntry.Kind, List<String>> fields) {
        return getKinds(type).stream()
                .flatMap(kind -> fields.getOrDefault(kind, List.of()).stream()
                        .filter(value -> !isValid(type, kind, value)))
                .toList();
    }

    // A removed entry no longer applies, so the signer sees what the new notice removes
    static Changes getChanges(NoticeContent currentContent, NoticeContent newContent) {
        List<NoticeEntry> currentEntries = toEntries(currentContent);
        List<NoticeEntry> newEntries = toEntries(newContent);
        return new Changes(newEntries.stream().filter(entry -> !currentEntries.contains(entry)).toList(),
                currentEntries.stream().filter(entry -> !newEntries.contains(entry)).toList());
    }

    // Nodes accept an account which this version cannot match, as a later version can know its payment method. An
    // account of the current notice can come from such a version, so a signer of this version can keep it.
    static UnmatchedAccounts getUnmatchedAccounts(NoticeContent currentContent,
                                                  Map<NoticeEntry.Kind, List<String>> fields) {
        List<PaymentAccountFilter> currentAccounts = currentContent instanceof TradeNotice tradeNotice ?
                tradeNotice.bannedPaymentAccounts() :
                List.of();
        Map<Boolean, List<String>> valuesByKept = fields.getOrDefault(NoticeEntry.Kind.PAYMENT_ACCOUNT, List.of())
                .stream()
                .filter(value -> !canMatch(toPaymentAccount(value)))
                .collect(Collectors.partitioningBy(value -> currentAccounts.contains(toPaymentAccount(value))));
        return new UnmatchedAccounts(valuesByKept.get(false), valuesByKept.get(true));
    }

    private static boolean isValid(NoticeType type, NoticeEntry.Kind kind, String value) {
        try {
            return toContent(type, Map.of(kind, List.of(value))).isValid();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    // Nodes accept a payment method which this version does not know, as a later version can know it. The node
    // compares the text which the named method returns from the account data.
    private static boolean canMatch(PaymentAccountFilter account) {
        Optional<PaymentMethod> paymentMethod = PaymentMethod.getActivePaymentMethod(account.getPaymentMethodId());
        if (paymentMethod.isEmpty()) {
            return false;
        }
        try {
            PaymentAccount paymentAccount = PaymentAccountFactory.getPaymentAccount(paymentMethod.get());
            paymentAccount.init();
            return String.class.equals(paymentAccount.getPaymentAccountPayload().getClass()
                    .getMethod(account.getGetMethodName())
                    .getReturnType());
        } catch (NoSuchMethodException | RuntimeException e) {
            return false;
        }
    }

    private static List<NoticeEntry> toEntries(NoticeContent content) {
        return toFields(content).entrySet().stream()
                .flatMap(field -> field.getValue().stream().map(value -> new NoticeEntry(field.getKey(), value)))
                .distinct()
                .toList();
    }

    private static List<String> toValues(String version) {
        return version.isEmpty() ? List.of() : List.of(version);
    }

    private static List<String> toValues(boolean flag) {
        return flag ? List.of("") : List.of();
    }

    // More than one version makes the notice invalid
    private static String toVersion(List<String> values) {
        return String.join(",", values);
    }

    // The signer enters the account data. The current notice contains only its hash.
    private static PaymentAccountFilter toPaymentAccount(String value) {
        return toPaymentAccounts(List.of(value)).get(0);
    }

    private static List<PaymentAccountFilter> toPaymentAccounts(List<String> values) {
        return values.stream().map(value -> {
            // Without a limit, so that two accounts in one line are not taken for one
            List<String> parts = Splitter.on('|').trimResults().splitToList(value);
            checkArgument(parts.size() == 3 && parts.stream().noneMatch(String::isEmpty),
                    "A payment account needs a payment method ID, a method name and a value");
            String paymentMethodId = parts.get(0);
            String methodName = parts.get(1);
            String accountValue = parts.get(2);
            return new PaymentAccountFilter(paymentMethodId, methodName,
                    // A hash in another spelling stays as it is, so that the check of the notice refuses it
                    accountValue.toLowerCase(Locale.ROOT).startsWith(PaymentAccountFilterMatcher.HASH_PREFIX) ?
                            accountValue :
                            PaymentAccountFilterMatcher.hashValue(paymentMethodId, methodName, accountValue));
        }).toList();
    }
}
