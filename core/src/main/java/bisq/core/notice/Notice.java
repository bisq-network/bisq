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

import lombok.Value;

@Value
public class Notice {
    String network;
    long date;
    NoticeContent content;

    public NoticeType getType() {
        return content.getType();
    }

    // The size is limited as well, so a list with long entries can have fewer than its maximum
    public boolean isValid() {
        return content.isValid() && toProtoMessage().getSerializedSize() <= SignedNotice.MAX_NOTICE_SIZE;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // PROTO BUFFER
    ///////////////////////////////////////////////////////////////////////////////////////////

    protobuf.Notice toProtoMessage() {
        protobuf.Notice.Builder builder = protobuf.Notice.newBuilder()
                .setNetwork(network)
                .setDate(date);
        content.addToProto(builder);
        return builder.build();
    }

    // Fields which a later version adds are ignored. The signature still covers them, as it covers the bytes.
    static Notice fromProto(protobuf.Notice proto) {
        NoticeContent content = switch (proto.getContentCase()) {
            case SOFTWARE_NOTICE -> SoftwareNotice.fromProto(proto.getSoftwareNotice());
            case TRADE_NOTICE -> TradeNotice.fromProto(proto.getTradeNotice());
            case NODE_NOTICE -> NodeNotice.fromProto(proto.getNodeNotice());
            case CONTENT_NOT_SET -> throw new IllegalArgumentException("The type of the notice is unknown");
        };
        return new Notice(proto.getNetwork(), proto.getDate(), content);
    }
}
