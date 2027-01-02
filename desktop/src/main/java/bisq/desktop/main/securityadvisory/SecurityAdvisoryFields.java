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


package bisq.desktop.main.securityadvisory;

import bisq.core.filter.PaymentAccountFilter;
import bisq.core.filter.PaymentAccountFilterMatcher;
import bisq.core.securityadvisory.NodeSecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryContent;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.SoftwareSecurityAdvisory;
import bisq.core.securityadvisory.TradeSecurityAdvisory;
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
 * The content of a security advisory as values per kind of entry, so that its signer can edit, check and compare it. A set flag
 * has one empty value.
 */
final class SecurityAdvisoryFields {
    private SecurityAdvisoryFields() {
    }

    record Changes(List<SecurityAdvisoryEntry> added, List<SecurityAdvisoryEntry> removed) {
        boolean isEmpty() {
            return added.isEmpty() && removed.isEmpty();
        }
    }

    // The added accounts are more likely typing errors, the kept ones can come from a later version
    record UnmatchedAccounts(List<String> added, List<String> kept) {
    }

    static List<SecurityAdvisoryEntry.Kind> getKinds(SecurityAdvisoryType type) {
        return Stream.of(SecurityAdvisoryEntry.Kind.values()).filter(kind -> kind.getType() == type).toList();
    }

    static boolean isFlag(SecurityAdvisoryEntry.Kind kind) {
        return switch (kind) {
            case TRADING, DAO, BSQ_SWAP, API, AUTO_CONF -> true;
            default -> false;
        };
    }

    static boolean isVersion(SecurityAdvisoryEntry.Kind kind) {
        return kind == SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION || kind == SecurityAdvisoryEntry.Kind.DAO_BELOW_VERSION;
    }

    // A list takes entries separated by commas or line breaks. A payment account has a line of its own, as the name of
    // its holder can contain a comma. A version field takes one version.
    static List<String> toValues(SecurityAdvisoryEntry.Kind kind, String text) {
        if (isVersion(kind)) {
            return text.isBlank() ? List.of() : List.of(text.trim());
        }
        String separators = kind == SecurityAdvisoryEntry.Kind.PAYMENT_ACCOUNT ? "\\n" : "[,\\n]";
        return Splitter.onPattern(separators).trimResults().omitEmptyStrings().splitToList(text);
    }

    static Map<SecurityAdvisoryEntry.Kind, List<String>> toFields(SecurityAdvisoryContent content) {
        Map<SecurityAdvisoryEntry.Kind, List<String>> fields = new EnumMap<>(SecurityAdvisoryEntry.Kind.class);
        switch (content) {
            case SoftwareSecurityAdvisory securityAdvisory -> {
                fields.put(SecurityAdvisoryEntry.Kind.TRADING, toValues(securityAdvisory.disableTrading()));
                fields.put(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, toValues(securityAdvisory.disableTradeBelowVersion()));
                fields.put(SecurityAdvisoryEntry.Kind.DAO_BELOW_VERSION, toValues(securityAdvisory.disableDaoBelowVersion()));
                fields.put(SecurityAdvisoryEntry.Kind.DAO, toValues(securityAdvisory.disableDao()));
                fields.put(SecurityAdvisoryEntry.Kind.BSQ_SWAP, toValues(securityAdvisory.disableBsqSwap()));
                fields.put(SecurityAdvisoryEntry.Kind.API, toValues(securityAdvisory.disableApi()));
                fields.put(SecurityAdvisoryEntry.Kind.AUTO_CONF, toValues(securityAdvisory.disableAutoConf()));
            }
            case TradeSecurityAdvisory securityAdvisory -> {
                fields.put(SecurityAdvisoryEntry.Kind.TRADER, securityAdvisory.nodeAddressesBannedFromTrading());
                fields.put(SecurityAdvisoryEntry.Kind.PAYMENT_ACCOUNT, securityAdvisory.bannedPaymentAccounts().stream()
                        .map(account -> String.join("|",
                                account.getPaymentMethodId(), account.getGetMethodName(), account.getValue()))
                        .toList());
            }
            case NodeSecurityAdvisory securityAdvisory -> {
                fields.put(SecurityAdvisoryEntry.Kind.MEDIATOR, securityAdvisory.mediators());
                fields.put(SecurityAdvisoryEntry.Kind.REFUND_AGENT, securityAdvisory.refundAgents());
                fields.put(SecurityAdvisoryEntry.Kind.SEED_NODE, securityAdvisory.seedNodes());
                fields.put(SecurityAdvisoryEntry.Kind.BTC_NODE, securityAdvisory.btcNodes());
                fields.put(SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE, securityAdvisory.priceRelayNodes());
            }
        }
        return fields;
    }

    // Also true if the fields do not concern this node, such as a stop below a version which it has reached. Such a
    // security advisory has no entries here, but it still applies to other nodes.
    static boolean hasFields(SecurityAdvisoryContent content) {
        return toFields(content).values().stream().anyMatch(values -> !values.isEmpty());
    }

    /**
     * @throws IllegalArgumentException if a payment account is not written as payment method ID|method name|value
     */
    static SecurityAdvisoryContent toContent(SecurityAdvisoryType type, Map<SecurityAdvisoryEntry.Kind, List<String>> fields) {
        Function<SecurityAdvisoryEntry.Kind, List<String>> values = kind -> fields.getOrDefault(kind, List.of());
        return switch (type) {
            case SOFTWARE -> new SoftwareSecurityAdvisory(toVersion(values.apply(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION)),
                    toVersion(values.apply(SecurityAdvisoryEntry.Kind.DAO_BELOW_VERSION)),
                    !values.apply(SecurityAdvisoryEntry.Kind.DAO).isEmpty(),
                    !values.apply(SecurityAdvisoryEntry.Kind.BSQ_SWAP).isEmpty(),
                    !values.apply(SecurityAdvisoryEntry.Kind.API).isEmpty(),
                    !values.apply(SecurityAdvisoryEntry.Kind.AUTO_CONF).isEmpty(),
                    !values.apply(SecurityAdvisoryEntry.Kind.TRADING).isEmpty());
            case TRADE -> new TradeSecurityAdvisory(values.apply(SecurityAdvisoryEntry.Kind.TRADER),
                    toPaymentAccounts(values.apply(SecurityAdvisoryEntry.Kind.PAYMENT_ACCOUNT)));
            case NODE -> new NodeSecurityAdvisory(values.apply(SecurityAdvisoryEntry.Kind.MEDIATOR),
                    values.apply(SecurityAdvisoryEntry.Kind.REFUND_AGENT),
                    values.apply(SecurityAdvisoryEntry.Kind.SEED_NODE),
                    values.apply(SecurityAdvisoryEntry.Kind.BTC_NODE),
                    values.apply(SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE));
        };
    }

    /**
     * @return the values which other nodes would refuse
     */
    static List<String> getInvalidValues(SecurityAdvisoryType type, Map<SecurityAdvisoryEntry.Kind, List<String>> fields) {
        return getKinds(type).stream()
                .flatMap(kind -> fields.getOrDefault(kind, List.of()).stream()
                        .filter(value -> !isValid(type, kind, value)))
                .toList();
    }

    // A removed entry no longer applies, so the signer sees what the new security advisory removes
    static Changes getChanges(SecurityAdvisoryContent currentContent, SecurityAdvisoryContent newContent) {
        List<SecurityAdvisoryEntry> currentEntries = toEntries(currentContent);
        List<SecurityAdvisoryEntry> newEntries = toEntries(newContent);
        return new Changes(newEntries.stream().filter(entry -> !currentEntries.contains(entry)).toList(),
                currentEntries.stream().filter(entry -> !newEntries.contains(entry)).toList());
    }

    // Nodes accept an account which this version cannot match, as a later version can know its payment method or its
    // field. An account of the current security advisory can come from such a version, so a signer of this version can keep it.
    static UnmatchedAccounts getUnmatchedAccounts(SecurityAdvisoryContent currentContent,
                                                  Map<SecurityAdvisoryEntry.Kind, List<String>> fields) {
        List<PaymentAccountFilter> currentAccounts = currentContent instanceof TradeSecurityAdvisory tradeSecurityAdvisory ?
                tradeSecurityAdvisory.bannedPaymentAccounts() :
                List.of();
        Map<Boolean, List<String>> valuesByKept = fields.getOrDefault(SecurityAdvisoryEntry.Kind.PAYMENT_ACCOUNT, List.of())
                .stream()
                .filter(value -> !canMatch(toPaymentAccount(value)))
                .collect(Collectors.partitioningBy(value -> currentAccounts.contains(toPaymentAccount(value))));
        return new UnmatchedAccounts(valuesByKept.get(false), valuesByKept.get(true));
    }

    private static boolean isValid(SecurityAdvisoryType type, SecurityAdvisoryEntry.Kind kind, String value) {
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
        if (paymentMethod.isEmpty() || !TradeSecurityAdvisory.identifiesAccount(account)) {
            return false;
        }
        try {
            PaymentAccount paymentAccount = PaymentAccountFactory.getPaymentAccount(paymentMethod.get());
            paymentAccount.init();
            paymentAccount.getPaymentAccountPayload().getClass().getMethod(account.getGetMethodName());
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    private static List<SecurityAdvisoryEntry> toEntries(SecurityAdvisoryContent content) {
        return toFields(content).entrySet().stream()
                .flatMap(field -> field.getValue().stream().map(value -> new SecurityAdvisoryEntry(field.getKey(), value)))
                .distinct()
                .toList();
    }

    private static List<String> toValues(String version) {
        return version.isEmpty() ? List.of() : List.of(version);
    }

    private static List<String> toValues(boolean flag) {
        return flag ? List.of("") : List.of();
    }

    // More than one version makes the security advisory invalid
    private static String toVersion(List<String> values) {
        return String.join(",", values);
    }

    // The signer enters the account data. The current security advisory contains only its hash.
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
                    // A hash in another spelling stays as it is, so that the check of the security advisory refuses it
                    accountValue.toLowerCase(Locale.ROOT).startsWith(PaymentAccountFilterMatcher.HASH_PREFIX) ?
                            accountValue :
                            PaymentAccountFilterMatcher.hashValue(paymentMethodId, methodName, accountValue));
        }).toList();
    }
}
