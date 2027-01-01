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

import bisq.core.securityadvisory.SecurityAdvisoryDecisionService;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryPolicy;
import bisq.core.provider.PriceFeedNodeAddressProvider;

import bisq.common.config.Config;
import bisq.common.config.ConfigFileEditor;

import javax.inject.Inject;
import javax.inject.Singleton;

import com.google.common.annotations.VisibleForTesting;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.extern.slf4j.Slf4j;

/**
 * Writes the seed, Bitcoin and price relay nodes to avoid into the config file, which a node reads before it connects
 * at the next start. They are the bans of the network filter together with the accepted entries of the node security advisory.
 * Only this class writes these options, so that one source cannot remove the bans of the other.
 */
@Slf4j
@Singleton
public class NodeBanService {
    static final String BANNED_SEED_NODES = "bannedSeedNodes";
    static final String BANNED_BTC_NODES = "bannedBtcNodes";
    static final String BANNED_PRICE_RELAY_NODES = "bannedPriceRelayNodes";

    private final ConfigFileEditor configFileEditor;
    private final PriceFeedNodeAddressProvider priceFeedNodeAddressProvider;
    private final SecurityAdvisoryPolicy securityAdvisoryPolicy;
    private List<String> filterSeedNodes = List.of();
    private List<String> filterBtcNodes = List.of();
    private List<String> filterPriceRelayNodes = List.of();
    // Until the node knows whether there is a filter, the bans of the last start stay and only new ones are added
    private boolean filterKnown;
    // What the config file holds. The options of this run do not tell it, as the command line can set them as well.
    private final Map<String, List<String>> nodesOfLastStartByOption;
    private final Map<String, List<String>> savedNodesByOption;
    private final List<String> priceRelayNodesOfThisRun;
    private List<String> appliedPriceRelayNodes;

    @Inject
    public NodeBanService(Config config,
                          PriceFeedNodeAddressProvider priceFeedNodeAddressProvider,
                          SecurityAdvisoryDecisionService securityAdvisoryDecisionService) {
        this(config, priceFeedNodeAddressProvider, (SecurityAdvisoryPolicy) securityAdvisoryDecisionService);
    }

    @VisibleForTesting
    public NodeBanService(Config config,
                          PriceFeedNodeAddressProvider priceFeedNodeAddressProvider,
                          SecurityAdvisoryPolicy securityAdvisoryPolicy) {
        configFileEditor = new ConfigFileEditor(config.getConfigFile());
        this.priceFeedNodeAddressProvider = priceFeedNodeAddressProvider;
        this.securityAdvisoryPolicy = securityAdvisoryPolicy;
        nodesOfLastStartByOption = Map.of(BANNED_SEED_NODES, read(BANNED_SEED_NODES),
                BANNED_BTC_NODES, read(BANNED_BTC_NODES),
                BANNED_PRICE_RELAY_NODES, read(BANNED_PRICE_RELAY_NODES));
        savedNodesByOption = new HashMap<>(nodesOfLastStartByOption);
        priceRelayNodesOfThisRun = config.bannedPriceRelayNodes;
        appliedPriceRelayNodes = priceRelayNodesOfThisRun;
        securityAdvisoryPolicy.addListener(this::write);
    }

    // The config file lacks an accepted ban if the last run could not write it
    public void onAllServicesInitialized() {
        write();
    }

    public void setFilterBans(List<String> seedNodes, List<String> btcNodes, List<String> priceRelayNodes) {
        filterSeedNodes = List.copyOf(seedNodes);
        filterBtcNodes = List.copyOf(btcNodes);
        filterPriceRelayNodes = List.copyOf(priceRelayNodes);
        filterKnown = true;
        write();
    }

    public void clearFilterBans() {
        setFilterBans(List.of(), List.of(), List.of());
    }

    private void write() {
        write(BANNED_SEED_NODES, filterSeedNodes, SecurityAdvisoryEntry.Kind.SEED_NODE);
        write(BANNED_BTC_NODES, filterBtcNodes, SecurityAdvisoryEntry.Kind.BTC_NODE);
        write(BANNED_PRICE_RELAY_NODES, filterPriceRelayNodes, SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE);

        // Price relay nodes apply at once. Applying them selects another node, so it happens only if they changed.
        List<String> priceRelayNodes = union(filterKnown ? filterPriceRelayNodes : priceRelayNodesOfThisRun,
                securityAdvisoryPolicy.getAppliedValues(SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE));
        if (!priceRelayNodes.equals(appliedPriceRelayNodes)) {
            priceFeedNodeAddressProvider.applyBannedNodes(priceRelayNodes.isEmpty() ? null : priceRelayNodes);
            appliedPriceRelayNodes = priceRelayNodes;
        }
    }

    private void write(String optionName, List<String> filterNodes, SecurityAdvisoryEntry.Kind kind) {
        List<String> bannedNodes = union(filterKnown ? filterNodes : nodesOfLastStartByOption.get(optionName),
                securityAdvisoryPolicy.getAppliedValues(kind));
        if (filterKnown || !bannedNodes.equals(savedNodesByOption.get(optionName))) {
            save(optionName, bannedNodes);
        }
    }

    private List<String> read(String optionName) {
        try {
            return configFileEditor.getOptionArgs(optionName).stream()
                    .flatMap(arg -> Arrays.stream(arg.split(",")))
                    .filter(node -> !node.isEmpty())
                    .distinct()
                    .collect(Collectors.toUnmodifiableList());
        } catch (RuntimeException e) {
            // Not expected, as the node has read its options from this file before
            log.warn("The option {} could not be read from the config file: {}", optionName, e.toString());
            return List.of();
        }
    }

    private void save(String optionName, List<String> bannedNodes) {
        try {
            if (bannedNodes.isEmpty()) {
                configFileEditor.clearOption(optionName);
            } else {
                configFileEditor.setOption(optionName, String.join(",", bannedNodes));
            }
            savedNodesByOption.put(optionName, bannedNodes);
        } catch (RuntimeException e) {
            // The bans which apply at once do not depend on the config file
            log.error("The option {} could not be saved; the config file may be incomplete for the next start",
                    optionName, e);
        }
    }

    private static List<String> union(List<String> first, List<String> second) {
        Set<String> union = new LinkedHashSet<>(first);
        union.addAll(second);
        return List.copyOf(union);
    }
}
