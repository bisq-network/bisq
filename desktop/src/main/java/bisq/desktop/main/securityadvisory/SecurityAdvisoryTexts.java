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

import bisq.desktop.util.DisplayUtils;

import bisq.core.locale.Res;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.securityadvisory.SecurityAdvisorySigner;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.PendingSecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryContent;
import bisq.core.securityadvisory.SecurityAdvisoryDecisionService;
import bisq.core.offer.TradeKind;

import java.util.Date;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import javax.annotation.Nullable;

/**
 * The texts are fixed for each type of security advisory, as a security advisory carries no message of the signers.
 */
class SecurityAdvisoryTexts {
    static String getHeadline(SecurityAdvisoryType type) {
        return Res.get("notice.headline." + type.name());
    }

    /**
     * @param stopsWhichGoOn those of the entries whose stop stays in force, as the user has accepted it for another
     *                       version
     * @param isInformation  whether the choice of the user has answered the entries, so that there is no question
     */
    static String getDescription(SecurityAdvisoryType type, List<SecurityAdvisoryEntry> entries, List<SecurityAdvisoryEntry> stopsWhichGoOn,
                                 boolean isInformation) {
        return switch (type) {
            case SOFTWARE -> Res.get("notice.software") + "\n" + entries.stream()
                    .map(entry -> "- " + getStop(entry, stopsWhichGoOn.contains(entry), isInformation))
                    .collect(Collectors.joining("\n"));
            // No details, so that the security advisory does not expose the traders
            case TRADE -> isInformation ?
                    Res.get("notice.trade") :
                    Res.get("notice.trade") + " " + Res.get("notice.trade.question");
            case NODE -> Res.get("notice.node") + "\n" + groupByKind(entries).entrySet().stream()
                    .map(entry -> "- " + getNumberOfNodes(entry.getKey(), entry.getValue()))
                    .collect(Collectors.joining("\n")) + "\n\n" + Res.get("notice.node.effect");
        };
    }

    /**
     * @param automaticAnswer whether the choice of the user has accepted or rejected the entries, or null if they wait
     *                        for an answer
     * @return empty if no restart is needed for the entries
     */
    static Optional<String> getRestartHint(List<SecurityAdvisoryEntry> entries, @Nullable Boolean automaticAnswer) {
        if (entries.stream().noneMatch(SecurityAdvisoryEntry::isAvoidedOnlyAfterRestart) || Boolean.FALSE.equals(automaticAnswer)) {
            return Optional.empty();
        }
        return Optional.of(Res.get(automaticAnswer == null ? "notice.node.restart" : "notice.node.restartAccepted"));
    }

    /**
     * @return what the security advisory recommends, also if this version does not need it
     */
    static String getFields(SecurityAdvisoryContent content) {
        Map<SecurityAdvisoryEntry.Kind, List<String>> fields = SecurityAdvisoryFields.toFields(content);
        return Res.get("notice." + content.getType().name().toLowerCase(Locale.ROOT)) + "\n" +
                SecurityAdvisoryFields.getKinds(content.getType()).stream()
                        .filter(kind -> !fields.get(kind).isEmpty())
                        // The signer can have repeated a value, which still is one entry
                        .map(kind -> "- " + getField(kind, fields.get(kind).stream().distinct().toList(), content))
                        .collect(Collectors.joining("\n"));
    }

    private static String getField(SecurityAdvisoryEntry.Kind kind, List<String> values, SecurityAdvisoryContent content) {
        return switch (kind.getType()) {
            case SOFTWARE -> {
                SecurityAdvisoryEntry entry = new SecurityAdvisoryEntry(kind, values.get(0));
                yield content.getEntries().contains(entry) ?
                        getStop(entry, false, true) :
                        Res.get("notice.active.versionReached." + kind.name(), entry.value());
            }
            // No details, so that the window does not expose the traders
            case TRADE -> Res.get("notice.active." + kind.name(), values.size());
            case NODE -> getNumberOfNodes(kind, values);
        };
    }

    /**
     * @return whether the node follows the entries, empty if there are none which concern it
     */
    static Optional<String> getDecision(List<SecurityAdvisoryEntry> entries, SecurityAdvisoryDecisionService securityAdvisoryDecisionService) {
        if (entries.isEmpty()) {
            return Optional.empty();
        }
        if (entries.stream().anyMatch(entry -> securityAdvisoryDecisionService.getAnswer(entry).isEmpty())) {
            return Optional.of(Res.get("notice.active.pending"));
        }
        long numApplied = entries.stream().filter(securityAdvisoryDecisionService::isApplied).count();
        return Optional.of(Res.get(numApplied == entries.size() ? "notice.active.applied" :
                numApplied == 0 ? "notice.active.declined" : "notice.active.partlyApplied"));
    }

    private static String getStop(SecurityAdvisoryEntry entry, boolean goesOn, boolean isInformation) {
        String stop = Res.get("notice.software." + entry.kind().name(), entry.value());
        if (!goesOn) {
            return stop;
        }
        return Res.get(isInformation ? "notice.software.goesOnWithoutQuestion" : "notice.software.goesOn", stop);
    }

    // Says only what the answer changes. Another source can stop new trades as well.
    static String getEffectUntilAnswered(Set<TradeKind> pausedTrades) {
        if (pausedTrades.isEmpty()) {
            return Res.get("notice.notPaused");
        }
        // The other kinds never pause without the rest
        return pausedTrades.contains(TradeKind.OTHER) ?
                Res.get("notice.paused.OTHER") :
                pausedTrades.stream()
                        .sorted()
                        .map(tradeKind -> Res.get("notice.paused." + tradeKind.name()))
                        .collect(Collectors.joining("\n"));
    }

    static String getAddresses(List<SecurityAdvisoryEntry> nodes) {
        return groupByKind(nodes).entrySet().stream()
                .map(entry -> getNumberOfNodes(entry.getKey(), entry.getValue()) + "\n" +
                        String.join("\n", entry.getValue()))
                .collect(Collectors.joining("\n\n"));
    }

    private static String getNumberOfNodes(SecurityAdvisoryEntry.Kind kind, List<String> addresses) {
        return Res.get("notice.node." + kind.name(), addresses.size());
    }

    static String getSigned(PendingSecurityAdvisory securityAdvisory) {
        return getSigned(securityAdvisory.date(), securityAdvisory.signer());
    }

    static String getSigned(long date, SecurityAdvisorySigner signer) {
        return getSigned("notice.signedWithPgpKey", date, signer);
    }

    /**
     * @param date   when the current security advisory of the type was issued
     * @param signer the key which has signed it
     */
    static String getCurrent(long date, SecurityAdvisorySigner signer) {
        return getSigned("noticeSigner.current", date, signer);
    }

    /**
     * @param date   when the security advisory without entries was issued which has withdrawn the one before
     * @param signer the key which has signed it
     */
    static String getRemoved(long date, SecurityAdvisorySigner signer) {
        return getSigned("noticeSigner.current.removed", date, signer);
    }

    /**
     * @param signer the key which has made the signature that the signer has entered
     */
    static String getValidSignature(SecurityAdvisorySigner signer) {
        return Res.get("noticeSigner.pgp.valid") + "\n" + getFingerprint(signer);
    }

    // The fingerprint has a line of its own, so that no window breaks it
    private static String getSigned(String key, long date, SecurityAdvisorySigner signer) {
        return Res.get(key, DisplayUtils.formatDateTime(new Date(date))) + "\n" + getFingerprint(signer);
    }

    // Where the text has one line, as in a list
    static String getName(SecurityAdvisorySigner signer) {
        return Res.get("notice.pgpKey", getFingerprint(signer));
    }

    // The whole fingerprint, as anyone can create a key whose fingerprint ends with given characters. In groups of four,
    // so that it can be compared by eye.
    static String getFingerprint(SecurityAdvisorySigner signer) {
        return signer.getId().replaceAll("(.{4})(?=.)", "$1 ");
    }

    /**
     * @param olderSecurityAdvisories those of this node which its P2P data still contain
     * @param signerOfCurrent         the key which has signed the current security advisory of their type
     * @return what the signer has to know to remove them
     */
    static String getOlderSecurityAdvisories(List<SecurityAdvisoryService.OlderSecurityAdvisory> olderSecurityAdvisories,
                                             SecurityAdvisorySigner signerOfCurrent) {
        String list = Res.get("noticeSigner.older") + "\n" + olderSecurityAdvisories.stream()
                .map(older -> "- " + getIssued(older))
                .collect(Collectors.joining("\n"));
        // A version of Bisq which does not list the key of the current security advisory refuses that one and needs an older one
        boolean hasOtherKey = olderSecurityAdvisories.stream()
                .anyMatch(older -> older.signer().filter(signer -> signer.getId().equals(signerOfCurrent.getId())).isEmpty());
        return hasOtherKey ? list + "\n" + Res.get("noticeSigner.older.otherKey") : list;
    }

    private static String getIssued(SecurityAdvisoryService.OlderSecurityAdvisory older) {
        String date = DisplayUtils.formatDateTime(new Date(older.date()));
        return older.signer()
                .map(signer -> Res.get("noticeSigner.older.signed", date, getName(signer)))
                .orElse(Res.get("noticeSigner.older.unknownKey", date));
    }

    /**
     * @param isWithdrawal whether the published security advisory has no entries and withdraws the one before
     * @param numRemoved   for how many older security advisories of this node the publication has sent a removal
     */
    static String getPublished(boolean isWithdrawal, int numRemoved) {
        String published = Res.get(isWithdrawal ? "noticeSigner.remove.published" : "noticeSigner.published");
        return numRemoved == 0 ?
                published :
                published + " " + Res.get("noticeSigner.published.removedOlder", numRemoved);
    }

    private static Map<SecurityAdvisoryEntry.Kind, List<String>> groupByKind(List<SecurityAdvisoryEntry> entries) {
        return entries.stream().collect(Collectors.groupingBy(SecurityAdvisoryEntry::kind,
                () -> new EnumMap<>(SecurityAdvisoryEntry.Kind.class),
                Collectors.mapping(SecurityAdvisoryEntry::value, Collectors.toList())));
    }
}
