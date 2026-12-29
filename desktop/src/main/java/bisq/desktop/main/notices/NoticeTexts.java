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

package bisq.desktop.main.notices;

import bisq.desktop.util.DisplayUtils;

import bisq.core.locale.Res;
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticeSigner;
import bisq.core.notice.NoticeType;
import bisq.core.notice.PendingNotice;
import bisq.core.offer.TradeKind;

import java.util.Date;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import javax.annotation.Nullable;

/**
 * The texts are fixed for each type of notice, as a notice carries no message of the signers.
 */
class NoticeTexts {
    static String getHeadline(NoticeType type) {
        return Res.get("notice.headline." + type.name());
    }

    /**
     * @param stopsWhichGoOn those of the entries whose stop stays in force, as the user has accepted it for another
     *                       version
     * @param isInformation  whether the choice of the user has answered the entries, so that there is no question
     */
    static String getDescription(NoticeType type, List<NoticeEntry> entries, List<NoticeEntry> stopsWhichGoOn,
                                 boolean isInformation) {
        return switch (type) {
            case SOFTWARE -> Res.get("notice.software") + "\n" + entries.stream()
                    .map(entry -> "- " + getStop(entry, stopsWhichGoOn.contains(entry), isInformation))
                    .collect(Collectors.joining("\n"));
            // No details, so that the notice does not expose the traders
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
    static Optional<String> getRestartHint(List<NoticeEntry> entries, @Nullable Boolean automaticAnswer) {
        if (entries.stream().noneMatch(NoticeEntry::isAvoidedOnlyAfterRestart) || Boolean.FALSE.equals(automaticAnswer)) {
            return Optional.empty();
        }
        return Optional.of(Res.get(automaticAnswer == null ? "notice.node.restart" : "notice.node.restartAccepted"));
    }

    private static String getStop(NoticeEntry entry, boolean goesOn, boolean isInformation) {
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

    static String getAddresses(List<NoticeEntry> nodes) {
        return groupByKind(nodes).entrySet().stream()
                .map(entry -> getNumberOfNodes(entry.getKey(), entry.getValue()) + "\n" +
                        String.join("\n", entry.getValue()))
                .collect(Collectors.joining("\n\n"));
    }

    private static String getNumberOfNodes(NoticeEntry.Kind kind, List<String> addresses) {
        return Res.get("notice.node." + kind.name(), addresses.size());
    }

    static String getSigned(PendingNotice notice) {
        return Res.get("notice.signedWithPgpKey", DisplayUtils.formatDateTime(new Date(notice.date())),
                getName(notice.signer()));
    }

    static String getName(NoticeSigner signer) {
        String fingerprint = signer.getId();
        int end = fingerprint.length();
        String shortId = fingerprint.substring(end - 8, end - 4) + " " + fingerprint.substring(end - 4);
        return Res.get("notice.pgpKey", shortId);
    }

    private static Map<NoticeEntry.Kind, List<String>> groupByKind(List<NoticeEntry> entries) {
        return entries.stream().collect(Collectors.groupingBy(NoticeEntry::kind,
                () -> new EnumMap<>(NoticeEntry.Kind.class),
                Collectors.mapping(NoticeEntry::value, Collectors.toList())));
    }
}
