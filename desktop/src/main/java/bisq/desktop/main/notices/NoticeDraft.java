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

import bisq.core.locale.Res;
import bisq.core.notice.Notice;
import bisq.core.notice.NoticeContent;
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticeService;
import bisq.core.notice.NoticeType;
import bisq.core.notice.SignedNotice;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.annotation.Nullable;

/**
 * The notice which a signer creates. It replaces the current notice of its type with all its entries, so it refers to
 * the one from which the signer has started. See docs/specifications/application/signed-notices.md.
 */
class NoticeDraft {
    private final NoticeService noticeService;
    private final NoticeType type;
    private Optional<String> baseNoticeId;
    // Null while other nodes would refuse it. It stays the same until its entries change, as a PGP signature is
    // created outside of Bisq.
    @Nullable
    private Notice notice;

    NoticeDraft(NoticeService noticeService, NoticeType type) {
        this.noticeService = noticeService;
        this.type = type;
        baseNoticeId = noticeService.getNoticeId(type);
    }

    NoticeContent getCurrentContent() {
        return noticeService.getNotice(type)
                .map(Notice::getContent)
                .orElseGet(() -> NoticeFields.toContent(type, Map.of()));
    }

    /**
     * @return what the signer signs, empty while other nodes would refuse it
     */
    Optional<Notice> getNotice() {
        return Optional.ofNullable(notice);
    }

    /**
     * @param fields what the signer has entered
     * @return what the signer has to know about it
     */
    String update(Map<NoticeEntry.Kind, List<String>> fields) {
        List<String> invalidValues = NoticeFields.getInvalidValues(type, fields);
        if (!invalidValues.isEmpty()) {
            return refuse(Res.get("noticeSigner.invalidValues", String.join(", ", invalidValues)));
        }
        NoticeContent currentContent = getCurrentContent();
        NoticeFields.UnmatchedAccounts unmatchedAccounts = NoticeFields.getUnmatchedAccounts(currentContent, fields);
        if (!unmatchedAccounts.added().isEmpty()) {
            return refuse(Res.get("noticeSigner.unmatchedAccounts.added",
                    String.join(", ", unmatchedAccounts.added())));
        }

        NoticeContent content = NoticeFields.toContent(type, fields);
        if (notice == null || !notice.getContent().equals(content)) {
            notice = noticeService.newNotice(content);
        }
        if (!notice.isValid()) {
            // Each value is valid, so there are too many
            return refuse(Res.get("noticeSigner.tooManyEntries", NoticeContent.MAX_ENTRIES));
        }
        return Stream.of(describe(NoticeFields.getChanges(currentContent, content)),
                        unmatchedAccounts.kept().isEmpty() ? "" : Res.get("noticeSigner.unmatchedAccounts.kept",
                                String.join(", ", unmatchedAccounts.kept())),
                        hasUnknownFieldsToEnd() ? Res.get("noticeSigner.unknownFields") : "")
                .filter(text -> !text.isEmpty())
                .collect(Collectors.joining("\n"));
    }

    /**
     * @return what the signer has to confirm before the notice is published
     */
    Optional<String> getWarning() {
        if (baseNoticeId.isEmpty()) {
            // The node can have missed the current notice
            return Optional.of(Res.get("noticeSigner.noCurrentNotice"));
        }
        return hasUnknownFieldsToEnd() ? Optional.of(Res.get("noticeSigner.unknownFields")) : Optional.empty();
    }

    /**
     * @throws IllegalArgumentException with a message for the signer if the notice was not published. If another notice
     *                                  has arrived since the signer started, the draft refers to that one from now on,
     *                                  and the signer has to check the changes and to sign again.
     */
    void publish(SignedNotice signedNotice) {
        try {
            noticeService.publish(signedNotice, baseNoticeId);
        } catch (IllegalArgumentException e) {
            Optional<String> currentNoticeId = noticeService.getNoticeId(type);
            if (!currentNoticeId.equals(baseNoticeId)) {
                baseNoticeId = currentNoticeId;
                // The new notice needs a later date than the one which has arrived
                notice = null;
            }
            throw e;
        }
    }

    private String refuse(String reason) {
        notice = null;
        return reason;
    }

    private boolean hasUnknownFieldsToEnd() {
        return noticeService.hasFieldsUnknownToThisVersion(type);
    }

    private String describe(NoticeFields.Changes changes) {
        if (changes.isEmpty()) {
            return Res.get(noticeService.getNotice(type).isPresent() ?
                    "noticeSigner.changes.none" :
                    "noticeSigner.changes.noEntries");
        }
        return Stream.of(describe("noticeSigner.changes.added", changes.added()),
                        describe("noticeSigner.changes.removed", changes.removed()))
                .filter(text -> !text.isEmpty())
                .collect(Collectors.joining("\n"));
    }

    private static String describe(String key, List<NoticeEntry> entries) {
        if (entries.isEmpty()) {
            return "";
        }
        Map<NoticeEntry.Kind, List<String>> valuesByKind = entries.stream()
                .collect(Collectors.groupingBy(NoticeEntry::kind,
                        () -> new EnumMap<>(NoticeEntry.Kind.class),
                        Collectors.mapping(NoticeEntry::value, Collectors.toList())));
        return Res.get(key) + "\n" + valuesByKind.entrySet().stream()
                .map(entry -> "- " + Res.get("noticeSigner.field." + entry.getKey().name()) +
                        (NoticeFields.isFlag(entry.getKey()) ? "" : ": " + String.join(", ", entry.getValue())))
                .collect(Collectors.joining("\n"));
    }
}
