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
import java.util.HashSet;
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
 * What the user has decided about security advisories and which entries of the security advisories the node follows. See
 * docs/specifications/application/security-advisory-decisions.md.
 */
@Slf4j
@Singleton
public class SecurityAdvisoryDecisionService implements SecurityAdvisoryPolicy {
    private final SecurityAdvisoryService securityAdvisoryService;
    private final Preferences preferences;
    private final SecurityAdvisoryChoices choices;
    // The option of the operator overrides the stored choice
    @Nullable
    private final ArrivalChoice arrivalChoiceOfOption;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    // The desktop shows one information window at a time. Only entries still listed when it closes count.
    private final Set<String> entriesBeingShown = new HashSet<>();
    private boolean initialized;

    @Inject
    public SecurityAdvisoryDecisionService(SecurityAdvisoryService securityAdvisoryService, Preferences preferences, Config config) {
        this.securityAdvisoryService = securityAdvisoryService;
        this.preferences = preferences;
        choices = securityAdvisoryService.getChoices();
        arrivalChoiceOfOption = config.onSecurityAdvisory == null ? null :
                ArrivalChoice.valueOf(config.onSecurityAdvisory.toUpperCase(Locale.ROOT));

        securityAdvisoryService.addListener(securityAdvisories -> {
            securityAdvisories.forEach(this::dropAnswersOfStopsWithoutVersion);
            dropAnswersOfWithdrawnEntries();
            // The start logs the security advisories of the initial P2P data together with those of the last run
            if (initialized) {
                logSecurityAdvisories(securityAdvisories.stream().map(SecurityAdvisory::getType).toArray(SecurityAdvisoryType[]::new));
            }
            notifyListeners();
        });
    }

    public void onAllServicesInitialized() {
        initialized = true;
        // The setting decides whether a waiting stop of the auto-confirmation pauses the XMR trades
        preferences.findAutoConfirmSettings("XMR").ifPresent(settings -> settings.addListener(this::notifyListeners));
        dropAnswersOfWithdrawnEntries();
        logSecurityAdvisories(SecurityAdvisoryType.values());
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
        securityAdvisoryService.applyArrivedEntries();
        choices.setArrivalChoice(arrivalChoice);
        onDecided();
    }

    public Optional<Boolean> getBanListAccepted() {
        return Optional.ofNullable(choices.getBanListAccepted());
    }

    public void setBanListAccepted(boolean accepted) {
        securityAdvisoryService.applyArrivedEntries();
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
        securityAdvisoryService.applyArrivedEntries();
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
                logSecurityAdvisories(SecurityAdvisoryType.values());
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

    public List<SecurityAdvisoryEntry> getEntries(SecurityAdvisoryType type) {
        return securityAdvisoryService.getSecurityAdvisory(type)
                .map(securityAdvisory -> securityAdvisory.getContent().getEntries())
                .orElse(List.of());
    }

    public List<SecurityAdvisoryEntry> getPendingEntries(SecurityAdvisoryType type) {
        return getEntries(type).stream()
                .filter(entry -> getAnswer(entry).isEmpty())
                .toList();
    }

    /**
     * @return the security advisories with entries which wait for an answer, the newest one first
     */
    public List<PendingSecurityAdvisory> getPendingSecurityAdvisories() {
        securityAdvisoryService.applyArrivedEntries();
        return getSecurityAdvisories(this::getPendingEntries);
    }

    /**
     * @return the security advisories with entries which the choice of the user has answered and about which the user was not
     * informed yet, the newest one first
     */
    public List<PendingSecurityAdvisory> getSecurityAdvisoriesToInformAbout() {
        securityAdvisoryService.applyArrivedEntries();
        return getSecurityAdvisories(type -> getAutomaticallyAnsweredEntries(type).stream()
                .filter(entry -> !choices.getInformedEntries().contains(entry.getKey()))
                .toList());
    }

    public void onInformationOpened(PendingSecurityAdvisory securityAdvisory) {
        entriesBeingShown.clear();
        securityAdvisory.entries().stream().map(SecurityAdvisoryEntry::getKey).forEach(entriesBeingShown::add);
    }

    public void onInformationClosed() {
        securityAdvisoryService.applyArrivedEntries();
        choices.getInformedEntries().addAll(entriesBeingShown);
        entriesBeingShown.clear();
        securityAdvisoryService.requestPersistence();
    }

    /**
     * @return those of the entries which wait for an answer while their stop goes on, as the user has accepted it from
     * an earlier security advisory
     */
    public List<SecurityAdvisoryEntry> getStopsWhichGoOn(Collection<SecurityAdvisoryEntry> entries) {
        return entries.stream()
                .filter(entry -> getAnswerOfUser(entry).isEmpty() && isEarlierStopAccepted(entry))
                .toList();
    }

    // The choice of the user answers every entry which the user has not answered. This answer is not stored, so it
    // changes with the choice.
    public Optional<Boolean> getAnswer(SecurityAdvisoryEntry entry) {
        return getAnswerOfUser(entry).or(() -> getArrivalChoice()
                .filter(choice -> choice != ArrivalChoice.PAUSE)
                .map(choice -> choice == ArrivalChoice.ACCEPT));
    }

    private Optional<Boolean> getAnswerOfUser(SecurityAdvisoryEntry entry) {
        return Optional.ofNullable(choices.getAnswerByEntry().get(entry.getKey()));
    }

    private List<SecurityAdvisoryEntry> getAutomaticallyAnsweredEntries(SecurityAdvisoryType type) {
        return getEntries(type).stream()
                .filter(entry -> getAnswerOfUser(entry).isEmpty() && getAnswer(entry).isPresent())
                .toList();
    }

    /**
     * Records the answer only if the security advisory and its waiting entries still match the current pending question for its
     * type, so a stale question cannot answer a newer security advisory or a reissued unversioned stop.
     *
     * @return whether the security advisory was still current and the answer was recorded
     */
    public boolean answer(PendingSecurityAdvisory securityAdvisory, boolean accepted) {
        securityAdvisoryService.applyArrivedEntries();
        Optional<PendingSecurityAdvisory> current = getPendingSecurityAdvisories().stream()
                .filter(pending -> pending.type() == securityAdvisory.type() && pending.id().equals(securityAdvisory.id()))
                .findFirst();
        if (current.isEmpty()) {
            return false;
        }
        answer(current.get().entries(), accepted);
        return true;
    }

    /**
     * @param entries what the user has seen. A newer security advisory can have arrived meanwhile. An answer about an entry which
     *                it has withdrawn would otherwise apply when a later security advisory adds it again.
     */
    void answer(Collection<SecurityAdvisoryEntry> entries, boolean accepted) {
        Set<SecurityAdvisoryEntry> currentEntries = getCurrentEntries().collect(Collectors.toSet());
        entries.stream()
                .filter(currentEntries::contains)
                .forEach(entry -> choices.getAnswerByEntry().put(entry.getKey(), accepted));
        if (accepted && entries.stream().anyMatch(SecurityAdvisoryEntry::isAvoidedOnlyAfterRestart)) {
            log.warn("Security Advisory accepted.{}", getRestartHint(entries));
        }
        // The answer about a stop below a version ends the one about its earlier version
        dropAnswersOfWithdrawnEntries();
        onDecided();
    }

    public boolean hasAnswers() {
        return !choices.getAnswerByEntry().isEmpty();
    }

    /**
     * The node asks again about every entry of the current security advisories, or the choice of the user answers them.
     */
    public void withdrawAnswers() {
        securityAdvisoryService.applyArrivedEntries();
        choices.getAnswerByEntry().clear();
        onDecided();
        logSecurityAdvisories(SecurityAdvisoryType.values());
    }

    @Override
    public Set<TradeKind> getPausedTrades() {
        return getPausedTrades(Arrays.stream(SecurityAdvisoryType.values())
                .flatMap(type -> getPendingEntries(type).stream())
                .toList());
    }

    /**
     * @return the trades which pause while the entries wait for an answer
     */
    public Set<TradeKind> getPausedTrades(Collection<SecurityAdvisoryEntry> entries) {
        Set<TradeKind> pausedTrades = EnumSet.noneOf(TradeKind.class);
        entries.stream()
                .map(SecurityAdvisoryEntry::kind)
                .filter(kind -> kind != SecurityAdvisoryEntry.Kind.AUTO_CONF || isAutoConfEnabled())
                .forEach(kind -> pausedTrades.addAll(kind.getPausedTrades()));
        return pausedTrades;
    }

    private boolean isAutoConfEnabled() {
        return preferences.findAutoConfirmSettings("XMR").map(AutoConfirmSettings::isEnabled).orElse(false);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // What applies
    ///////////////////////////////////////////////////////////////////////////////////////////

    // An automatic rejection does not end a stop which the user has accepted from an earlier security advisory
    public boolean isApplied(SecurityAdvisoryEntry entry) {
        return getAnswerOfUser(entry).orElseGet(() -> isEarlierStopAccepted(entry) || getAnswer(entry).orElse(false));
    }

    @Override
    public List<String> getAppliedValues(SecurityAdvisoryEntry.Kind kind) {
        return getEntries(kind.getType()).stream()
                .filter(entry -> entry.kind() == kind)
                .filter(this::isApplied)
                .map(SecurityAdvisoryEntry::value)
                .toList();
    }

    @Override
    public List<PaymentAccountFilter> getBannedPaymentAccounts() {
        return securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE)
                .map(securityAdvisory -> ((TradeSecurityAdvisory) securityAdvisory.getContent()).bannedPaymentAccounts())
                .orElse(List.of())
                .stream()
                // An answer of another version can be stored for an account which this version does not ask about
                .filter(TradeSecurityAdvisory::identifiesAccount)
                .filter(account -> getAnswer(SecurityAdvisoryEntry.of(account)).orElse(false))
                .toList();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Private
    ///////////////////////////////////////////////////////////////////////////////////////////

    private List<PendingSecurityAdvisory> getSecurityAdvisories(Function<SecurityAdvisoryType, List<SecurityAdvisoryEntry>> entriesOfType) {
        return Arrays.stream(SecurityAdvisoryType.values())
                .filter(type -> !entriesOfType.apply(type).isEmpty())
                .map(type -> new PendingSecurityAdvisory(type,
                        getId(type, entriesOfType.apply(type)),
                        securityAdvisoryService.getSecurityAdvisory(type).orElseThrow().getDate(),
                        securityAdvisoryService.getSigner(type).orElseThrow(),
                        entriesOfType.apply(type)))
                .sorted(Comparator.comparingLong(PendingSecurityAdvisory::date).reversed())
                .toList();
    }

    // Changes with the security advisory, and also if the user withdraws the answers about other entries of the same security advisory
    private String getId(SecurityAdvisoryType type, List<SecurityAdvisoryEntry> entries) {
        String securityAdvisoryId = securityAdvisoryService.getSecurityAdvisoryId(type).orElseThrow();
        String keys = entries.stream().map(SecurityAdvisoryEntry::getKey).collect(Collectors.joining("\n"));
        return Hex.encode(Hash.getSha256Hash(securityAdvisoryId + "\n" + keys));
    }

    private Stream<SecurityAdvisoryEntry> getCurrentEntries() {
        return Arrays.stream(SecurityAdvisoryType.values()).flatMap(type -> getEntries(type).stream());
    }

    // Such a stop does not show for which problem it is. The signers can have ended it and used it again for another
    // one while this node was offline, so the user learns about it again. An accepted stop goes on, as the protection
    // must not end while a question waits.
    private void dropAnswersOfStopsWithoutVersion(SecurityAdvisory newerSecurityAdvisory) {
        Set<String> keys = newerSecurityAdvisory.getContent().getEntries().stream()
                .filter(SecurityAdvisoryEntry::isStopWithoutVersion)
                .map(SecurityAdvisoryEntry::getKey)
                .collect(Collectors.toSet());
        // Persisted together with the newer security advisory
        choices.getAnswerByEntry().entrySet()
                .removeIf(answer -> !answer.getValue() && keys.contains(answer.getKey()));
        choices.getInformedEntries().removeAll(keys);
        entriesBeingShown.removeAll(keys);
    }

    // An entry which the signers withdraw and add again later is asked again
    private void dropAnswersOfWithdrawnEntries() {
        Set<String> currentKeys = getCurrentEntries().map(SecurityAdvisoryEntry::getKey).collect(Collectors.toSet());
        List<SecurityAdvisoryEntry> pendingEntries = getCurrentEntries()
                .filter(entry -> getAnswerOfUser(entry).isEmpty())
                .toList();
        boolean dropped = choices.getAnswerByEntry().entrySet().removeIf(answer ->
                !currentKeys.contains(answer.getKey()) && !isHeldOver(answer, pendingEntries));
        dropped |= choices.getInformedEntries().retainAll(currentKeys);
        entriesBeingShown.retainAll(currentKeys);
        if (dropped) {
            securityAdvisoryService.requestPersistence();
        }
    }

    // The user has agreed to stop a feature until they have updated to a version, or on all versions. When the signers
    // change the version or change from one to the other, the node asks about the new stop, and the accepted one must
    // not end while this question waits. The answer ends it. While the security advisory still contains the accepted
    // stop, that one applies by its own answer.
    private boolean isEarlierStopAccepted(SecurityAdvisoryEntry pendingEntry) {
        // The offer book asks for every ban and offer, so a ban must not search all answers
        if (!pendingEntry.isStopWhichCanChange()) {
            return false;
        }
        Set<String> currentKeys = getEntries(pendingEntry.getType()).stream()
                .map(SecurityAdvisoryEntry::getKey)
                .collect(Collectors.toSet());
        return choices.getAnswerByEntry().entrySet().stream()
                .anyMatch(answer -> !currentKeys.contains(answer.getKey()) && isHeldOver(answer, List.of(pendingEntry)));
    }

    private static boolean isHeldOver(Map.Entry<String, Boolean> answer, List<SecurityAdvisoryEntry> pendingEntries) {
        return answer.getValue() &&
                pendingEntries.stream().anyMatch(entry -> entry.isStopOfSameFeature(answer.getKey()));
    }

    // A node without a user interface has no other way to tell it. Like the user interface, it names no traders or
    // accounts of a trade security advisory.
    private void logSecurityAdvisories(SecurityAdvisoryType... types) {
        getSecurityAdvisories(this::getAutomaticallyAnsweredEntries).stream()
                .filter(securityAdvisory -> List.of(types).contains(securityAdvisory.type()))
                .forEach(securityAdvisory -> log.warn("The {} Security Advisory issued on {} and signed with key {} " +
                                "was {} automatically according to your settings. Entries: {}.{}{}",
                        securityAdvisory.type(), Instant.ofEpochMilli(securityAdvisory.date()), securityAdvisory.signer().getId(),
                        getArrivalChoice().orElseThrow() == ArrivalChoice.ACCEPT ? "accepted" : "declined",
                        describeEntries(securityAdvisory),
                        describeStopsWhichGoOn(securityAdvisory, ""),
                        getArrivalChoice().orElseThrow() == ArrivalChoice.ACCEPT ? getRestartHint(securityAdvisory.entries()) : ""));
        getPendingSecurityAdvisories().stream()
                .filter(securityAdvisory -> List.of(types).contains(securityAdvisory.type()))
                .forEach(securityAdvisory -> log.warn("The {} Security Advisory issued on {} and signed with key {} " +
                                "needs a response in Bisq or via the API. Entries: {}. {}",
                        securityAdvisory.type(), Instant.ofEpochMilli(securityAdvisory.date()), securityAdvisory.signer().getId(),
                        describeEntries(securityAdvisory),
                        getEffectUntilAnswered(securityAdvisory)));
    }

    // Other sources can stop new trades as well, so it does not say that trading goes on
    private String getEffectUntilAnswered(PendingSecurityAdvisory securityAdvisory) {
        Set<TradeKind> pausedTrades = getPausedTrades(securityAdvisory.entries());
        String effect = pausedTrades.isEmpty() ? "This advisory does not pause trading while you decide." :
                pausedTrades.contains(TradeKind.OTHER) ? "Trading is paused until you respond." :
                        "Trades paused until you respond: " + pausedTrades + ".";
        return effect + describeStopsWhichGoOn(securityAdvisory, " until you respond") + getRestartHint(securityAdvisory.entries());
    }

    // A node without a user interface is restarted by its operator, who learns only from the log that it is needed
    private static String getRestartHint(Collection<SecurityAdvisoryEntry> entries) {
        return entries.stream().anyMatch(SecurityAdvisoryEntry::isAvoidedOnlyAfterRestart) ?
                " Restart Bisq after accepting to exclude the listed default seed nodes and Bitcoin nodes." : "";
    }

    private String describeStopsWhichGoOn(PendingSecurityAdvisory securityAdvisory, String until) {
        List<SecurityAdvisoryEntry> stopsWhichGoOn = getStopsWhichGoOn(securityAdvisory.entries());
        return stopsWhichGoOn.isEmpty() ? "" : " Restrictions accepted from an earlier advisory remain in effect" +
                until + ": " + stopsWhichGoOn + ".";
    }

    private static Object describeEntries(PendingSecurityAdvisory securityAdvisory) {
        return securityAdvisory.type() == SecurityAdvisoryType.TRADE ? countByKind(securityAdvisory.entries()) : securityAdvisory.entries();
    }

    private static Map<SecurityAdvisoryEntry.Kind, Long> countByKind(List<SecurityAdvisoryEntry> entries) {
        return entries.stream().collect(Collectors.groupingBy(SecurityAdvisoryEntry::kind,
                () -> new EnumMap<>(SecurityAdvisoryEntry.Kind.class),
                Collectors.counting()));
    }

    private void onDecided() {
        securityAdvisoryService.requestPersistence();
        notifyListeners();
    }

    // The answer is already recorded, so a failure of one listener must not keep the others on the old policy
    private void notifyListeners() {
        listeners.forEach(listener -> {
            try {
                listener.run();
            } catch (RuntimeException e) {
                log.error("Could not apply changes to Security Advisories", e);
            }
        });
    }
}
