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

import bisq.core.filter.DenyList;
import bisq.core.filter.FilterManager;
import bisq.core.filter.FilterPolicyService;
import bisq.core.notice.ArrivalChoice;
import bisq.core.notice.Notice;
import bisq.core.notice.NoticeDecisionService;
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticePayload;
import bisq.core.notice.NoticeService;
import bisq.core.notice.NoticeSigner;
import bisq.core.notice.NoticeSigners;
import bisq.core.notice.NoticeStore;
import bisq.core.notice.NoticeType;
import bisq.core.notice.PendingNotice;
import bisq.core.notice.SignedNotice;
import bisq.core.notice.SoftwareNotice;
import bisq.core.notice.TradeNotice;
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

import static bisq.desktop.main.notices.NoticePresentation.Choice.ARRIVAL;
import static bisq.desktop.main.notices.NoticePresentation.Choice.BAN_LIST;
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

class NoticePresentationTest {
    private static final NoticeEntry TRADE_STOP = new NoticeEntry(NoticeEntry.Kind.TRADE_BELOW_VERSION, "9.9.9");
    private static final NoticeEntry DAO_STOP = new NoticeEntry(NoticeEntry.Kind.DAO, "");
    private static final NoticeEntry TRADER = new NoticeEntry(NoticeEntry.Kind.TRADER, "trader.onion:9999");
    private static final NoticeSigner SIGNER = new NoticeSigners(new Config()).getSigners(NoticeType.SOFTWARE).get(0);
    private static final PendingNotice SOFTWARE_NOTICE = new PendingNotice(NoticeType.SOFTWARE, "software", 1, SIGNER,
            List.of(TRADE_STOP));
    private static final PendingNotice TRADE_NOTICE = new PendingNotice(NoticeType.TRADE, "trade", 2, SIGNER,
            List.of(TRADER));

    private final NoticeDecisionService service = mock(NoticeDecisionService.class);
    private final List<Object> shownWindows = new ArrayList<>();
    private final List<PendingNotice> informations = new ArrayList<>();
    private boolean isWindowOpen;
    private boolean isChoicesWindowCancelable;
    private int discardedWindows;

    private final NoticePresentation presentation = new NoticePresentation(service) {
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
        void showNotice(PendingNotice notice) {
            shownWindows.add(notice);
            isWindowOpen = true;
        }

        @Override
        void showInformation(PendingNotice notice) {
            informations.add(notice);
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
    void theFirstStartAsksForBothChoicesBeforeTheNotices() {
        when(service.getBanListAccepted()).thenReturn(Optional.empty());
        when(service.getArrivalChoice()).thenReturn(Optional.empty());
        setPending(SOFTWARE_NOTICE);

        presentation.onMainWindowShown();
        assertEquals(List.of(EnumSet.of(BAN_LIST, ARRIVAL)), shownWindows);
        assertFalse(isChoicesWindowCancelable);

        when(service.getBanListAccepted()).thenReturn(Optional.of(false));
        when(service.getArrivalChoice()).thenReturn(Optional.of(ArrivalChoice.PAUSE));
        closeWindow();
        assertEquals(List.of(EnumSet.of(BAN_LIST, ARRIVAL), SOFTWARE_NOTICE), shownWindows);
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
        setPending(SOFTWARE_NOTICE);
        presentation.askNext();

        presentation.showAllChoices();
        assertEquals(1, discardedWindows);

        // The window with the choices is not the one of the notice, so a newer notice does not replace it
        setPending(TRADE_NOTICE, SOFTWARE_NOTICE);
        presentation.askNext();
        assertEquals(1, discardedWindows);
        closeWindow();
        assertEquals(List.of(SOFTWARE_NOTICE, EnumSet.of(BAN_LIST, ARRIVAL), TRADE_NOTICE), shownWindows);
    }

    @Test
    void thePreferencesOfferToAnswerAgainOnlyIfTheUserHasAnswered() {
        when(service.hasAnswers()).thenReturn(true);
        presentation.showAllChoices();
        assertEquals(List.of(EnumSet.allOf(NoticePresentation.Choice.class)), shownWindows);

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

    // Rejecting the release ban list while withdrawing a rejected notice answer under PAUSE must not expose an
    // unheld intermediate policy state between the two changes
    @Test
    @SuppressWarnings("unchecked")
    void savingCombinedChoicesDoesNotTransientlyReleaseAHold() {
        long now = TimeUnit.DAYS.toMillis(20_000);
        String trader = "trader.onion:9999";
        Notice notice = new Notice(Config.baseCurrencyNetwork().name(), now - 1,
                new TradeNotice(List.of(trader), List.of()));
        SignedNotice signedNotice = SignedNotice.fromProto(protobuf.SignedNotice.newBuilder()
                .setNoticeBytes(ByteString.copyFrom(notice.encodeCanonical()))
                .setSignature(ByteString.copyFrom(new byte[]{1}))
                .build());
        NoticePayload payload = new NoticePayload(signedNotice, Sig.generateKeyPair().getPublic());
        ProtectedStorageEntry entry = mock(ProtectedStorageEntry.class);
        when(entry.getProtectedStoragePayload()).thenReturn(payload);

        P2PService p2PService = mock(P2PService.class);
        when(p2PService.isBootstrapped()).thenReturn(true);
        when(p2PService.getDataMap()).thenReturn(Map.of(new P2PDataStorage.ByteArray(new byte[]{1}), entry));
        KeyRing keyRing = mock(KeyRing.class);
        when(keyRing.getSignatureKeyPair()).thenReturn(Sig.generateKeyPair());
        NoticeSigners signers = mock(NoticeSigners.class);
        when(signers.findSigner(signedNotice)).thenReturn(Optional.of(SIGNER));
        Preferences preferences = mock(Preferences.class);
        when(preferences.findAutoConfirmSettings("XMR")).thenReturn(Optional.empty());
        DenyList denyList = mock(DenyList.class);
        when(denyList.getNodeAddressesBannedFromTrading()).thenReturn(List.of(trader));
        FilterManager filterManager = mock(FilterManager.class);
        when(filterManager.filterProperty()).thenReturn(new SimpleObjectProperty<>());

        NoticeService realNoticeService = new NoticeService(p2PService, keyRing, signers,
                mock(PersistenceManager.class), Clock.fixed(Instant.ofEpochMilli(now), ZoneOffset.UTC));
        NoticeDecisionService realDecisionService =
                new NoticeDecisionService(realNoticeService, preferences, new Config());
        FilterPolicyService policyService = new FilterPolicyService(denyList, filterManager, realDecisionService);
        realNoticeService.onAllServicesInitialized();
        realDecisionService.onAllServicesInitialized();

        // Start held by the accepted release ban while the trade notice entry is rejected
        realDecisionService.setBanListAccepted(true);
        realDecisionService.setArrivalChoice(ArrivalChoice.PAUSE);
        realDecisionService.answer(realDecisionService.getEntries(NoticeType.TRADE), false);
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

        NoticePresentation realPresentation = new NoticePresentation(realDecisionService);
        realPresentation.saveChoices(false, ArrivalChoice.PAUSE, true);

        assertEquals(1, policyChanges.get());
    }

    // Closing an older automatic information window after a newer software notice with the same unversioned stop
    // has arrived must still inform the user about the newer notice
    @Test
    @SuppressWarnings("unchecked")
    void closingAnOlderInformationWindowStillShowsANewerSoftwareStop() {
        long now = TimeUnit.DAYS.toMillis(20_000);
        Executor previousExecutor = UserThread.getExecutor();
        UserThread.setExecutor(Runnable::run);
        try {
            for (ArrivalChoice choice : List.of(ArrivalChoice.ACCEPT, ArrivalChoice.REJECT)) {
                Notice firstNotice = new Notice(Config.baseCurrencyNetwork().name(), now - 2,
                        new SoftwareNotice("", "", false, true, false, false));
                Notice secondNotice = new Notice(Config.baseCurrencyNetwork().name(), now - 1,
                        new SoftwareNotice("", "", false, true, false, false));
                SignedNotice firstSigned = SignedNotice.fromProto(protobuf.SignedNotice.newBuilder()
                        .setNoticeBytes(ByteString.copyFrom(firstNotice.encodeCanonical()))
                        .setSignature(ByteString.copyFrom(new byte[]{1}))
                        .build());
                SignedNotice secondSigned = SignedNotice.fromProto(protobuf.SignedNotice.newBuilder()
                        .setNoticeBytes(ByteString.copyFrom(secondNotice.encodeCanonical()))
                        .setSignature(ByteString.copyFrom(new byte[]{2}))
                        .build());
                ProtectedStorageEntry firstEntry = mock(ProtectedStorageEntry.class);
                when(firstEntry.getProtectedStoragePayload())
                        .thenReturn(new NoticePayload(firstSigned, Sig.generateKeyPair().getPublic()));
                ProtectedStorageEntry secondEntry = mock(ProtectedStorageEntry.class);
                when(secondEntry.getProtectedStoragePayload())
                        .thenReturn(new NoticePayload(secondSigned, Sig.generateKeyPair().getPublic()));

                P2PService p2PService = mock(P2PService.class);
                when(p2PService.isBootstrapped()).thenReturn(true);
                when(p2PService.getDataMap())
                        .thenReturn(Map.of(new P2PDataStorage.ByteArray(new byte[]{1}), firstEntry));
                KeyRing keyRing = mock(KeyRing.class);
                when(keyRing.getSignatureKeyPair()).thenReturn(Sig.generateKeyPair());
                NoticeSigners signers = mock(NoticeSigners.class);
                when(signers.findSigner(any())).thenReturn(Optional.of(SIGNER));
                Preferences preferences = mock(Preferences.class);
                when(preferences.findAutoConfirmSettings("XMR")).thenReturn(Optional.empty());

                NoticeService realNoticeService = new NoticeService(p2PService, keyRing, signers,
                        mock(PersistenceManager.class), Clock.fixed(Instant.ofEpochMilli(now), ZoneOffset.UTC));
                NoticeDecisionService realDecisionService =
                        new NoticeDecisionService(realNoticeService, preferences, new Config());
                realNoticeService.onAllServicesInitialized();
                realDecisionService.onAllServicesInitialized();
                realDecisionService.setBanListAccepted(true);
                realDecisionService.setArrivalChoice(choice);

                List<PendingNotice> shownInfos = new ArrayList<>();
                boolean[] open = {false};
                NoticePresentation realPresentation = new NoticePresentation(realDecisionService) {
                    @Override
                    boolean isWindowOpen() {
                        return open[0];
                    }

                    @Override
                    void showInformation(PendingNotice notice) {
                        shownInfos.add(notice);
                        open[0] = true;
                    }
                };

                realPresentation.askNext();
                assertEquals(1, shownInfos.size(), choice.name());
                PendingNotice olderShown = shownInfos.get(0);

                // Newer software notice arrives while the older information window is still open
                ArgumentCaptor<HashMapChangedListener> mapListener = ArgumentCaptor.forClass(HashMapChangedListener.class);
                verify(p2PService).addHashSetChangedListener(mapListener.capture());
                mapListener.getValue().onAdded(List.of(secondEntry));

                // Closing the older window calls onInformed(olderShown) and asks for the next window
                realDecisionService.onInformed(olderShown);
                open[0] = false;
                realPresentation.askNext();

                assertEquals(2, shownInfos.size(), choice.name());
                assertEquals(secondNotice.getDate(), shownInfos.get(1).date(), choice.name());
            }
        } finally {
            UserThread.setExecutor(previousExecutor);
        }
    }

    @Test
    void informsAboutTheAutomaticAnswersAfterTheQuestions() {
        when(service.getNoticesToInformAbout()).thenReturn(List.of(TRADE_NOTICE, SOFTWARE_NOTICE));
        setPending(SOFTWARE_NOTICE);
        presentation.askNext();
        assertEquals(List.of(), informations);

        setPending();
        closeWindow();
        assertEquals(List.of(TRADE_NOTICE), informations);

        // A change does not replace the information
        presentation.askNext();
        assertEquals(1, informations.size());

        when(service.getNoticesToInformAbout()).thenReturn(List.of());
        closeWindow();
        assertEquals(1, informations.size());
    }

    // Only the newest notice is shown. An older one follows when the user has answered or closed it.
    @Test
    void asksAboutOneNoticeAfterTheOtherTheNewestOneFirst() {
        setPending(TRADE_NOTICE, SOFTWARE_NOTICE);

        presentation.askNext();
        presentation.askNext();
        assertEquals(List.of(TRADE_NOTICE), shownWindows);

        // The service tells the listeners about the answer while the window is still closing
        setPending(SOFTWARE_NOTICE);
        presentation.answer(TRADE_NOTICE, true);
        verify(service).answer(List.of(TRADER), true);
        presentation.askNext();
        assertEquals(List.of(TRADE_NOTICE), shownWindows);

        closeWindow();
        assertEquals(List.of(TRADE_NOTICE, SOFTWARE_NOTICE), shownWindows);
        assertEquals(0, discardedWindows);

        presentation.answer(SOFTWARE_NOTICE, false);
        verify(service).answer(SOFTWARE_NOTICE.entries(), false);
    }

    @Test
    void aNewerNoticeReplacesTheOpenWindow() {
        setPending(SOFTWARE_NOTICE);
        presentation.askNext();

        setPending(TRADE_NOTICE, SOFTWARE_NOTICE);
        presentation.askNext();
        presentation.askNext();
        assertEquals(List.of(SOFTWARE_NOTICE), shownWindows);
        assertEquals(1, discardedWindows);

        closeWindow();
        assertEquals(List.of(SOFTWARE_NOTICE, TRADE_NOTICE), shownWindows);

        // Also if it lifts the notice of the window
        setPending(SOFTWARE_NOTICE);
        presentation.askNext();
        assertEquals(2, discardedWindows);
        closeWindow();
        assertEquals(List.of(SOFTWARE_NOTICE, TRADE_NOTICE, SOFTWARE_NOTICE), shownWindows);
    }

    @Test
    void noNoticeReplacesTheWindowWithTheChoices() {
        when(service.getBanListAccepted()).thenReturn(Optional.empty());
        presentation.askNext();

        setPending(SOFTWARE_NOTICE);
        presentation.askNext();
        assertEquals(List.of(EnumSet.of(BAN_LIST)), shownWindows);
        assertEquals(0, discardedWindows);
    }

    @Test
    void asksAboutAPostponedNoticeOnlyWhenItHasANewEntryOrTheUserOpensTheChoices() {
        setPending(SOFTWARE_NOTICE);
        presentation.askNext();

        presentation.onNoticePostponed(SOFTWARE_NOTICE);
        closeWindow();
        assertEquals(1, shownWindows.size());

        PendingNotice newerNotice = new PendingNotice(NoticeType.SOFTWARE, "newer", 3, SIGNER,
                List.of(TRADE_STOP, DAO_STOP));
        setPending(newerNotice);
        presentation.askNext();
        assertEquals(newerNotice, shownWindows.get(1));

        presentation.onNoticePostponed(newerNotice);
        closeWindow();
        assertEquals(2, shownWindows.size());

        presentation.showAllChoices();
        closeWindow();
        assertEquals(newerNotice, shownWindows.get(3));
        assertEquals(0, discardedWindows);
    }

    // The signers can add an entry again for another reason, see rule 4 of notice-decisions.md
    @Test
    void asksAgainAboutAPostponedEntryWhichTheSignersWithdrawAndAddAgain() {
        setPending(SOFTWARE_NOTICE);
        presentation.askNext();
        presentation.onNoticePostponed(SOFTWARE_NOTICE);
        closeWindow();

        setPending();
        presentation.askNext();
        PendingNotice withEntryAgain = new PendingNotice(NoticeType.SOFTWARE, "again", 3, SIGNER, List.of(TRADE_STOP));
        setPending(withEntryAgain);
        presentation.askNext();

        assertEquals(List.of(SOFTWARE_NOTICE, withEntryAgain), shownWindows);
    }

    // The user has answered every window which they were shown, so no question of theirs is open
    @Test
    void asksAgainAboutAPostponedEntryWhichWaitsAgainAfterItsAnswer() {
        setPending(SOFTWARE_NOTICE);
        presentation.askNext();
        presentation.onNoticePostponed(SOFTWARE_NOTICE);
        closeWindow();
        PendingNotice withOtherEntry = new PendingNotice(NoticeType.SOFTWARE, "other", 3, SIGNER,
                List.of(TRADE_STOP, DAO_STOP));
        setPending(withOtherEntry);
        presentation.askNext();

        presentation.answer(withOtherEntry, false);
        setPending();
        closeWindow();
        PendingNotice afterAnswer = new PendingNotice(NoticeType.SOFTWARE, "after", 4, SIGNER, List.of(TRADE_STOP));
        setPending(afterAnswer);
        presentation.askNext();

        assertEquals(List.of(SOFTWARE_NOTICE, withOtherEntry, afterAnswer), shownWindows);
    }

    // The user can postpone the newest notice and answer an older one
    @Test
    void aPostponedNoticeDoesNotHideAnOlderOne() {
        setPending(TRADE_NOTICE, SOFTWARE_NOTICE);
        presentation.askNext();

        presentation.onNoticePostponed(TRADE_NOTICE);
        closeWindow();
        assertEquals(List.of(TRADE_NOTICE, SOFTWARE_NOTICE), shownWindows);
    }

    @Test
    void asksLaterIfTooManyPopupsAreWaiting() {
        setPending(SOFTWARE_NOTICE);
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
        assertEquals(List.of(SOFTWARE_NOTICE), shownWindows);
    }

    private void setPending(PendingNotice... newestFirst) {
        when(service.getPendingNotices()).thenReturn(List.of(newestFirst));
    }

    private void closeWindow() {
        isWindowOpen = false;
        presentation.askNext();
    }
}
