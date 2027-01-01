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


package bisq.desktop.main.securityadvisory;

import bisq.core.locale.Res;
import bisq.core.securityadvisory.SecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryContent;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.SignedSecurityAdvisory;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.annotation.Nullable;

/**
 * The security advisory which a signer creates. It replaces the current security advisory of its type with all its entries, so it refers to
 * the one from which the signer has started. See docs/specifications/application/security-advisories.md.
 */
class SecurityAdvisoryDraft {
    private final SecurityAdvisoryService securityAdvisoryService;
    private final SecurityAdvisoryType type;
    private Optional<String> baseSecurityAdvisoryId;
    // Null while other nodes would refuse it. It stays the same until its entries change, as a PGP signature is
    // created outside of Bisq.
    @Nullable
    private SecurityAdvisory securityAdvisory;

    SecurityAdvisoryDraft(SecurityAdvisoryService securityAdvisoryService, SecurityAdvisoryType type) {
        this.securityAdvisoryService = securityAdvisoryService;
        this.type = type;
        baseSecurityAdvisoryId = securityAdvisoryService.getSecurityAdvisoryId(type);
    }

    SecurityAdvisoryContent getCurrentContent() {
        return securityAdvisoryService.getSecurityAdvisory(type)
                .map(SecurityAdvisory::getContent)
                .orElseGet(() -> SecurityAdvisoryFields.toContent(type, Map.of()));
    }

    /**
     * @return the ID of the security advisory which the draft replaces, empty if there is none
     */
    Optional<String> getBaseSecurityAdvisoryId() {
        return baseSecurityAdvisoryId;
    }

    /**
     * Lets the draft replace the current security advisory. If that is another one than before, the signer has to check the
     * changes and to sign again. Otherwise the draft stays the same.
     */
    void startFromCurrentSecurityAdvisory() {
        Optional<String> currentSecurityAdvisoryId = securityAdvisoryService.getSecurityAdvisoryId(type);
        if (!currentSecurityAdvisoryId.equals(baseSecurityAdvisoryId)) {
            baseSecurityAdvisoryId = currentSecurityAdvisoryId;
            // The new security advisory needs a later date than the one which has arrived
            securityAdvisory = null;
        }
    }

    /**
     * @return what the signer signs, empty while other nodes would refuse it
     */
    Optional<SecurityAdvisory> getSecurityAdvisory() {
        return Optional.ofNullable(securityAdvisory);
    }

    /**
     * @param fields what the signer has entered
     * @return what the signer has to know about it
     */
    String update(Map<SecurityAdvisoryEntry.Kind, List<String>> fields) {
        List<String> invalidValues = SecurityAdvisoryFields.getInvalidValues(type, fields);
        if (!invalidValues.isEmpty()) {
            return refuse(Res.get("noticeSigner.invalidValues", String.join(", ", invalidValues)));
        }
        SecurityAdvisoryContent currentContent = getCurrentContent();
        SecurityAdvisoryFields.UnmatchedAccounts unmatchedAccounts = SecurityAdvisoryFields.getUnmatchedAccounts(currentContent, fields);
        if (!unmatchedAccounts.added().isEmpty()) {
            return refuse(Res.get("noticeSigner.unmatchedAccounts.added",
                    String.join(", ", unmatchedAccounts.added())));
        }

        SecurityAdvisoryContent content = SecurityAdvisoryFields.toContent(type, fields);
        if (securityAdvisory == null || !securityAdvisory.getContent().equals(content)) {
            securityAdvisory = securityAdvisoryService.newSecurityAdvisory(content);
        }
        if (!securityAdvisory.isValid()) {
            // Each value is valid, so there are too many
            return refuse(Res.get("noticeSigner.tooManyEntries", SecurityAdvisoryContent.MAX_ENTRIES));
        }
        return Stream.of(describe(SecurityAdvisoryFields.getChanges(currentContent, content)),
                        unmatchedAccounts.kept().isEmpty() ? "" : Res.get("noticeSigner.unmatchedAccounts.kept",
                                String.join(", ", unmatchedAccounts.kept())))
                .filter(text -> !text.isEmpty())
                .collect(Collectors.joining("\n"));
    }

    /**
     * @return what the signer has to confirm before the security advisory is published
     */
    Optional<String> getWarning() {
        // The node can have missed the current security advisory
        if (baseSecurityAdvisoryId.isEmpty()) {
            return Optional.of(Res.get("noticeSigner.noCurrentNotice"));
        }
        return securityAdvisoryService.hasInitialData() ?
                Optional.empty() :
                Optional.of(Res.get("noticeSigner.noInitialData"));
    }

    /**
     * @return for how many older security advisories of this node the publication has sent a removal
     * @throws IllegalArgumentException with a message for the signer if the security advisory was not published. If another security advisory
     *                                  has arrived since the signer started, the draft refers to that one from now on,
     *                                  and the signer has to check the changes and to sign again.
     */
    int publish(SignedSecurityAdvisory signedSecurityAdvisory) {
        try {
            return securityAdvisoryService.publish(signedSecurityAdvisory, baseSecurityAdvisoryId);
        } catch (IllegalArgumentException e) {
            startFromCurrentSecurityAdvisory();
            throw e;
        }
    }

    private String refuse(String reason) {
        securityAdvisory = null;
        return reason;
    }

    private String describe(SecurityAdvisoryFields.Changes changes) {
        if (changes.isEmpty()) {
            return Res.get(securityAdvisoryService.getSecurityAdvisory(type).isPresent() ?
                    "noticeSigner.changes.none" :
                    "noticeSigner.changes.noEntries");
        }
        return Stream.of(describe("noticeSigner.changes.added", changes.added()),
                        describe("noticeSigner.changes.removed", changes.removed()))
                .filter(text -> !text.isEmpty())
                .collect(Collectors.joining("\n"));
    }

    private static String describe(String key, List<SecurityAdvisoryEntry> entries) {
        if (entries.isEmpty()) {
            return "";
        }
        Map<SecurityAdvisoryEntry.Kind, List<String>> valuesByKind = entries.stream()
                .collect(Collectors.groupingBy(SecurityAdvisoryEntry::kind,
                        () -> new EnumMap<>(SecurityAdvisoryEntry.Kind.class),
                        Collectors.mapping(SecurityAdvisoryEntry::value, Collectors.toList())));
        return Res.get(key) + "\n" + valuesByKind.entrySet().stream()
                .map(entry -> "- " + Res.get("noticeSigner.field." + entry.getKey().name()) +
                        (SecurityAdvisoryFields.isFlag(entry.getKey()) ? "" : ": " + String.join(", ", entry.getValue())))
                .collect(Collectors.joining("\n"));
    }
}
