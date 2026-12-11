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

package bisq.network.p2p.network;

import com.google.protobuf.ByteString;

import java.util.LinkedHashSet;

/** Remembers the most recent signed proof nonces received by this onion service. */
final class OnionProofReplayStore {
    private final LinkedHashSet<ByteString> nonces = new LinkedHashSet<>();
    private final int capacity;

    OnionProofReplayStore(int capacity) {
        this.capacity = capacity;
    }

    synchronized boolean consume(ByteString nonce) {
        if (!nonces.add(nonce)) {
            return false;
        }
        if (nonces.size() > capacity) {
            nonces.removeFirst();
        }
        return true;
    }
}
