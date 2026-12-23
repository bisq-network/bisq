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
import bisq.core.offer.TradeKind;
import bisq.core.user.AutoConfirmSettings;
import bisq.core.user.Preferences;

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
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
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
    private final Preferences preferences;
    private final NoticeChoices choices;
    // The option of the operator overrides the stored choice
    @Nullable
    private final ArrivalChoice arrivalChoiceOfOption;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private boolean initialized;

    @Inject
    public NoticeDecisionService(NoticeService noticeService, Preferences preferences, Config config) {
        this.noticeService = noticeService;
        this.preferences = preferences;
        choices = noticeService.getChoices();
        arrivalChoiceOfOption = config.onNotice == null ? null :
                ArrivalChoice.valueOf(config.onNotice.toUpperCase(Locale.ROOT));

        noticeService.addListener(notices -> {
            notices.forEach(this::dropAnswersOfStopsWithoutVersion);
            dropAnswersOfWithdrawnEntries();
            // The start logs the notices of the initial P2P data together with those of the last run
            if (initialized) {
                logNotices(notices.stream().map(Notice::getType).toArray(NoticeType[]::new));
            }
            notifyListeners();
        });
    }

    public void onAllServicesInitialized() {
        initialized = true;
        // The setting decides whether a waiting stop of the auto-confirmation pauses the XMR trades
        preferences.findAutoConfirmSettings("XMR").ifPresent(settings -> settings.addListener(this::notifyListeners));
        dropAnswersOfWithdrawnEntries();
        logNotices(NoticeType.values());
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

    public Optional<ArrivalChoice> getArrivalChoice() {
        return Optional.ofNullable(arrivalChoiceOfOption != null ? arrivalChoiceOfOption : choices.getArrivalChoice());
    }

    public boolean isArrivalChoiceSetByOption() {
        return arrivalChoiceOfOption != null;
    }

    public void setArrivalChoice(ArrivalChoice arrivalChoice) {
        noticeService.applyArrivedEntries();
        choices.setArrivalChoice(arrivalChoice);
        onDecided();
    }

    public Optional<Boolean> getBanListAccepted() {
        return Optional.ofNullable(choices.getBanListAccepted());
    }

    public void setBanListAccepted(boolean accepted) {
        noticeService.applyArrivedEntries();
        choices.setBanListAccepted(accepted);
        onDecided();
    }

    /**
     * Applies any combination of choice updates and answer withdrawal together before persisting and notifying
     * listeners once, so policy consumers do not see an intermediate state between them.
     */
    public void updateChoices(@Nullable Boolean banListAccepted,
                              @Nullable ArrivalChoice arrivalChoice,
                              boolean withdrawAnswers) {
        noticeService.applyArrivedEntries();
        boolean changed = false;
        if (banListAccepted != null) {
            choices.setBanListAccepted(banListAccepted);
            changed = true;
        }
        if (arrivalChoice != null) {
            choices.setArrivalChoice(arrivalChoice);
            changed = true;
        }
        if (withdrawAnswers) {
            choices.getAnswerByEntry().clear();
            changed = true;
        }
        if (changed) {
            onDecided();
            if (withdrawAnswers) {
                logNotices(NoticeType.values());
            }
        }
    }

    // Until the user has chosen, the ban list applies
    @Override
    public boolean isBanListApplied() {
        return !Boolean.FALSE.equals(choices.getBanListAccepted());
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
                .filter(entry -> getAnswer(entry).isEmpty())
                .toList();
    }

    /**
     * @return the notices with entries which wait for an answer, the newest one first
     */
    public List<PendingNotice> getPendingNotices() {
        noticeService.applyArrivedEntries();
        return getNotices(this::getPendingEntries);
    }

    /**
     * @return the notices with entries which the choice of the user has answered and about which the user was not
     * informed yet, the newest one first
     */
    public List<PendingNotice> getNoticesToInformAbout() {
        noticeService.applyArrivedEntries();
        return getNotices(type -> getAutomaticallyAnsweredEntries(type).stream()
                .filter(entry -> !choices.getInformedEntries().contains(entry.getKey()))
                .toList());
    }

    public void onInformed(PendingNotice notice) {
        noticeService.applyArrivedEntries();
        boolean isCurrentNotice = noticeService.getNoticeId(notice.type())
                .map(noticeId -> getId(noticeId, notice.entries()).equals(notice.id()))
                .orElse(false);
        // A newer notice clears informedEntries for unversioned stops so the user learns about the new stop.
        // Closing an older information window must not mark those stops informed for the newer notice.
        notice.entries().stream()
                .filter(entry -> isCurrentNotice || !entry.isStopWithoutVersion())
                .map(NoticeEntry::getKey)
                .forEach(choices.getInformedEntries()::add);
        dropAnswersOfWithdrawnEntries();
        noticeService.requestPersistence();
    }

    /**
     * @return those of the entries which wait for an answer while their stop goes on, as the user has accepted it for
     * another version
     */
    public List<NoticeEntry> getStopsWhichGoOn(Collection<NoticeEntry> entries) {
        return entries.stream()
                .filter(entry -> getAnswerOfUser(entry).isEmpty() && isOtherVersionAccepted(entry))
                .toList();
    }

    // The choice of the user answers every entry which the user has not answered. This answer is not stored, so it
    // changes with the choice.
    public Optional<Boolean> getAnswer(NoticeEntry entry) {
        return getAnswerOfUser(entry).or(() -> getArrivalChoice()
                .filter(choice -> choice != ArrivalChoice.PAUSE)
                .map(choice -> choice == ArrivalChoice.ACCEPT));
    }

    private Optional<Boolean> getAnswerOfUser(NoticeEntry entry) {
        return Optional.ofNullable(choices.getAnswerByEntry().get(entry.getKey()));
    }

    private List<NoticeEntry> getAutomaticallyAnsweredEntries(NoticeType type) {
        return getEntries(type).stream()
                .filter(entry -> getAnswerOfUser(entry).isEmpty() && getAnswer(entry).isPresent())
                .toList();
    }

    /**
     * Records the answer only if the notice and its waiting entries still match the current pending question for its
     * type, so a stale question cannot answer a newer notice or a reissued unversioned stop.
     *
     * @return whether the notice was still current and the answer was recorded
     */
    public boolean answer(PendingNotice notice, boolean accepted) {
        noticeService.applyArrivedEntries();
        Optional<PendingNotice> current = getPendingNotices().stream()
                .filter(pending -> pending.type() == notice.type() && pending.id().equals(notice.id()))
                .findFirst();
        if (current.isEmpty()) {
            return false;
        }
        answer(current.get().entries(), accepted);
        return true;
    }

    /**
     * @param entries what the user has seen. A newer notice can have arrived meanwhile. An answer about an entry which
     *                it has withdrawn would otherwise apply when a later notice adds it again.
     */
    void answer(Collection<NoticeEntry> entries, boolean accepted) {
        Set<NoticeEntry> currentEntries = getCurrentEntries().collect(Collectors.toSet());
        entries.stream()
                .filter(currentEntries::contains)
                .forEach(entry -> choices.getAnswerByEntry().put(entry.getKey(), accepted));
        if (accepted && entries.stream().anyMatch(NoticeEntry::isAvoidedOnlyAfterRestart)) {
            log.warn("The notice is accepted.{}", getRestartHint(entries));
        }
        // The answer about a stop below a version ends the one about its earlier version
        dropAnswersOfWithdrawnEntries();
        onDecided();
    }

    public boolean hasAnswers() {
        return !choices.getAnswerByEntry().isEmpty();
    }

    /**
     * The node asks again about every entry of the current notices, or the choice of the user answers them.
     */
    public void withdrawAnswers() {
        noticeService.applyArrivedEntries();
        choices.getAnswerByEntry().clear();
        onDecided();
        logNotices(NoticeType.values());
    }

    @Override
    public Set<TradeKind> getPausedTrades() {
        return getPausedTrades(Arrays.stream(NoticeType.values())
                .flatMap(type -> getPendingEntries(type).stream())
                .toList());
    }

    /**
     * @return the trades which pause while the entries wait for an answer
     */
    public Set<TradeKind> getPausedTrades(Collection<NoticeEntry> entries) {
        Set<TradeKind> pausedTrades = EnumSet.noneOf(TradeKind.class);
        entries.stream()
                .map(NoticeEntry::kind)
                .filter(kind -> kind != NoticeEntry.Kind.AUTO_CONF || isAutoConfEnabled())
                .forEach(kind -> pausedTrades.addAll(kind.getPausedTrades()));
        return pausedTrades;
    }

    private boolean isAutoConfEnabled() {
        return preferences.findAutoConfirmSettings("XMR").map(AutoConfirmSettings::isEnabled).orElse(false);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // What applies
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public List<String> getAppliedValues(NoticeEntry.Kind kind) {
        return getEntries(kind.getType()).stream()
                .filter(entry -> entry.kind() == kind)
                .filter(this::isApplied)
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

    // An automatic rejection does not end a stop which the user has accepted for another version
    private boolean isApplied(NoticeEntry entry) {
        return getAnswerOfUser(entry).orElseGet(() -> isOtherVersionAccepted(entry) || getAnswer(entry).orElse(false));
    }

    private List<PendingNotice> getNotices(Function<NoticeType, List<NoticeEntry>> entriesOfType) {
        return Arrays.stream(NoticeType.values())
                .filter(type -> !entriesOfType.apply(type).isEmpty())
                .map(type -> new PendingNotice(type,
                        getId(type, entriesOfType.apply(type)),
                        noticeService.getNotice(type).orElseThrow().getDate(),
                        noticeService.getSigner(type).orElseThrow(),
                        entriesOfType.apply(type)))
                .sorted(Comparator.comparingLong(PendingNotice::date).reversed())
                .toList();
    }

    // Changes with the notice, and also if the user withdraws the answers about other entries of the same notice
    private String getId(NoticeType type, List<NoticeEntry> entries) {
        return getId(noticeService.getNoticeId(type).orElseThrow(), entries);
    }

    private static String getId(String noticeId, List<NoticeEntry> entries) {
        String keys = entries.stream().map(NoticeEntry::getKey).collect(Collectors.joining("\n"));
        return Hex.encode(Hash.getSha256Hash(noticeId + "\n" + keys));
    }

    private Stream<NoticeEntry> getCurrentEntries() {
        return Arrays.stream(NoticeType.values()).flatMap(type -> getEntries(type).stream());
    }

    // Such a stop does not show for which problem it is. The signers can have ended it and used it again for another
    // one while this node was offline, so the user learns about it again. An accepted stop goes on, as the protection
    // must not end while a question waits.
    private void dropAnswersOfStopsWithoutVersion(Notice newerNotice) {
        Set<String> keys = newerNotice.getContent().getEntries().stream()
                .filter(NoticeEntry::isStopWithoutVersion)
                .map(NoticeEntry::getKey)
                .collect(Collectors.toSet());
        // Persisted together with the newer notice
        choices.getAnswerByEntry().entrySet()
                .removeIf(answer -> !answer.getValue() && keys.contains(answer.getKey()));
        choices.getInformedEntries().removeAll(keys);
    }

    // An entry which the signers withdraw and add again later is asked again
    private void dropAnswersOfWithdrawnEntries() {
        Set<String> currentKeys = getCurrentEntries().map(NoticeEntry::getKey).collect(Collectors.toSet());
        List<NoticeEntry> pendingEntries = getCurrentEntries()
                .filter(entry -> getAnswerOfUser(entry).isEmpty())
                .toList();
        boolean dropped = choices.getAnswerByEntry().entrySet().removeIf(answer ->
                !currentKeys.contains(answer.getKey()) && !isHeldOver(answer, pendingEntries));
        dropped |= choices.getInformedEntries().retainAll(currentKeys);
        if (dropped) {
            noticeService.requestPersistence();
        }
    }

    // The user has agreed to stop until they have updated to a version. When the signers change that version, the
    // node asks about the new one, and the stop must not end while this question waits. The answer ends it.
    private boolean isOtherVersionAccepted(NoticeEntry pendingEntry) {
        // The offer book asks for every ban and offer, so a ban must not search all answers
        return pendingEntry.isStopBelowVersion() &&
                choices.getAnswerByEntry().entrySet().stream()
                        .anyMatch(answer -> isHeldOver(answer, List.of(pendingEntry)));
    }

    private static boolean isHeldOver(Map.Entry<String, Boolean> answer, List<NoticeEntry> pendingEntries) {
        return answer.getValue() &&
                pendingEntries.stream().anyMatch(entry -> entry.isStopBelowVersionOf(answer.getKey()));
    }

    // A node without a user interface has no other way to tell it. Like the user interface, it names no traders or
    // accounts of a trade notice.
    private void logNotices(NoticeType... types) {
        getNotices(this::getAutomaticallyAnsweredEntries).stream()
                .filter(notice -> List.of(types).contains(notice.type()))
                .forEach(notice -> log.warn("A {} notice of {}, signed with the key {}, was {} automatically, as " +
                                "chosen in advance. Entries: {}.{}{}",
                        notice.type(), Instant.ofEpochMilli(notice.date()), notice.signer().getId(),
                        getArrivalChoice().orElseThrow() == ArrivalChoice.ACCEPT ? "accepted" : "rejected",
                        describeEntries(notice),
                        describeStopsWhichGoOn(notice, ""),
                        getArrivalChoice().orElseThrow() == ArrivalChoice.ACCEPT ? getRestartHint(notice.entries()) : ""));
        getPendingNotices().stream()
                .filter(notice -> List.of(types).contains(notice.type()))
                .forEach(notice -> log.warn("A {} notice of {}, signed with the key {}, waits for an answer, in the " +
                                "desktop application or with the API. Entries: {}. {}",
                        notice.type(), Instant.ofEpochMilli(notice.date()), notice.signer().getId(),
                        describeEntries(notice),
                        getEffectUntilAnswered(notice)));
    }

    // Other sources can stop new trades as well, so it does not say that trading goes on
    private String getEffectUntilAnswered(PendingNotice notice) {
        Set<TradeKind> pausedTrades = getPausedTrades(notice.entries());
        String effect = pausedTrades.isEmpty() ? "This does not pause trades." :
                pausedTrades.contains(TradeKind.OTHER) ? "New and open trades are paused until then." :
                        "New and open trades of these kinds are paused until then: " + pausedTrades + ".";
        return effect + describeStopsWhichGoOn(notice, " until then") + getRestartHint(notice.entries());
    }

    // A node without a user interface is restarted by its operator, who learns only from the log that it is needed
    private static String getRestartHint(Collection<NoticeEntry> entries) {
        return entries.stream().anyMatch(NoticeEntry::isAvoidedOnlyAfterRestart) ?
                " A seed node or Bitcoin node is avoided from the first start after its acceptance." : "";
    }

    private String describeStopsWhichGoOn(PendingNotice notice, String until) {
        List<NoticeEntry> stopsWhichGoOn = getStopsWhichGoOn(notice.entries());
        return stopsWhichGoOn.isEmpty() ? "" : " These stops were accepted for another version and stay in force" +
                until + ": " + stopsWhichGoOn + ".";
    }

    private static Object describeEntries(PendingNotice notice) {
        return notice.type() == NoticeType.TRADE ? countByKind(notice.entries()) : notice.entries();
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
