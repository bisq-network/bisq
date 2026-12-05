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

import com.google.common.io.BaseEncoding;

import net.i2p.crypto.eddsa.EdDSAEngine;
import net.i2p.crypto.eddsa.EdDSAPrivateKey;
import net.i2p.crypto.eddsa.spec.EdDSANamedCurveTable;
import net.i2p.crypto.eddsa.spec.EdDSAPrivateKeySpec;

import org.bouncycastle.math.ec.rfc8032.Ed25519;

import java.security.GeneralSecurityException;

import java.util.Arrays;
import java.util.Base64;

/**
 * Signs with the expanded Ed25519 key of the onion service and verifies against the public key in an onion address.
 * <p>
 * Bisq 1 keeps only the 64-byte expanded key that Tor's ADD_ONION takes, not the seed it came from
 * (docs/specifications/network/onion-service-identity.md). The Ed25519 signers of Bouncy Castle and of the JDK accept
 * only a 32-byte seed and hash it into the expanded key, and the Bouncy Castle code that signs with an expanded key is
 * not public. Bisq 2 can use Bouncy Castle because it stores the seed. Signing here therefore uses the I2P EdDSA
 * implementation, which accepts the expanded key. Writing the signing arithmetic in Bisq instead would put own code,
 * which must be constant-time to be safe, on the node's identity key. A new seed-based key would change the onion
 * address.
 * Verification needs no private key and uses Bouncy Castle.
 */
final class OnionSignature {
    private static final BaseEncoding ONION_BASE32 = BaseEncoding.base32().lowerCase().omitPadding();
    private final EdDSAPrivateKey privateKey;

    OnionSignature(OnionServiceKey key) {
        byte[] expandedKey = Base64.getDecoder().decode(key.getBase64SecretScalar());
        privateKey = new EdDSAPrivateKey(new EdDSAPrivateKeySpec(EdDSANamedCurveTable.ED_25519_CURVE_SPEC, expandedKey));
        if (!OnionServiceKeyStorage.toOnionAddress(privateKey.getAbyte()).equals(key.getOnionAddress())) {
            throw new IllegalArgumentException("Onion signing key does not match the onion address");
        }
    }

    byte[] sign(byte[] payload) {
        try {
            EdDSAEngine signer = new EdDSAEngine();
            signer.initSign(privateKey);
            return signer.signOneShot(payload);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not sign the onion address proof", e);
        }
    }

    static boolean verify(NodeAddress sender, byte[] payload, byte[] signature) {
        String host = sender.getHostName();
        if (signature.length != Ed25519.SIGNATURE_SIZE || sender.getPort() < 1 || sender.getPort() > 65535 ||
                host.length() != 62 || !host.endsWith(".onion")) {
            return false;
        }

        String encoded = host.substring(0, 56);
        if (!ONION_BASE32.canDecode(encoded)) {
            return false;
        }
        byte[] publicKey = Arrays.copyOf(ONION_BASE32.decode(encoded), Ed25519.PUBLIC_KEY_SIZE);
        if (!OnionServiceKeyStorage.toOnionAddress(publicKey).equals(host)) {
            return false;
        }

        Ed25519.PublicPoint point = Ed25519.validatePublicKeyFullExport(publicKey, 0);
        return point != null && Ed25519.verify(signature, 0, point, payload, 0, payload.length);
    }
}
