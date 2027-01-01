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

import bisq.common.crypto.PgpPublicKey;

import java.nio.charset.StandardCharsets;

/**
 * A PGP key which can sign security advisories. Its owner signs with a PGP program, so Bisq never gets the private key.
 */
public record SecurityAdvisorySigner(PgpPublicKey publicKey) {
    /**
     * @return the fingerprint, which users and signers compare
     */
    public String getId() {
        return publicKey.getFingerprint();
    }

    /**
     * @param signature can come from anyone and contain anything
     */
    public boolean hasSigned(String text, byte[] signature) {
        return publicKey.hasSigned(text.getBytes(StandardCharsets.UTF_8), signature);
    }
}
