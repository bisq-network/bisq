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

public sealed interface NoticeContent permits SoftwareNotice, TradeNotice, NodeNotice {
    // A list in a notice has at most this many entries. Long entries reach the limit of the size of a notice before,
    // see SignedNotice.
    int MAX_ENTRIES = 2000;
    int MAX_ENTRY_LENGTH = 200;

    NoticeType getType();

    boolean isValid();

    List<NoticeEntry> getEntries();

    void addToProto(protobuf.Notice.Builder builder);
}
