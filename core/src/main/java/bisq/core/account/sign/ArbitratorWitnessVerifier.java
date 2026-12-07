/*
 * This file is part of Bisq.
 *
 * bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.core.account.sign;

import bisq.core.support.dispute.arbitration.arbitrator.ArbitratorManager;

import bisq.common.util.Utilities;

import org.bitcoinj.core.ECKey;

import java.security.SignatureException;

import java.time.Instant;

import java.nio.charset.StandardCharsets;

import java.math.BigInteger;

import java.util.Arrays;
import java.util.Base64;

final class ArbitratorWitnessVerifier {
    // The last witness of a mainnet arbitrator is from 2021-01-25, and no code creates one anymore. A witness that the
    // network relays is dated within a day of its receipt, so a copy of an arbitrator's witness that someone relays
    // now cannot be dated earlier. Only seed nodes serve older witnesses, in the initial data.
    static final long MAINNET_ARBITRATOR_WITNESS_DATE_LIMIT = Instant.parse("2021-02-01T00:00:00Z").toEpochMilli();

    private ArbitratorWitnessVerifier() {
    }

    static boolean verifyForStorage(SignedWitness witness,
                                    @SuppressWarnings("deprecation") ArbitratorManager arbitrators) {
        // A compressed secp256k1 key, a HASH160 and a 65-byte Bitcoin signature in padded Base64.
        if (witness.getSignerPubKey().length != 33 || witness.getAccountAgeWitnessHash().length != 20 ||
                witness.getSignature().length != 88) {
            return false;
        }

        String signer = Utilities.encodeToHex(witness.getSignerPubKey());
        // Keep historical mainnet data across changes of the local dev privilege key setting.
        boolean signerAllowed = arbitrators.isLegacyArbitratorPublicKey(signer)
                ? witness.getDate() < MAINNET_ARBITRATOR_WITNESS_DATE_LIMIT
                : arbitrators.isPublicKeyInList(signer);
        if (!signerAllowed) {
            return false;
        }

        try {
            return verifySignature(witness, ECKey.fromPublicOnly(witness.getSignerPubKey()));
        } catch (SignatureException | RuntimeException e) {
            return false;
        }
    }

    static boolean verifySignature(SignedWitness witness, ECKey key) throws SignatureException {
        if (!isCanonicalMessageSignature(witness.getSignature(), key)) {
            return false;
        }
        key.verifyMessage(Utilities.encodeToHex(witness.getAccountAgeWitnessHash()),
                new String(witness.getSignature(), StandardCharsets.UTF_8));
        return true;
    }

    // bitcoinj signs a message as 65 bytes in padded Base64: a header with the recovery id and the compressed flag of
    // the key, then r and a low s
    private static boolean isCanonicalMessageSignature(byte[] signatureBase64, ECKey key) {
        byte[] signature;
        try {
            signature = Base64.getDecoder().decode(signatureBase64);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (signature.length != 65 || !Arrays.equals(Base64.getEncoder().encode(signature), signatureBase64)) {
            return false;
        }
        int header = signature[0] & 0xFF;
        boolean isCompressed = header >= 31;
        if (header < 27 || header > 34 || isCompressed != key.isCompressed()) {
            return false;
        }
        BigInteger s = new BigInteger(1, Arrays.copyOfRange(signature, 33, 65));
        return s.compareTo(ECKey.HALF_CURVE_ORDER) <= 0;
    }
}
