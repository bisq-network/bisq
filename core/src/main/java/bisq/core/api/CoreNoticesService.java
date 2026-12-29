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

package bisq.core.api;

import bisq.core.api.exception.FailedPreconditionException;
import bisq.core.api.exception.NotFoundException;
import bisq.core.api.model.NoticeStatus;
import bisq.core.notice.NoticeDecisionService;
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticeService;
import bisq.core.notice.NoticeType;
import bisq.core.notice.PendingNotice;

import javax.inject.Inject;
import javax.inject.Singleton;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Lets the operator of a node without a user interface answer notices and decide about the ban list, see
 * docs/specifications/application/notice-decisions.md.
 */
@Singleton
class CoreNoticesService {
    private final NoticeService noticeService;
    private final NoticeDecisionService noticeDecisionService;

    @Inject
    CoreNoticesService(NoticeService noticeService, NoticeDecisionService noticeDecisionService) {
        this.noticeService = noticeService;
        this.noticeDecisionService = noticeDecisionService;
    }

    NoticeStatus getNoticeStatus() {
        List<PendingNotice> pendingNotices = noticeDecisionService.getPendingNotices();
        return new NoticeStatus(pendingNotices.stream()
                .map(notice -> new PendingNotice(notice.type(), notice.id(), notice.date(), notice.signer(),
                        withoutTraders(notice.entries())))
                .toList(),
                pendingNotices.stream()
                        .flatMap(notice -> noticeDecisionService.getStopsWhichGoOn(notice.entries()).stream())
                        .toList(),
                noticeDecisionService.getBanListAccepted(),
                noticeDecisionService.getArrivalChoice(),
                noticeDecisionService.getPausedTrades());
    }

    // The answer concerns all entries which wait, as in the desktop application
    void answerNotice(String type, String id, boolean accept) {
        NoticeType noticeType = toNoticeType(type);
        if (noticeService.getNotice(noticeType).isEmpty()) {
            throw new NotFoundException("no %s Security Advisory is available", noticeType);
        }
        PendingNotice pendingNotice = noticeDecisionService.getPendingNotices().stream()
                .filter(notice -> notice.type() == noticeType)
                .findFirst()
                .orElseThrow(() -> new FailedPreconditionException("the %s Security Advisory has no pending entries",
                        noticeType));
        if (!pendingNotice.id().equals(id)) {
            throw new FailedPreconditionException("the %s Security Advisory or its pending entries have changed. " +
                    "Get the latest advisories before responding", noticeType);
        }
        if (!noticeDecisionService.answer(pendingNotice, accept)) {
            throw new FailedPreconditionException("the %s Security Advisory or its pending entries have changed. " +
                    "Get the latest advisories before responding", noticeType);
        }
    }

    void withdrawNoticeAnswers() {
        noticeDecisionService.withdrawAnswers();
    }

    void setBanListChoice(boolean accept) {
        noticeDecisionService.setBanListAccepted(accept);
    }

    // A trade notice names no traders and accounts to the user
    private static List<NoticeEntry> withoutTraders(List<NoticeEntry> entries) {
        return entries.stream()
                .map(entry -> entry.getType() == NoticeType.TRADE ? new NoticeEntry(entry.kind(), "") : entry)
                .toList();
    }

    private static NoticeType toNoticeType(String type) {
        try {
            return NoticeType.valueOf(type.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown Security Advisory type '" + type + "', use one of " +
                    Arrays.toString(NoticeType.values()));
        }
    }
}
