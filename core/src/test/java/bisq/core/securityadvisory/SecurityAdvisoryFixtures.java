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

import bisq.core.filter.PaymentAccountFilter;
import bisq.core.filter.PaymentAccountFilterMatcher;

import bisq.common.config.Config;
import bisq.common.crypto.Hash;
import bisq.common.util.Hex;

import com.google.protobuf.UnknownFieldSet;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class SecurityAdvisoryFixtures {
    private static final Map<SecurityAdvisoryType, List<PgpTestKey>> KEYS_BY_TYPE = Stream.of(SecurityAdvisoryType.values())
            .collect(Collectors.toMap(type -> type, type -> List.of(PgpTestKey.generate(), PgpTestKey.generate())));
    public static final SecurityAdvisorySigners SIGNERS = new SecurityAdvisorySigners(KEYS_BY_TYPE.entrySet().stream()
            .collect(Collectors.toMap(Map.Entry::getKey,
                    entry -> entry.getValue().stream().map(SecurityAdvisoryFixtures::toSigner).toList())));

    public static final SoftwareSecurityAdvisory SOFTWARE_SECURITY_ADVISORY = new SoftwareSecurityAdvisory("99.0.0", "", true, false, true, false, false);
    public static final TradeSecurityAdvisory TRADE_SECURITY_ADVISORY = new TradeSecurityAdvisory(List.of("trader.onion:9999"),
            List.of(accountFilter("DE123")));
    public static final NodeSecurityAdvisory NODE_SECURITY_ADVISORY = new NodeSecurityAdvisory(List.of("mediator.onion:9999"),
            List.of("refundagent.onion:9999"),
            List.of("seed.onion:8000"),
            List.of("btcnode.onion:8333"),
            List.of("pricenode"));
    // A field which schema version 1 lacks
    static final UnknownFieldSet UNKNOWN_FIELD = UnknownFieldSet.newBuilder()
            .addField(1000, UnknownFieldSet.Field.newBuilder().addVarint(1).build())
            .build();

    // The first of the two keys which can sign security advisories of the type
    public static PgpTestKey signerKey(SecurityAdvisoryType type) {
        return KEYS_BY_TYPE.get(type).get(0);
    }

    public static PgpTestKey otherSignerKey(SecurityAdvisoryType type) {
        return KEYS_BY_TYPE.get(type).get(1);
    }

    public static SecurityAdvisorySigner toSigner(PgpTestKey key) {
        return key.toSigner();
    }

    public static PaymentAccountFilter accountFilter(String iban) {
        return new PaymentAccountFilter("SEPA", "getIban",
                PaymentAccountFilterMatcher.hashValue("SEPA", "getIban", iban));
    }

    public static SecurityAdvisory securityAdvisory(SecurityAdvisoryContent content, long date) {
        return new SecurityAdvisory(Config.baseCurrencyNetwork().name(), date, content);
    }

    public static SignedSecurityAdvisory signedSecurityAdvisory(SecurityAdvisoryContent content, long date) {
        return signedSecurityAdvisory(content, date, signerKey(content.getType()));
    }

    public static SignedSecurityAdvisory signedSecurityAdvisory(SecurityAdvisoryContent content, long date, PgpTestKey key) {
        return sign(securityAdvisory(content, date), key);
    }

    // As the signer does with the command and the window
    public static SignedSecurityAdvisory sign(SecurityAdvisory securityAdvisory, PgpTestKey key) {
        return SecurityAdvisorySigners.withPgpSignature(securityAdvisory, key.signArmored(SecurityAdvisorySigners.getTextToSign(securityAdvisory)));
    }

    // Signs the bytes as they are, like a version which knows more fields or schema versions would
    static SignedSecurityAdvisory signBytes(byte[] securityAdvisoryBytes, PgpTestKey key) {
        return signBytes(securityAdvisoryBytes, 1, key);
    }

    static SignedSecurityAdvisory signBytes(byte[] securityAdvisoryBytes, int schemaVersion, PgpTestKey key) {
        return new SignedSecurityAdvisory(securityAdvisoryBytes,
                key.sign("bisq-notice-v" + schemaVersion + ":" + Hex.encode(Hash.getSha256Hash(securityAdvisoryBytes))));
    }

    // The same signature with the header of the new packet format of OpenPGP
    static SignedSecurityAdvisory withOtherSignatureEncoding(SignedSecurityAdvisory signedSecurityAdvisory) {
        byte[] signature = signedSecurityAdvisory.getSignature();
        signature[0] = (byte) 0xC2;
        return new SignedSecurityAdvisory(signedSecurityAdvisory.getSecurityAdvisoryBytes(), signature);
    }
}
