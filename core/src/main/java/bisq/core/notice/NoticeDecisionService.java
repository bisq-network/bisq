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

import bisq.core.filter.PaymentAccountFilter;

import bisq.common.config.Config;
import bisq.common.crypto.Hash;
import bisq.common.util.Hex;

import javax.inject.Inject;
import javax.inject.Singleton;

import java.time.Instant;

import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

/**
 * What the user has decided about notices and which entries of the notices the node follows. See
 * docs/specifications/application/notice-decisions.md.
 */
@Slf4j
@Singleton
public class NoticeDecisionService implements NoticePolicy {
    private final NoticeService noticeService;
    private final NoticeChoices choices;
    // The option of the operator overrides the stored choice
    @Nullable
    private final AwayChoice awayChoiceOfOption;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private boolean initialized;

    @Inject
    public NoticeDecisionService(NoticeService noticeService, Config config) {
        this.noticeService = noticeService;
        choices = noticeService.getChoices();
        awayChoiceOfOption = config.pauseUntilNoticeAnswered == null ? null :
                config.pauseUntilNoticeAnswered ? AwayChoice.PAUSE : AwayChoice.CARRY_ON;

        noticeService.addListener(notice -> {
            dropRejectionsOfStopsWithoutVersion(notice);
            dropAnswersOfWithdrawnEntries();
            // The start logs the notices of the initial P2P data together with those of the last run
            if (initialized) {
                logPendingNotices(notice.getType());
            }
            notifyListeners();
        });
    }

    public void onAllServicesInitialized() {
        initialized = true;
        dropAnswersOfWithdrawnEntries();
        logPendingNotices(NoticeType.values());
    }

    @Override
    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Choices made in advance
    ///////////////////////////////////////////////////////////////////////////////////////////

    public Optional<AwayChoice> getAwayChoice() {
        return Optional.ofNullable(awayChoiceOfOption != null ? awayChoiceOfOption : choices.getAwayChoice());
    }

    public boolean isAwayChoiceSetByOption() {
        return awayChoiceOfOption != null;
    }

    public void setAwayChoice(AwayChoice awayChoice) {
        choices.setAwayChoice(awayChoice);
        onDecided();
    }

    public Optional<Boolean> getBanListAccepted() {
        return Optional.ofNullable(choices.getBanListAccepted());
    }

    public void setBanListAccepted(boolean accepted) {
        choices.setBanListAccepted(accepted);
        onDecided();
    }

    // Until the user has chosen, the ban list applies
    @Override
    public boolean isBanListApplied() {
        return !Boolean.FALSE.equals(choices.getBanListAccepted());
    }

    public Optional<Boolean> getHaltAccepted() {
        return Optional.ofNullable(choices.getHaltAccepted());
    }

    public void setHaltAccepted(boolean accepted) {
        choices.setHaltAccepted(accepted);
        onDecided();
    }

    // Until the user has chosen, open trades with a banned trader halt
    @Override
    public boolean isHaltApplied() {
        return !Boolean.FALSE.equals(choices.getHaltAccepted());
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Answers
    ///////////////////////////////////////////////////////////////////////////////////////////

    public List<NoticeEntry> getEntries(NoticeType type) {
        return noticeService.getNotice(type)
                .map(notice -> notice.getContent().getEntries())
                .orElse(List.of());
    }

    public List<NoticeEntry> getPendingEntries(NoticeType type) {
        return getEntries(type).stream()
                .filter(entry -> !choices.getAnswerByEntry().containsKey(entry.getKey()))
                .toList();
    }

    /**
     * @return the notices with entries which wait for an answer, the newest one first
     */
    public List<PendingNotice> getPendingNotices() {
        return Arrays.stream(NoticeType.values())
                .filter(type -> !getPendingEntries(type).isEmpty())
                .map(type -> new PendingNotice(type,
                        getIdOfPendingEntries(type),
                        noticeService.getNotice(type).orElseThrow().getDate(),
                        noticeService.getSigner(type).orElseThrow(),
                        getPendingEntries(type)))
                .sorted(Comparator.comparingLong(PendingNotice::date).reversed())
                .toList();
    }

    public boolean hasPendingEntries() {
        return Arrays.stream(NoticeType.values()).anyMatch(type -> !getPendingEntries(type).isEmpty());
    }

    /**
     * @return those of the entries which wait for an answer while their stop goes on, as the user has accepted it for
     * another version
     */
    public List<NoticeEntry> getStopsWhichGoOn(Collection<NoticeEntry> entries) {
        return entries.stream()
                .filter(entry -> getAnswer(entry).isEmpty() && isOtherVersionAccepted(entry))
                .toList();
    }

    public Optional<Boolean> getAnswer(NoticeEntry entry) {
        return Optional.ofNullable(choices.getAnswerByEntry().get(entry.getKey()));
    }

    /**
     * @param entries what the user has seen. A newer notice can have arrived meanwhile. An answer about an entry which
     *                it has withdrawn would otherwise apply when a later notice adds it again.
     */
    public void answer(Collection<NoticeEntry> entries, boolean accepted) {
        Set<NoticeEntry> currentEntries = getCurrentEntries().collect(Collectors.toSet());
        entries.stream()
                .filter(currentEntries::contains)
                .forEach(entry -> choices.getAnswerByEntry().put(entry.getKey(), accepted));
        // The answer about a stop below a version ends the one about its earlier version
        dropAnswersOfWithdrawnEntries();
        onDecided();
    }

    public boolean hasAnswers() {
        return !choices.getAnswerByEntry().isEmpty();
    }

    /**
     * The node asks again about every entry of the current notices, and none applies until the user accepts it again.
     */
    public void withdrawAnswers() {
        choices.getAnswerByEntry().clear();
        onDecided();
        logPendingNotices(NoticeType.values());
    }

    @Override
    public boolean isNewTradePaused() {
        return getAwayChoice().orElse(AwayChoice.PAUSE) == AwayChoice.PAUSE && hasPendingEntries();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // What applies
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public List<String> getAppliedValues(NoticeEntry.Kind kind) {
        return getEntries(kind.getType()).stream()
                .filter(entry -> entry.kind() == kind)
                .filter(entry -> getAnswer(entry).orElseGet(() -> isOtherVersionAccepted(entry)))
                .map(NoticeEntry::value)
                .toList();
    }

    @Override
    public List<PaymentAccountFilter> getBannedPaymentAccounts() {
        return noticeService.getNotice(NoticeType.TRADE)
                .map(notice -> ((TradeNotice) notice.getContent()).bannedPaymentAccounts())
                .orElse(List.of())
                .stream()
                // An answer of another version can be stored for an account which this version does not ask about
                .filter(TradeNotice::identifiesAccount)
                .filter(account -> getAnswer(NoticeEntry.of(account)).orElse(false))
                .toList();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Private
    ///////////////////////////////////////////////////////////////////////////////////////////

    // Changes with the notice, and also if the user withdraws the answers about other entries of the same notice
    private String getIdOfPendingEntries(NoticeType type) {
        String keys = getPendingEntries(type).stream().map(NoticeEntry::getKey).collect(Collectors.joining("\n"));
        return Hex.encode(Hash.getSha256Hash(noticeService.getNoticeId(type).orElseThrow() + "\n" + keys));
    }

    private Stream<NoticeEntry> getCurrentEntries() {
        return Arrays.stream(NoticeType.values()).flatMap(type -> getEntries(type).stream());
    }

    // Such a stop does not show for which problem it is. The signers can have ended it and used it again for another
    // one while this node was offline. An accepted stop goes on, as the protection must not end while a question waits.
    private void dropRejectionsOfStopsWithoutVersion(Notice newerNotice) {
        Set<String> keys = newerNotice.getContent().getEntries().stream()
                .filter(NoticeEntry::isStopWithoutVersion)
                .map(NoticeEntry::getKey)
                .collect(Collectors.toSet());
        // Persisted together with the newer notice
        choices.getAnswerByEntry().entrySet()
                .removeIf(answer -> !answer.getValue() && keys.contains(answer.getKey()));
    }

    // An entry which the signers withdraw and add again later is asked again
    private void dropAnswersOfWithdrawnEntries() {
        Set<String> currentKeys = getCurrentEntries().map(NoticeEntry::getKey).collect(Collectors.toSet());
        List<NoticeEntry> pendingEntries = getCurrentEntries().filter(entry -> getAnswer(entry).isEmpty()).toList();
        boolean dropped = choices.getAnswerByEntry().entrySet().removeIf(answer ->
                !currentKeys.contains(answer.getKey()) && !isHeldOver(answer, pendingEntries));
        if (dropped) {
            noticeService.requestPersistence();
        }
    }

    // The user has agreed to stop until they have updated to a version. When the signers change that version, the
    // node asks about the new one, and the stop must not end while this question waits. The answer ends it.
    private boolean isOtherVersionAccepted(NoticeEntry pendingEntry) {
        return choices.getAnswerByEntry().entrySet().stream()
                .anyMatch(answer -> isHeldOver(answer, List.of(pendingEntry)));
    }

    private static boolean isHeldOver(Map.Entry<String, Boolean> answer, List<NoticeEntry> pendingEntries) {
        return answer.getValue() &&
                pendingEntries.stream().anyMatch(entry -> entry.isStopBelowVersionOf(answer.getKey()));
    }

    // A node without a user interface has no other way to tell it. Like the user interface, it names no traders or
    // accounts of a trade notice.
    private void logPendingNotices(NoticeType... types) {
        getPendingNotices().stream()
                .filter(notice -> List.of(types).contains(notice.type()))
                .forEach(notice -> log.warn("A {} notice of {}, signed with the key {}, waits for an answer, in the " +
                                "desktop application or with the API. Entries: {}. {}",
                        notice.type(), Instant.ofEpochMilli(notice.date()), notice.signer().getId(),
                        notice.type() == NoticeType.TRADE ? countByKind(notice.entries()) : notice.entries(),
                        getEffectUntilAnswered(notice)));
    }

    // Other sources can stop new trades as well, so it does not say that trading goes on
    private String getEffectUntilAnswered(PendingNotice notice) {
        String effect = isNewTradePaused() ? "New trades are paused until then." : "This does not pause new trades.";
        List<NoticeEntry> stopsWhichGoOn = getStopsWhichGoOn(notice.entries());
        return stopsWhichGoOn.isEmpty() ? effect : effect + " These stops were accepted for another version and " +
                "stay in force until then: " + stopsWhichGoOn + ".";
    }

    private static Map<NoticeEntry.Kind, Long> countByKind(List<NoticeEntry> entries) {
        return entries.stream().collect(Collectors.groupingBy(NoticeEntry::kind,
                () -> new EnumMap<>(NoticeEntry.Kind.class),
                Collectors.counting()));
    }

    private void onDecided() {
        noticeService.requestPersistence();
        notifyListeners();
    }

    // The answer is already recorded, so a failure of one listener must not keep the others on the old policy
    private void notifyListeners() {
        listeners.forEach(listener -> {
            try {
                listener.run();
            } catch (RuntimeException e) {
                log.error("Applying a change of the notices failed", e);
            }
        });
    }
}
