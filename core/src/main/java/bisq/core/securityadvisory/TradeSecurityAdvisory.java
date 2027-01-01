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

import bisq.common.encoding.canonical.CanonicalSchema;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Traders whose accounts were banned for trade violations. The account data is published as hash only.
 */
public record TradeSecurityAdvisory(List<String> nodeAddressesBannedFromTrading,
                          List<PaymentAccountFilter> bannedPaymentAccounts) implements SecurityAdvisoryContent {
    // As the IDs of all payment methods are written. Another ID would match no account.
    private static final Pattern PAYMENT_METHOD_ID = Pattern.compile("[A-Z0-9_]{1,100}");
    private static final Pattern GETTER = Pattern.compile("get[A-Z][A-Za-z0-9]{0,60}");
    // The fields which identify an account or its holder, see docs/specifications/application/security-advisory-decisions.md
    private static final Set<String> IDENTIFYING_GETTERS = Set.of(
            "getAccountData", "getAccountHolderId", "getAccountHolderName", "getAccountId", "getAccountNr",
            "getAccountOwner", "getAddress", "getBankAccountName", "getBankAccountNumber", "getBeneficiaryAccountNr",
            "getBeneficiaryAddress", "getBeneficiaryName", "getBeneficiaryPhone", "getCashTag", "getContact",
            "getEmail", "getEmailOrMobileNr", "getHolderAddress", "getHolderEmail", "getHolderName", "getHolderTaxId",
            "getIban", "getId", "getMobileNr", "getMobileNumber", "getNationalAccountId", "getOwnerId", "getPayid",
            "getPixKey", "getPostalAddress", "getPromptPayId", "getUserName", "getVenmoUserName",
            "getVirtualPaymentAddress");

    // Its fields in schema version 1 of the security advisory
    static final CanonicalSchema<TradeSecurityAdvisory> SCHEMA_V1 = CanonicalSchema.<TradeSecurityAdvisory>newBuilder()
            .repeatedString(1, TradeSecurityAdvisory::nodeAddressesBannedFromTrading)
            .repeatedCompose(2, TradeSecurityAdvisory::bannedPaymentAccounts, PaymentAccountFilter.SCHEMA)
            .build();

    public TradeSecurityAdvisory {
        nodeAddressesBannedFromTrading = List.copyOf(nodeAddressesBannedFromTrading);
        bannedPaymentAccounts = List.copyOf(bannedPaymentAccounts);
    }

    static TradeSecurityAdvisory fromProto(protobuf.TradeSecurityAdvisory proto) {
        return new TradeSecurityAdvisory(proto.getNodeAddressesBannedFromTradingList(),
                proto.getBannedPaymentAccountsList().stream().map(PaymentAccountFilter::fromProto).toList());
    }

    @Override
    public SecurityAdvisoryType getType() {
        return SecurityAdvisoryType.TRADE;
    }

    public static boolean isValidTrader(String address) {
        return SecurityAdvisoryContent.isValidNodeAddress(address);
    }

    public static boolean isValidPaymentAccount(PaymentAccountFilter account) {
        return PAYMENT_METHOD_ID.matcher(account.getPaymentMethodId()).matches() &&
                GETTER.matcher(account.getGetMethodName()).matches() &&
                PaymentAccountFilterMatcher.isValidHashValue(account.getValue()) &&
                // Answers are kept by the text of the entry, so another spelling would be another entry
                account.getValue().equals(PaymentAccountFilterMatcher.normalizeHashValue(account.getValue()));
    }

    // Nodes accept an account which is named by another field, as a later version can know that it identifies one
    public static boolean identifiesAccount(PaymentAccountFilter account) {
        return IDENTIFYING_GETTERS.contains(account.getGetMethodName());
    }

    @Override
    public boolean isValid() {
        return nodeAddressesBannedFromTrading.size() <= MAX_ENTRIES &&
                bannedPaymentAccounts.size() <= MAX_ENTRIES &&
                nodeAddressesBannedFromTrading.stream().allMatch(TradeSecurityAdvisory::isValidTrader) &&
                bannedPaymentAccounts.stream().allMatch(TradeSecurityAdvisory::isValidPaymentAccount);
    }

    @Override
    public List<SecurityAdvisoryEntry> getEntries() {
        return Stream.concat(nodeAddressesBannedFromTrading.stream()
                                .map(address -> new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADER, address)),
                        bannedPaymentAccounts.stream().filter(TradeSecurityAdvisory::identifiesAccount).map(SecurityAdvisoryEntry::of))
                .distinct()
                .toList();
    }

    @Override
    public void addToProto(protobuf.SecurityAdvisory.Builder builder) {
        builder.setTradeSecurityAdvisory(protobuf.TradeSecurityAdvisory.newBuilder()
                .addAllNodeAddressesBannedFromTrading(nodeAddressesBannedFromTrading)
                .addAllBannedPaymentAccounts(bannedPaymentAccounts.stream()
                        .map(PaymentAccountFilter::toProtoMessage)
                        .toList()));
    }
}
