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

import bisq.core.notice.NoticeDecisionService;
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticePolicy;
import bisq.core.provider.PriceFeedNodeAddressProvider;

import bisq.common.config.Config;
import bisq.common.config.ConfigFileEditor;

import javax.inject.Inject;
import javax.inject.Singleton;

import com.google.common.annotations.VisibleForTesting;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

/**
 * Writes the seed, Bitcoin and price relay nodes to avoid into the config file, which a node reads before it connects
 * at the next start. They are the bans of the network filter together with the accepted entries of the node notice.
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
    private final NoticePolicy noticePolicy;
    private List<String> filterSeedNodes = List.of();
    private List<String> filterBtcNodes = List.of();
    private List<String> filterPriceRelayNodes = List.of();
    // Until the node knows whether there is a filter, a write would remove the bans of the filter of the last start
    private boolean filterKnown;
    @Nullable
    private List<String> appliedPriceRelayNodes;

    @Inject
    public NodeBanService(Config config,
                          PriceFeedNodeAddressProvider priceFeedNodeAddressProvider,
                          NoticeDecisionService noticeDecisionService) {
        this(config, priceFeedNodeAddressProvider, (NoticePolicy) noticeDecisionService);
    }

    @VisibleForTesting
    public NodeBanService(Config config,
                          PriceFeedNodeAddressProvider priceFeedNodeAddressProvider,
                          NoticePolicy noticePolicy) {
        configFileEditor = new ConfigFileEditor(config.getConfigFile());
        this.priceFeedNodeAddressProvider = priceFeedNodeAddressProvider;
        this.noticePolicy = noticePolicy;
        noticePolicy.addListener(this::write);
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
        if (!filterKnown) {
            return;
        }
        save(BANNED_SEED_NODES, union(filterSeedNodes, noticePolicy.getAppliedValues(NoticeEntry.Kind.SEED_NODE)));
        save(BANNED_BTC_NODES, union(filterBtcNodes, noticePolicy.getAppliedValues(NoticeEntry.Kind.BTC_NODE)));
        List<String> priceRelayNodes = union(filterPriceRelayNodes,
                noticePolicy.getAppliedValues(NoticeEntry.Kind.PRICE_RELAY_NODE));
        save(BANNED_PRICE_RELAY_NODES, priceRelayNodes);

        // Price relay nodes apply at once. Applying them selects another node, so after the first time it happens only
        // if they changed.
        if (!priceRelayNodes.equals(appliedPriceRelayNodes)) {
            priceFeedNodeAddressProvider.applyBannedNodes(priceRelayNodes.isEmpty() ? null : priceRelayNodes);
            appliedPriceRelayNodes = priceRelayNodes;
        }
    }

    private void save(String optionName, List<String> bannedNodes) {
        if (bannedNodes.isEmpty()) {
            configFileEditor.clearOption(optionName);
        } else {
            configFileEditor.setOption(optionName, String.join(",", bannedNodes));
        }
    }

    private static List<String> union(List<String> first, List<String> second) {
        Set<String> union = new LinkedHashSet<>(first);
        union.addAll(second);
        return List.copyOf(union);
    }
}
