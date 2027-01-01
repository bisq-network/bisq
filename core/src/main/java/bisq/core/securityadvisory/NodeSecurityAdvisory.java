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

import bisq.common.encoding.canonical.CanonicalSchema;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Nodes to avoid. A security advisory cannot add a node.
 */
public record NodeSecurityAdvisory(List<String> mediators,
                         List<String> refundAgents,
                         List<String> seedNodes,
                         List<String> btcNodes,
                         List<String> priceRelayNodes) implements SecurityAdvisoryContent {
    // A price relay node is compared without the protocol, the slashes and .onion
    private static final Pattern PRICE_RELAY_NODE = Pattern.compile("[a-z0-9.:-]{1,100}");

    // Its fields in schema version 1 of the security advisory
    static final CanonicalSchema<NodeSecurityAdvisory> SCHEMA_V1 = CanonicalSchema.<NodeSecurityAdvisory>newBuilder()
            .repeatedString(1, NodeSecurityAdvisory::mediators)
            .repeatedString(2, NodeSecurityAdvisory::refundAgents)
            .repeatedString(3, NodeSecurityAdvisory::seedNodes)
            .repeatedString(4, NodeSecurityAdvisory::btcNodes)
            .repeatedString(5, NodeSecurityAdvisory::priceRelayNodes)
            .build();

    public NodeSecurityAdvisory {
        mediators = List.copyOf(mediators);
        refundAgents = List.copyOf(refundAgents);
        seedNodes = List.copyOf(seedNodes);
        btcNodes = List.copyOf(btcNodes);
        priceRelayNodes = List.copyOf(priceRelayNodes);
    }

    static NodeSecurityAdvisory fromProto(protobuf.NodeSecurityAdvisory proto) {
        return new NodeSecurityAdvisory(proto.getMediatorsList(),
                proto.getRefundAgentsList(),
                proto.getSeedNodesList(),
                proto.getBtcNodesList(),
                proto.getPriceRelayNodesList());
    }

    @Override
    public SecurityAdvisoryType getType() {
        return SecurityAdvisoryType.NODE;
    }

    @Override
    public boolean isValid() {
        return Stream.of(mediators, refundAgents, seedNodes, btcNodes, priceRelayNodes)
                .allMatch(list -> list.size() <= MAX_ENTRIES) &&
                Stream.of(mediators, refundAgents, seedNodes, btcNodes)
                        .flatMap(List::stream)
                        .allMatch(SecurityAdvisoryContent::isValidNodeAddress) &&
                priceRelayNodes.stream().allMatch(NodeSecurityAdvisory::isValidPriceRelayNode);
    }

    private static boolean isValidPriceRelayNode(String node) {
        return PRICE_RELAY_NODE.matcher(node).matches() && !node.contains(".onion");
    }

    @Override
    public List<SecurityAdvisoryEntry> getEntries() {
        return Stream.of(entries(SecurityAdvisoryEntry.Kind.MEDIATOR, mediators),
                        entries(SecurityAdvisoryEntry.Kind.REFUND_AGENT, refundAgents),
                        entries(SecurityAdvisoryEntry.Kind.SEED_NODE, seedNodes),
                        entries(SecurityAdvisoryEntry.Kind.BTC_NODE, btcNodes),
                        entries(SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE, priceRelayNodes))
                .flatMap(stream -> stream)
                .distinct()
                .toList();
    }

    private static Stream<SecurityAdvisoryEntry> entries(SecurityAdvisoryEntry.Kind kind, List<String> addresses) {
        return addresses.stream().map(address -> new SecurityAdvisoryEntry(kind, address));
    }

    @Override
    public void addToProto(protobuf.SecurityAdvisory.Builder builder) {
        builder.setNodeSecurityAdvisory(protobuf.NodeSecurityAdvisory.newBuilder()
                .addAllMediators(mediators)
                .addAllRefundAgents(refundAgents)
                .addAllSeedNodes(seedNodes)
                .addAllBtcNodes(btcNodes)
                .addAllPriceRelayNodes(priceRelayNodes));
    }
}
