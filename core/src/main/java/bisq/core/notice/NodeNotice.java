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
        return PRICE_RELAY_NODE.matcher(node).matches() && !node.endsWith(".onion");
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
