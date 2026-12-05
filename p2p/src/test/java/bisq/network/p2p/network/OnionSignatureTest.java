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

import bisq.network.p2p.NodeAddress;
import bisq.network.tor.onionservice.OnionServiceKey;

import java.util.HexFormat;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OnionSignatureTest {
    // The stored Tor secret, onion address and empty-message signature for RFC 8032 section 7.1, test 1.
    private static final String EXPANDED_KEY =
            "MHyDhk8oM8tCei7xwAoBPP3/J2jZgMCjpSDwBpBN6U+bTwr+KAt0aneGhOdUQlAgV7dHOgPwj5b1o46Sh+Afjw==";
    private static final String HOST = "25njqamcweflpvkl73j4szahhihoc4xt3ktcgjnpaingr5yhkenl5sid.onion";
    private static final byte[] MESSAGE = new byte[0];
    private static final byte[] SIGNATURE = HexFormat.of().parseHex(
            "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
            "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b");

    @Test
    void matchesRfc8032UsingExistingTorKey() {
        OnionSignature signer = new OnionSignature(new OnionServiceKey(HOST, EXPANDED_KEY));
        assertArrayEquals(SIGNATURE, signer.sign(MESSAGE));
        assertTrue(OnionSignature.verify(new NodeAddress(HOST, 9999), MESSAGE, SIGNATURE));
        assertFalse(OnionSignature.verify(new NodeAddress(HOST, 9999), new byte[] {1}, SIGNATURE));
        assertFalse(OnionSignature.verify(new NodeAddress(HOST, 9999), MESSAGE, new byte[63]));
    }

    @Test
    void rejectsNonCanonicalOrInvalidAddress() {
        for (String invalid : new String[] {"localhost", HOST.substring(1), HOST.toUpperCase(Locale.ROOT),
                HOST.replace("nl5sid", "nl4sid"), HOST.replace("nl5sid", "nl5sie"), HOST.replace("n", "#")}) {
            assertFalse(OnionSignature.verify(new NodeAddress(invalid, 9999), MESSAGE, SIGNATURE));
        }
        assertFalse(OnionSignature.verify(new NodeAddress(HOST, 0), MESSAGE, SIGNATURE));
        assertFalse(OnionSignature.verify(new NodeAddress(HOST, 65536), MESSAGE, SIGNATURE));
    }

    @Test
    void rejectsSmallOrderIdentityAndMismatchedLocalKey() {
        byte[] identity = new byte[32];
        identity[0] = 1;
        String host = OnionServiceKeyStorage.toOnionAddress(identity);
        assertFalse(OnionSignature.verify(new NodeAddress(host, 9999), MESSAGE, SIGNATURE));
        assertThrows(IllegalArgumentException.class, () -> new OnionSignature(new OnionServiceKey(host, EXPANDED_KEY)));
    }
}
