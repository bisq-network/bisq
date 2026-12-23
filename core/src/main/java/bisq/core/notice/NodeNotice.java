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

import bisq.common.encoding.canonical.CanonicalSchema;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Nodes to avoid. A notice cannot add a node.
 */
public record NodeNotice(List<String> mediators,
                         List<String> refundAgents,
                         List<String> seedNodes,
                         List<String> btcNodes,
                         List<String> priceRelayNodes) implements NoticeContent {
    // Addresses are compared as text, so an entry in another spelling would have no effect
    private static final Pattern NODE_ADDRESS = Pattern.compile("[a-z0-9.-]{1,100}:[1-9][0-9]{0,4}");
    // A price relay node is compared without the protocol, the slashes and .onion
    private static final Pattern PRICE_RELAY_NODE = Pattern.compile("[a-z0-9.:-]{1,100}");

    // Its fields in schema version 1 of the notice
    static final CanonicalSchema<NodeNotice> SCHEMA_V1 = CanonicalSchema.<NodeNotice>newBuilder()
            .repeatedString(1, NodeNotice::mediators)
            .repeatedString(2, NodeNotice::refundAgents)
            .repeatedString(3, NodeNotice::seedNodes)
            .repeatedString(4, NodeNotice::btcNodes)
            .repeatedString(5, NodeNotice::priceRelayNodes)
            .build();

    public NodeNotice {
        mediators = List.copyOf(mediators);
        refundAgents = List.copyOf(refundAgents);
        seedNodes = List.copyOf(seedNodes);
        btcNodes = List.copyOf(btcNodes);
        priceRelayNodes = List.copyOf(priceRelayNodes);
    }

    static NodeNotice fromProto(protobuf.NodeNotice proto) {
        return new NodeNotice(proto.getMediatorsList(),
                proto.getRefundAgentsList(),
                proto.getSeedNodesList(),
                proto.getBtcNodesList(),
                proto.getPriceRelayNodesList());
    }

    @Override
    public NoticeType getType() {
        return NoticeType.NODE;
    }

    @Override
    public boolean isValid() {
        return Stream.of(mediators, refundAgents, seedNodes, btcNodes, priceRelayNodes)
                .allMatch(list -> list.size() <= MAX_ENTRIES) &&
                Stream.of(mediators, refundAgents, seedNodes, btcNodes)
                        .flatMap(List::stream)
                        .allMatch(address -> NODE_ADDRESS.matcher(address).matches()) &&
                priceRelayNodes.stream().allMatch(NodeNotice::isValidPriceRelayNode);
    }

    private static boolean isValidPriceRelayNode(String node) {
        return PRICE_RELAY_NODE.matcher(node).matches() && !node.contains(".onion");
    }

    @Override
    public List<NoticeEntry> getEntries() {
        return Stream.of(entries(NoticeEntry.Kind.MEDIATOR, mediators),
                        entries(NoticeEntry.Kind.REFUND_AGENT, refundAgents),
                        entries(NoticeEntry.Kind.SEED_NODE, seedNodes),
                        entries(NoticeEntry.Kind.BTC_NODE, btcNodes),
                        entries(NoticeEntry.Kind.PRICE_RELAY_NODE, priceRelayNodes))
                .flatMap(stream -> stream)
                .distinct()
                .toList();
    }

    private static Stream<NoticeEntry> entries(NoticeEntry.Kind kind, List<String> addresses) {
        return addresses.stream().map(address -> new NoticeEntry(kind, address));
    }

    @Override
    public void addToProto(protobuf.Notice.Builder builder) {
        builder.setNodeNotice(protobuf.NodeNotice.newBuilder()
                .addAllMediators(mediators)
                .addAllRefundAgents(refundAgents)
                .addAllSeedNodes(seedNodes)
                .addAllBtcNodes(btcNodes)
                .addAllPriceRelayNodes(priceRelayNodes));
    }
}
