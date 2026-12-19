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

import bisq.common.crypto.PgpPublicKey;
import bisq.common.util.Base64;
import bisq.common.util.Hex;

import org.bitcoinj.core.ECKey;

import java.nio.charset.StandardCharsets;

import java.security.SignatureException;

/**
 * A public key which can sign notices.
 */
public sealed interface NoticeSigner {
    /**
     * @return what users and signers compare: the fingerprint of a PGP key, or a Bitcoin public key in hex
     */
    String getId();

    /**
     * @param signature can come from anyone and contain anything
     */
    boolean hasSigned(String text, byte[] signature);

    /**
     * Its owner signs with a PGP program, so Bisq never gets the private key.
     */
    record PgpKey(PgpPublicKey publicKey) implements NoticeSigner {
        @Override
        public String getId() {
            return publicKey.getFingerprint();
        }

        @Override
        public boolean hasSigned(String text, byte[] signature) {
            return publicKey.hasSigned(text.getBytes(StandardCharsets.UTF_8), signature);
        }
    }

    record BitcoinKey(String publicKeyAsHex) implements NoticeSigner {
        private static final int SIGNATURE_LENGTH = 65;

        @Override
        public String getId() {
            return publicKeyAsHex;
        }

        @Override
        public boolean hasSigned(String text, byte[] signature) {
            // The verification would ignore further bytes
            if (signature.length != SIGNATURE_LENGTH) {
                return false;
            }
            try {
                ECKey.fromPublicOnly(Hex.decode(publicKeyAsHex)).verifyMessage(text, Base64.encode(signature));
                return true;
            } catch (SignatureException | RuntimeException e) {
                return false;
            }
        }
    }
}
