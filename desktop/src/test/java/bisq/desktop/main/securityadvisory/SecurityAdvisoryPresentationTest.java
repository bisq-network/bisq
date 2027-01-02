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

import bisq.core.filter.DenyList;
import bisq.core.filter.FilterManager;
import bisq.core.filter.FilterPolicyService;
import bisq.core.securityadvisory.ArrivalChoice;
import bisq.core.securityadvisory.SecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryDecisionService;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryPayload;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.securityadvisory.SecurityAdvisorySigner;
import bisq.core.securityadvisory.SecurityAdvisorySigners;
import bisq.core.securityadvisory.SecurityAdvisoryStore;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.PendingSecurityAdvisory;
import bisq.core.securityadvisory.SignedSecurityAdvisory;
import bisq.core.securityadvisory.SoftwareSecurityAdvisory;
import bisq.core.securityadvisory.TradeSecurityAdvisory;
import bisq.core.offer.TradeKind;
import bisq.core.user.Preferences;

import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.storage.HashMapChangedListener;
import bisq.network.p2p.storage.P2PDataStorage;
import bisq.network.p2p.storage.payload.ProtectedStorageEntry;

import bisq.common.UserThread;
import bisq.common.config.Config;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.Sig;
import bisq.common.persistence.PersistenceManager;

import com.google.protobuf.ByteString;

import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static bisq.desktop.main.securityadvisory.SecurityAdvisoryPresentation.Choice.ARRIVAL;
import static bisq.desktop.main.securityadvisory.SecurityAdvisoryPresentation.Choice.BAN_LIST;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SecurityAdvisoryPresentationTest {
    private static final SecurityAdvisoryEntry TRADE_STOP = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, "9.9.9");
    private static final SecurityAdvisoryEntry DAO_STOP = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.DAO, "");
    private static final SecurityAdvisoryEntry TRADER = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADER, "trader.onion:9999");
    private static final SecurityAdvisorySigner SIGNER = new SecurityAdvisorySigners(new Config()).getSigners(SecurityAdvisoryType.SOFTWARE).get(0);
    private static final PendingSecurityAdvisory SOFTWARE_SECURITY_ADVISORY = new PendingSecurityAdvisory(SecurityAdvisoryType.SOFTWARE, "software", 1, SIGNER,
            List.of(TRADE_STOP));
    private static final PendingSecurityAdvisory TRADE_SECURITY_ADVISORY = new PendingSecurityAdvisory(SecurityAdvisoryType.TRADE, "trade", 2, SIGNER,
            List.of(TRADER));

    private final SecurityAdvisoryDecisionService service = mock(SecurityAdvisoryDecisionService.class);
    private final List<Object> shownWindows = new ArrayList<>();
    private final List<PendingSecurityAdvisory> informations = new ArrayList<>();
    private boolean isWindowOpen;
    private boolean isChoicesWindowCancelable;
    private int discardedWindows;

    private final SecurityAdvisoryPresentation presentation = new SecurityAdvisoryPresentation(service) {
        @Override
        boolean isWindowOpen() {
            return isWindowOpen;
        }

        @Override
        void showChoices(Set<Choice> choices, boolean isCancelable) {
            shownWindows.add(choices);
            isChoicesWindowCancelable = isCancelable;
            isWindowOpen = true;
        }

        @Override
        void showSecurityAdvisory(PendingSecurityAdvisory securityAdvisory) {
            shownWindows.add(securityAdvisory);
            isWindowOpen = true;
        }

        @Override
        void showInformation(PendingSecurityAdvisory securityAdvisory) {
            informations.add(securityAdvisory);
            isWindowOpen = true;
        }

        @Override
        void discardWindow() {
            discardedWindows++;
        }
    };

    @BeforeEach
    void setUp() {
        when(service.getBanListAccepted()).thenReturn(Optional.of(true));
        when(service.getArrivalChoice()).thenReturn(Optional.of(ArrivalChoice.PAUSE));
        setPending();
    }

    // Every user, and they cannot postpone it
    @Test
    void theFirstStartAsksForBothChoicesBeforeTheSecurityAdvisories() {
        when(service.getBanListAccepted()).thenReturn(Optional.empty());
        when(service.getArrivalChoice()).thenReturn(Optional.empty());
        setPending(SOFTWARE_SECURITY_ADVISORY);

        presentation.onMainWindowShown();
        assertEquals(List.of(EnumSet.of(BAN_LIST, ARRIVAL)), shownWindows);
        assertFalse(isChoicesWindowCancelable);

        when(service.getBanListAccepted()).thenReturn(Optional.of(false));
        when(service.getArrivalChoice()).thenReturn(Optional.of(ArrivalChoice.PAUSE));
        closeWindow();
        assertEquals(List.of(EnumSet.of(BAN_LIST, ARRIVAL), SOFTWARE_SECURITY_ADVISORY), shownWindows);
    }

    @Test
    void theStartAsksOnlyForAMissingChoice() {
        when(service.getArrivalChoice()).thenReturn(Optional.empty());
        presentation.onMainWindowShown();
        assertEquals(List.of(EnumSet.of(ARRIVAL)), shownWindows);
    }

    @Test
    void thePreferencesShowAllChoicesAndTheArrivalChoiceOnlyWithoutTheOption() {
        presentation.showAllChoices();
        assertTrue(isChoicesWindowCancelable);
        when(service.isArrivalChoiceSetByOption()).thenReturn(true);
        presentation.showAllChoices();

        assertEquals(List.of(EnumSet.of(BAN_LIST, ARRIVAL), EnumSet.of(BAN_LIST)), shownWindows);
    }

    @Test
    void thePreferencesReplaceAWindowWhichIsStillOpen() {
        setPending(SOFTWARE_SECURITY_ADVISORY);
        presentation.askNext();

        presentation.showAllChoices();
        assertEquals(1, discardedWindows);

        // The window with the choices is not the one of the security advisory, so a newer security advisory does not replace it
        setPending(TRADE_SECURITY_ADVISORY, SOFTWARE_SECURITY_ADVISORY);
        presentation.askNext();
        assertEquals(1, discardedWindows);
        closeWindow();
        assertEquals(List.of(SOFTWARE_SECURITY_ADVISORY, EnumSet.of(BAN_LIST, ARRIVAL), TRADE_SECURITY_ADVISORY), shownWindows);
    }

    @Test
    void thePreferencesOfferToAnswerAgainOnlyIfTheUserHasAnswered() {
        when(service.hasAnswers()).thenReturn(true);
        presentation.showAllChoices();
        assertEquals(List.of(EnumSet.allOf(SecurityAdvisoryPresentation.Choice.class)), shownWindows);

        presentation.saveChoices(true, ArrivalChoice.PAUSE, false);
        verify(service).updateChoices(true, ArrivalChoice.PAUSE, false);

        presentation.saveChoices(true, ArrivalChoice.PAUSE, true);
        verify(service).updateChoices(true, ArrivalChoice.PAUSE, true);
    }

    @Test
    void savesOnlyTheChoicesWhichWereAsked() {
        presentation.saveChoices(false, null, false);
        verify(service).updateChoices(false, null, false);

        presentation.saveChoices(null, ArrivalChoice.ACCEPT, false);
        verify(service).updateChoices(null, ArrivalChoice.ACCEPT, false);
    }

    // Rejecting the release ban list while withdrawing a rejected security advisory answer under PAUSE must not expose an
    // unheld intermediate policy state between the two changes
    @Test
    @SuppressWarnings("unchecked")
    void savingCombinedChoicesDoesNotTransientlyReleaseAHold() {
        long now = TimeUnit.DAYS.toMillis(20_000);
        String trader = "trader.onion:9999";
        SecurityAdvisory securityAdvisory = new SecurityAdvisory(Config.baseCurrencyNetwork().name(), now - 1,
                new TradeSecurityAdvisory(List.of(trader), List.of()));
        SignedSecurityAdvisory signedSecurityAdvisory = SignedSecurityAdvisory.fromProto(protobuf.SignedSecurityAdvisory.newBuilder()
                .setSecurityAdvisoryBytes(ByteString.copyFrom(securityAdvisory.encodeCanonical()))
                .setSignature(ByteString.copyFrom(new byte[]{1}))
                .build());
        SecurityAdvisoryPayload payload = new SecurityAdvisoryPayload(signedSecurityAdvisory, Sig.generateKeyPair().getPublic());
        ProtectedStorageEntry entry = mock(ProtectedStorageEntry.class);
        when(entry.getProtectedStoragePayload()).thenReturn(payload);

        P2PService p2PService = mock(P2PService.class);
        when(p2PService.isBootstrapped()).thenReturn(true);
        when(p2PService.getDataMap()).thenReturn(Map.of(new P2PDataStorage.ByteArray(new byte[]{1}), entry));
        KeyRing keyRing = mock(KeyRing.class);
        when(keyRing.getSignatureKeyPair()).thenReturn(Sig.generateKeyPair());
        SecurityAdvisorySigners signers = mock(SecurityAdvisorySigners.class);
        when(signers.findSigner(signedSecurityAdvisory)).thenReturn(Optional.of(SIGNER));
        Preferences preferences = mock(Preferences.class);
        when(preferences.findAutoConfirmSettings("XMR")).thenReturn(Optional.empty());
        DenyList denyList = mock(DenyList.class);
        when(denyList.getNodeAddressesBannedFromTrading()).thenReturn(List.of(trader));
        FilterManager filterManager = mock(FilterManager.class);
        when(filterManager.filterProperty()).thenReturn(new SimpleObjectProperty<>());

        SecurityAdvisoryService realSecurityAdvisoryService = new SecurityAdvisoryService(p2PService, keyRing, signers,
                mock(PersistenceManager.class), Clock.fixed(Instant.ofEpochMilli(now), ZoneOffset.UTC));
        SecurityAdvisoryDecisionService realDecisionService =
                new SecurityAdvisoryDecisionService(realSecurityAdvisoryService, preferences, new Config());
        FilterPolicyService policyService = new FilterPolicyService(denyList, filterManager, realDecisionService);
        realSecurityAdvisoryService.onAllServicesInitialized();
        realDecisionService.onAllServicesInitialized();

        // Start held by the accepted release ban while the trade security advisory entry is rejected
        realDecisionService.setBanListAccepted(true);
        realDecisionService.setArrivalChoice(ArrivalChoice.PAUSE);
        assertTrue(realDecisionService.answer(realDecisionService.getPendingSecurityAdvisories().get(0), false));
        assertTrue(policyService.isNodeAddressBanned(new NodeAddress(trader)));
        assertFalse(policyService.isNewTradePaused(TradeKind.OTHER));

        AtomicInteger policyChanges = new AtomicInteger();
        policyService.addListener(() -> {
            policyChanges.incrementAndGet();
            assertTrue(policyService.isNodeAddressBanned(new NodeAddress(trader)) ||
                    policyService.isNewTradePaused(TradeKind.OTHER));
            assertFalse(policyService.isNodeAddressBanned(new NodeAddress(trader)));
            assertTrue(policyService.isNewTradePaused(TradeKind.OTHER));
        });

        SecurityAdvisoryPresentation realPresentation = new SecurityAdvisoryPresentation(realDecisionService);
        realPresentation.saveChoices(false, ArrivalChoice.PAUSE, true);

        assertEquals(1, policyChanges.get());
    }

    // Closing an older automatic information window after a newer software security advisory with the same unversioned stop
    // has arrived must still inform the user about the newer security advisory
    @Test
    @SuppressWarnings("unchecked")
    void closingAnOlderInformationWindowStillShowsANewerSoftwareStop() {
        long now = TimeUnit.DAYS.toMillis(20_000);
        Executor previousExecutor = UserThread.getExecutor();
        UserThread.setExecutor(Runnable::run);
        try {
            for (ArrivalChoice choice : List.of(ArrivalChoice.ACCEPT, ArrivalChoice.REJECT)) {
                SecurityAdvisory firstSecurityAdvisory = new SecurityAdvisory(Config.baseCurrencyNetwork().name(), now - 2,
                        new SoftwareSecurityAdvisory("", "", false, true, false, false, false));
                SecurityAdvisory secondSecurityAdvisory = new SecurityAdvisory(Config.baseCurrencyNetwork().name(), now - 1,
                        new SoftwareSecurityAdvisory("", "", false, true, false, false, false));
                SignedSecurityAdvisory firstSigned = SignedSecurityAdvisory.fromProto(protobuf.SignedSecurityAdvisory.newBuilder()
                        .setSecurityAdvisoryBytes(ByteString.copyFrom(firstSecurityAdvisory.encodeCanonical()))
                        .setSignature(ByteString.copyFrom(new byte[]{1}))
                        .build());
                SignedSecurityAdvisory secondSigned = SignedSecurityAdvisory.fromProto(protobuf.SignedSecurityAdvisory.newBuilder()
                        .setSecurityAdvisoryBytes(ByteString.copyFrom(secondSecurityAdvisory.encodeCanonical()))
                        .setSignature(ByteString.copyFrom(new byte[]{2}))
                        .build());
                ProtectedStorageEntry firstEntry = mock(ProtectedStorageEntry.class);
                when(firstEntry.getProtectedStoragePayload())
                        .thenReturn(new SecurityAdvisoryPayload(firstSigned, Sig.generateKeyPair().getPublic()));
                ProtectedStorageEntry secondEntry = mock(ProtectedStorageEntry.class);
                when(secondEntry.getProtectedStoragePayload())
                        .thenReturn(new SecurityAdvisoryPayload(secondSigned, Sig.generateKeyPair().getPublic()));

                P2PService p2PService = mock(P2PService.class);
                when(p2PService.isBootstrapped()).thenReturn(true);
                when(p2PService.getDataMap())
                        .thenReturn(Map.of(new P2PDataStorage.ByteArray(new byte[]{1}), firstEntry));
                KeyRing keyRing = mock(KeyRing.class);
                when(keyRing.getSignatureKeyPair()).thenReturn(Sig.generateKeyPair());
                SecurityAdvisorySigners signers = mock(SecurityAdvisorySigners.class);
                when(signers.findSigner(any())).thenReturn(Optional.of(SIGNER));
                Preferences preferences = mock(Preferences.class);
                when(preferences.findAutoConfirmSettings("XMR")).thenReturn(Optional.empty());

                SecurityAdvisoryService realSecurityAdvisoryService = new SecurityAdvisoryService(p2PService, keyRing, signers,
                        mock(PersistenceManager.class), Clock.fixed(Instant.ofEpochMilli(now), ZoneOffset.UTC));
                SecurityAdvisoryDecisionService realDecisionService =
                        new SecurityAdvisoryDecisionService(realSecurityAdvisoryService, preferences, new Config());
                realSecurityAdvisoryService.onAllServicesInitialized();
                realDecisionService.onAllServicesInitialized();
                realDecisionService.setBanListAccepted(true);
                realDecisionService.setArrivalChoice(choice);

                List<PendingSecurityAdvisory> shownInfos = new ArrayList<>();
                boolean[] open = {false};
                SecurityAdvisoryPresentation realPresentation = new SecurityAdvisoryPresentation(realDecisionService) {
                    @Override
                    boolean isWindowOpen() {
                        return open[0];
                    }

                    @Override
                    void showInformation(PendingSecurityAdvisory securityAdvisory) {
                        shownInfos.add(securityAdvisory);
                        open[0] = true;
                    }
                };

                realPresentation.askNext();
                assertEquals(1, shownInfos.size(), choice.name());
                realDecisionService.onInformationOpened(shownInfos.get(0));

                // Newer software security advisory arrives while the older information window is still open
                ArgumentCaptor<HashMapChangedListener> mapListener = ArgumentCaptor.forClass(HashMapChangedListener.class);
                verify(p2PService).addHashSetChangedListener(mapListener.capture());
                mapListener.getValue().onAdded(List.of(secondEntry));

                // Closing the older window asks for the next window
                realDecisionService.onInformationClosed();
                open[0] = false;
                realPresentation.askNext();

                assertEquals(2, shownInfos.size(), choice.name());
                assertEquals(secondSecurityAdvisory.getDate(), shownInfos.get(1).date(), choice.name());
            }
        } finally {
            UserThread.setExecutor(previousExecutor);
        }
    }

    @Test
    void informsAboutTheAutomaticAnswersAfterTheQuestions() {
        when(service.getSecurityAdvisoriesToInformAbout()).thenReturn(List.of(TRADE_SECURITY_ADVISORY, SOFTWARE_SECURITY_ADVISORY));
        setPending(SOFTWARE_SECURITY_ADVISORY);
        presentation.askNext();
        assertEquals(List.of(), informations);

        setPending();
        closeWindow();
        assertEquals(List.of(TRADE_SECURITY_ADVISORY), informations);

        // A change does not replace the information
        presentation.askNext();
        assertEquals(1, informations.size());

        when(service.getSecurityAdvisoriesToInformAbout()).thenReturn(List.of());
        closeWindow();
        assertEquals(1, informations.size());
    }

    // Only the newest security advisory is shown. An older one follows when the user has answered or closed it.
    @Test
    void asksAboutOneSecurityAdvisoryAfterTheOtherTheNewestOneFirst() {
        setPending(TRADE_SECURITY_ADVISORY, SOFTWARE_SECURITY_ADVISORY);

        presentation.askNext();
        presentation.askNext();
        assertEquals(List.of(TRADE_SECURITY_ADVISORY), shownWindows);

        // The service tells the listeners about the answer while the window is still closing
        setPending(SOFTWARE_SECURITY_ADVISORY);
        presentation.answer(TRADE_SECURITY_ADVISORY, true);
        verify(service).answer(TRADE_SECURITY_ADVISORY, true);
        presentation.askNext();
        assertEquals(List.of(TRADE_SECURITY_ADVISORY), shownWindows);

        closeWindow();
        assertEquals(List.of(TRADE_SECURITY_ADVISORY, SOFTWARE_SECURITY_ADVISORY), shownWindows);
        assertEquals(0, discardedWindows);

        presentation.answer(SOFTWARE_SECURITY_ADVISORY, false);
        verify(service).answer(SOFTWARE_SECURITY_ADVISORY, false);
    }

    @Test
    void aNewerSecurityAdvisoryReplacesTheOpenWindow() {
        setPending(SOFTWARE_SECURITY_ADVISORY);
        presentation.askNext();

        setPending(TRADE_SECURITY_ADVISORY, SOFTWARE_SECURITY_ADVISORY);
        presentation.askNext();
        presentation.askNext();
        assertEquals(List.of(SOFTWARE_SECURITY_ADVISORY), shownWindows);
        assertEquals(1, discardedWindows);

        closeWindow();
        assertEquals(List.of(SOFTWARE_SECURITY_ADVISORY, TRADE_SECURITY_ADVISORY), shownWindows);

        // Also if it lifts the security advisory of the window
        setPending(SOFTWARE_SECURITY_ADVISORY);
        presentation.askNext();
        assertEquals(2, discardedWindows);
        closeWindow();
        assertEquals(List.of(SOFTWARE_SECURITY_ADVISORY, TRADE_SECURITY_ADVISORY, SOFTWARE_SECURITY_ADVISORY), shownWindows);
    }

    @Test
    void noSecurityAdvisoryReplacesTheWindowWithTheChoices() {
        when(service.getBanListAccepted()).thenReturn(Optional.empty());
        presentation.askNext();

        setPending(SOFTWARE_SECURITY_ADVISORY);
        presentation.askNext();
        assertEquals(List.of(EnumSet.of(BAN_LIST)), shownWindows);
        assertEquals(0, discardedWindows);
    }

    @Test
    void asksAboutAPostponedSecurityAdvisoryOnlyWhenItHasANewEntryOrTheUserOpensTheChoices() {
        setPending(SOFTWARE_SECURITY_ADVISORY);
        presentation.askNext();

        presentation.onSecurityAdvisoryPostponed(SOFTWARE_SECURITY_ADVISORY);
        closeWindow();
        assertEquals(1, shownWindows.size());

        PendingSecurityAdvisory newerSecurityAdvisory = new PendingSecurityAdvisory(SecurityAdvisoryType.SOFTWARE, "newer", 3, SIGNER,
                List.of(TRADE_STOP, DAO_STOP));
        setPending(newerSecurityAdvisory);
        presentation.askNext();
        assertEquals(newerSecurityAdvisory, shownWindows.get(1));

        presentation.onSecurityAdvisoryPostponed(newerSecurityAdvisory);
        closeWindow();
        assertEquals(2, shownWindows.size());

        presentation.showAllChoices();
        closeWindow();
        assertEquals(newerSecurityAdvisory, shownWindows.get(3));
        assertEquals(0, discardedWindows);
    }

    // The signers can add an entry again for another reason, see rule 4 of security-advisory-decisions.md
    @Test
    void asksAgainAboutAPostponedEntryWhichTheSignersWithdrawAndAddAgain() {
        setPending(SOFTWARE_SECURITY_ADVISORY);
        presentation.askNext();
        presentation.onSecurityAdvisoryPostponed(SOFTWARE_SECURITY_ADVISORY);
        closeWindow();

        setPending();
        presentation.askNext();
        PendingSecurityAdvisory withEntryAgain = new PendingSecurityAdvisory(SecurityAdvisoryType.SOFTWARE, "again", 3, SIGNER, List.of(TRADE_STOP));
        setPending(withEntryAgain);
        presentation.askNext();

        assertEquals(List.of(SOFTWARE_SECURITY_ADVISORY, withEntryAgain), shownWindows);
    }

    // The user has answered every window which they were shown, so no question of theirs is open
    @Test
    void asksAgainAboutAPostponedEntryWhichWaitsAgainAfterItsAnswer() {
        setPending(SOFTWARE_SECURITY_ADVISORY);
        presentation.askNext();
        presentation.onSecurityAdvisoryPostponed(SOFTWARE_SECURITY_ADVISORY);
        closeWindow();
        PendingSecurityAdvisory withOtherEntry = new PendingSecurityAdvisory(SecurityAdvisoryType.SOFTWARE, "other", 3, SIGNER,
                List.of(TRADE_STOP, DAO_STOP));
        setPending(withOtherEntry);
        presentation.askNext();

        presentation.answer(withOtherEntry, false);
        setPending();
        closeWindow();
        PendingSecurityAdvisory afterAnswer = new PendingSecurityAdvisory(SecurityAdvisoryType.SOFTWARE, "after", 4, SIGNER, List.of(TRADE_STOP));
        setPending(afterAnswer);
        presentation.askNext();

        assertEquals(List.of(SOFTWARE_SECURITY_ADVISORY, withOtherEntry, afterAnswer), shownWindows);
    }

    // The user can postpone the newest security advisory and answer an older one
    @Test
    void aPostponedSecurityAdvisoryDoesNotHideAnOlderOne() {
        setPending(TRADE_SECURITY_ADVISORY, SOFTWARE_SECURITY_ADVISORY);
        presentation.askNext();

        presentation.onSecurityAdvisoryPostponed(TRADE_SECURITY_ADVISORY);
        closeWindow();
        assertEquals(List.of(TRADE_SECURITY_ADVISORY, SOFTWARE_SECURITY_ADVISORY), shownWindows);
    }

    @Test
    void asksLaterIfTooManyPopupsAreWaiting() {
        setPending(SOFTWARE_SECURITY_ADVISORY);
        QuestionWindow window = mock(QuestionWindow.class);
        when(window.getIsHiddenProperty()).thenReturn(new SimpleBooleanProperty());
        ArgumentCaptor<Runnable> retry = ArgumentCaptor.forClass(Runnable.class);
        try (MockedStatic<UserThread> userThread = mockStatic(UserThread.class)) {
            isWindowOpen = true;
            presentation.show(window);
            userThread.verifyNoInteractions();

            isWindowOpen = false;
            presentation.show(window);
            userThread.verify(() -> UserThread.runAfter(retry.capture(), anyLong()));
        }
        assertEquals(List.of(), shownWindows);

        retry.getValue().run();
        assertEquals(List.of(SOFTWARE_SECURITY_ADVISORY), shownWindows);
    }

    private void setPending(PendingSecurityAdvisory... newestFirst) {
        when(service.getPendingSecurityAdvisories()).thenReturn(List.of(newestFirst));
    }

    private void closeWindow() {
        isWindowOpen = false;
        presentation.askNext();
    }
}
