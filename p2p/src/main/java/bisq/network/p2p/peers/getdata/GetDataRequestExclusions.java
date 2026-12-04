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

package bisq.network.p2p.peers.getdata;

import bisq.network.p2p.network.Connection;
import bisq.network.p2p.peers.getdata.messages.GetDataRequest;
import bisq.network.p2p.storage.P2PDataStorage.ByteArray;

import bisq.common.config.Config;

import com.google.protobuf.CodedOutputStream;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Hashes declined on earlier pages of one data exchange with one peer. */
public final class GetDataRequestExclusions {
    private final Map<ByteArray, BooleanSupplier> declined = new HashMap<>();

    public void excludeWhile(byte[] hash, BooleanSupplier stillDeclined) {
        if (declined.size() < Config.DEFAULT_GET_DATA_REQUEST_HANDLER_MAX_ENTRIES)
            declined.putIfAbsent(new ByteArray(hash), stillDeclined);
    }

    public void applyTo(GetDataRequest request) {
        declined.values().removeIf(stillDeclined -> !stillDeclined.getAsBoolean());
        if (declined.isEmpty())
            return;

        // Allow for growth of the envelope's nested length prefix.
        int remaining = Connection.getMaxPermittedMessageSize() - request.toProtoNetworkEnvelope().getSerializedSize() - 4;
        for (ByteArray hash : declined.keySet()) {
            int size = CodedOutputStream.computeByteArraySize(1, hash.bytes);
            if (size > remaining)
                break;
            request.getExcludedKeys().add(hash.bytes);
            remaining -= size;
        }
    }
}
