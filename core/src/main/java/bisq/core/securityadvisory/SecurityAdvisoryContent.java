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

import java.util.List;
import java.util.regex.Pattern;

public sealed interface SecurityAdvisoryContent permits SoftwareSecurityAdvisory, TradeSecurityAdvisory, NodeSecurityAdvisory {
    // A list in a security advisory has at most this many entries. Long entries reach the limit of the size of a security advisory before,
    // see SignedSecurityAdvisory.
    int MAX_ENTRIES = 2000;
    // Addresses are compared as text, so an entry in another spelling would have no effect
    Pattern NODE_ADDRESS = Pattern.compile("[a-z0-9.-]{1,100}:[1-9][0-9]{0,4}");
    int MAX_PORT = 65535;

    static boolean isValidNodeAddress(String address) {
        if (!NODE_ADDRESS.matcher(address).matches()) {
            return false;
        }
        int colon = address.lastIndexOf(':');
        return Integer.parseInt(address.substring(colon + 1)) <= MAX_PORT;
    }

    SecurityAdvisoryType getType();

    boolean isValid();

    List<SecurityAdvisoryEntry> getEntries();

    void addToProto(protobuf.SecurityAdvisory.Builder builder);
}
