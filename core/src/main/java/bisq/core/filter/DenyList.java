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

import bisq.network.p2p.NodeAddress;

import bisq.common.config.BaseCurrencyNetwork;
import bisq.common.config.Config;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Splitter;

import javax.inject.Inject;
import javax.inject.Singleton;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

@Getter
@Slf4j
@Singleton
public class DenyList {
    private static final String RESOURCE_DIRECTORY = "denylist";
    private static final String RESOURCE_EXTENSION = ".denylist";
    private static final Splitter COMMA_SPLITTER = Splitter.on(',').trimResults().omitEmptyStrings();
    private static final Splitter PAYMENT_ACCOUNT_SPLITTER = Splitter.on('|').trimResults();

    private final List<String> bannedOfferIds;
    private final List<String> nodeAddressesBannedFromTrading;
    private final List<PaymentAccountFilter> bannedPaymentAccounts;
    private final List<String> nodeAddressesBannedFromNetwork;
    private final List<String> bannedCurrencies;
    private final List<String> bannedPaymentMethods;
    private final List<String> bannedAccountWitnessSignerPubKeys;
    private final List<String> bannedMediators;
    private final List<String> bannedRefundAgents;
    private final List<String> bannedSeedNodes;
    private final List<String> bannedPriceRelayNodes;
    private final List<String> bannedBtcNodes;
    private final List<String> bannedAutoConfExplorers;

    @Inject
    public DenyList(Config config) {
        this(config.ignoreDenyList ?
                new Properties() :
                loadProperties(resolveResourceName(config), !config.denyListResource.isEmpty()));
        if (config.ignoreDenyList) {
            log.info("DenyList resource loading disabled by {}", Config.IGNORE_DENY_LIST);
        }
    }

    @VisibleForTesting
    DenyList(Properties properties) {
        bannedOfferIds = readList(properties, "bannedOfferIds");
        nodeAddressesBannedFromTrading = readNodeAddressList(properties, "nodeAddressesBannedFromTrading");
        bannedPaymentAccounts = readPaymentAccountList(properties, "bannedPaymentAccounts");
        nodeAddressesBannedFromNetwork = readNodeAddressList(properties, "nodeAddressesBannedFromNetwork");
        bannedCurrencies = readList(properties, "bannedCurrencies");
        bannedPaymentMethods = readList(properties, "bannedPaymentMethods");
        bannedAccountWitnessSignerPubKeys = readList(properties, "bannedAccountWitnessSignerPubKeys");
        bannedMediators = readNodeAddressList(properties, "bannedMediators");
        bannedRefundAgents = readNodeAddressList(properties, "bannedRefundAgents");
        bannedSeedNodes = readNodeAddressList(properties, "bannedSeedNodes");
        bannedPriceRelayNodes = readList(properties, "bannedPriceRelayNodes");
        bannedBtcNodes = readNodeAddressList(properties, "bannedBtcNodes");
        bannedAutoConfExplorers = readList(properties, "bannedAutoConfExplorers");
    }

    public static DenyList empty() {
        return new DenyList(new Properties());
    }

    @VisibleForTesting
    public static DenyList fromProperties(Properties properties) {
        return new DenyList(properties);
    }

    @VisibleForTesting
    static String resourceName(Config config) {
        return resourceName(config.getBaseCurrencyNetwork());
    }

    @VisibleForTesting
    static String resourceName(BaseCurrencyNetwork baseCurrencyNetwork) {
        return RESOURCE_DIRECTORY + "/" +
                baseCurrencyNetwork.name().toLowerCase(Locale.ENGLISH) +
                RESOURCE_EXTENSION;
    }

    @VisibleForTesting
    static String resolveResourceName(Config config) {
        return config.denyListResource.isEmpty() ? resourceName(config) : config.denyListResource;
    }

    private static Properties loadProperties(String resourceName, boolean failIfMissing) {
        Properties properties = new Properties();
        if (resourceName == null || resourceName.isEmpty()) {
            log.info("No DenyList resource configured");
            return properties;
        }

        try (InputStream inputStream = DenyList.class.getResourceAsStream("/" + resourceName)) {
            if (inputStream == null) {
                if (failIfMissing) {
                    throw new IllegalArgumentException("DenyList resource not found: " + resourceName);
                }
                log.info("No DenyList resource found at {}", resourceName);
                return properties;
            }
            properties.load(inputStream);
            return properties;
        } catch (IOException e) {
            throw new UncheckedIOException("Could not load DenyList resource " + resourceName, e);
        }
    }

    private static List<String> readNodeAddressList(Properties properties, String key) {
        List<String> values = readList(properties, key);
        values.forEach(value -> {
            try {
                new NodeAddress(value);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Invalid DenyList node address in " + key + ": " + value, e);
            }
        });
        return values;
    }

    // An entry is PAYMENT_METHOD|getMethod|sha256-v1:<64 hex chars>, see PaymentAccountFilterMatcher. A release
    // carries no account data in plain text. The error names the position of an invalid entry only, as it can be
    // account data.
    private static List<PaymentAccountFilter> readPaymentAccountList(Properties properties, String key) {
        List<String> values = COMMA_SPLITTER.splitToList(properties.getProperty(key, ""));
        List<PaymentAccountFilter> paymentAccountFilters = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            List<String> parts = PAYMENT_ACCOUNT_SPLITTER.splitToList(values.get(i));
            if (parts.size() != 3 ||
                    parts.get(0).isEmpty() ||
                    parts.get(1).isEmpty() ||
                    !PaymentAccountFilterMatcher.isValidHashValue(parts.get(2))) {
                throw new IllegalArgumentException("Invalid DenyList payment account in " + key + ": entry " + (i + 1) +
                        " is not PAYMENT_METHOD|getMethod|sha256-v1:<64 hex chars>");
            }
            paymentAccountFilters.add(new PaymentAccountFilter(parts.get(0),
                    parts.get(1),
                    PaymentAccountFilterMatcher.normalizeHashValue(parts.get(2))));
        }
        return paymentAccountFilters.stream()
                .distinct()
                .collect(Collectors.toUnmodifiableList());
    }

    private static List<String> readList(Properties properties, String key) {
        Set<String> values = new LinkedHashSet<>();
        COMMA_SPLITTER.split(properties.getProperty(key, "")).forEach(values::add);
        return List.copyOf(values);
    }
}
