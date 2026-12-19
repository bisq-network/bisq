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
import bisq.core.notice.AwayChoice;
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
import java.util.Optional;

import javax.annotation.Nullable;

/**
 * Lets the operator of a node without a user interface answer notices and make the choices in advance, see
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
                noticeDecisionService.getHaltAccepted(),
                noticeDecisionService.getAwayChoice(),
                noticeDecisionService.isAwayChoiceSetByOption(),
                noticeDecisionService.isNewTradePaused());
    }

    // The answer concerns all entries which wait, as in the desktop application
    void answerNotice(String type, String id, boolean accept) {
        NoticeType noticeType = toNoticeType(type);
        if (noticeService.getNotice(noticeType).isEmpty()) {
            throw new NotFoundException("there is no %s notice", noticeType);
        }
        PendingNotice pendingNotice = noticeDecisionService.getPendingNotices().stream()
                .filter(notice -> notice.type() == noticeType)
                .findFirst()
                .orElseThrow(() -> new FailedPreconditionException("no entry of the %s notice waits for an answer",
                        noticeType));
        if (!pendingNotice.id().equals(id)) {
            throw new FailedPreconditionException("the %s notice or its entries which wait have changed, " +
                    "get the notices again", noticeType);
        }
        noticeDecisionService.answer(pendingNotice.entries(), accept);
    }

    void withdrawNoticeAnswers() {
        noticeDecisionService.withdrawAnswers();
    }

    void setNoticeChoices(@Nullable Boolean banListAccepted, @Nullable Boolean haltAccepted, String awayChoice) {
        Optional<AwayChoice> parsedAwayChoice = toAwayChoice(awayChoice);
        if (banListAccepted != null) {
            noticeDecisionService.setBanListAccepted(banListAccepted);
        }
        if (haltAccepted != null) {
            noticeDecisionService.setHaltAccepted(haltAccepted);
        }
        parsedAwayChoice.ifPresent(noticeDecisionService::setAwayChoice);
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
            throw new IllegalArgumentException("unknown notice type '" + type + "', use one of " +
                    Arrays.toString(NoticeType.values()));
        }
    }

    // Empty keeps the choice
    private static Optional<AwayChoice> toAwayChoice(String awayChoice) {
        if (awayChoice.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(AwayChoice.valueOf(awayChoice.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown away choice '" + awayChoice + "', use one of " +
                    Arrays.toString(AwayChoice.values()));
        }
    }
}
