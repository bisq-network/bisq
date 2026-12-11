package bisq.core.app;

import bisq.core.account.sign.SignedWitnessStorageService;
import bisq.core.account.witness.AccountAgeWitnessService;
import bisq.core.alert.Alert;
import bisq.core.alert.AlertManager;
import bisq.core.alert.PrivateNotificationManager;
import bisq.core.btc.nodes.LocalBitcoinNode;
import bisq.core.btc.setup.WalletsSetup;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.WalletsManager;
import bisq.core.dao.state.unconfirmed.UnconfirmedBsqChangeOutputListService;
import bisq.core.offer.OpenOfferManager;
import bisq.core.support.dispute.arbitration.ArbitrationManager;
import bisq.core.support.dispute.mediation.MediationManager;
import bisq.core.support.dispute.refund.RefundManager;
import bisq.core.testutil.ManualTimer;
import bisq.core.trade.TradeManager;
import bisq.core.user.Preferences;
import bisq.core.user.User;
import bisq.core.util.coin.CoinFormatter;

import bisq.network.Socks5ProxyProvider;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.storage.HashMapChangedListener;
import bisq.network.p2p.storage.P2PDataStorage;
import bisq.network.p2p.storage.payload.ProtectedStorageEntry;

import bisq.common.FrameRateTimer;
import bisq.common.UserThread;
import bisq.common.app.DevEnv;
import bisq.common.config.Config;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.Sig;

import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class BisqSetupTest {

    @Test
    void doesNotTreatUpgradeFrom1922AsDowngrade() {
        assertFalse(BisqSetup.hasDowngraded("1.9.22"));
    }

    @Test
    void showsUpdatePopupOnlyOncePerSessionPerVersion() {
        Preferences preferences = mock(Preferences.class);
        when(preferences.showAgain(anyString())).thenReturn(true);
        BisqSetup bisqSetup = createBisqSetup(preferences);
        AtomicInteger popupCount = new AtomicInteger();
        bisqSetup.setDisplayUpdateHandler((alert, key) -> popupCount.incrementAndGet());

        Alert alert = new Alert("New version available", true, false, "99.99.98");

        // The first automatic delivery shows the popup
        bisqSetup.displayAlertIfPresent(alert, false);
        assertEquals(1, popupCount.get());

        // A re-delivery of an equal alert does not show it again
        bisqSetup.displayAlertIfPresent(new Alert("New version available", true, false, "99.99.98"), false);
        assertEquals(1, popupCount.get());

        // A re-published alert for the same version does not show it again
        bisqSetup.displayAlertIfPresent(new Alert("Reworded message", true, false, "99.99.98"), false);
        assertEquals(1, popupCount.get());

        // An explicit request via the footer link always shows it
        bisqSetup.displayAlertIfPresent(alert, true);
        assertEquals(2, popupCount.get());

        // An alert for a newer version shows again
        bisqSetup.displayAlertIfPresent(new Alert("Newer version available", true, false, "99.99.99"), false);
        assertEquals(3, popupCount.get());
    }

    @Test
    void footerLinkShowsPopupDespiteDontShowAgainPreference() {
        Preferences preferences = mock(Preferences.class);
        when(preferences.showAgain(anyString())).thenReturn(false);
        BisqSetup bisqSetup = createBisqSetup(preferences);
        AtomicInteger popupCount = new AtomicInteger();
        bisqSetup.setDisplayUpdateHandler((alert, key) -> popupCount.incrementAndGet());

        Alert alert = new Alert("New version available", true, false, "99.99.98");

        // An automatic delivery respects the dont-show-again preference
        bisqSetup.displayAlertIfPresent(alert, false);
        assertEquals(0, popupCount.get());

        // The footer link bypasses the stored preference
        bisqSetup.displayAlertIfPresent(alert, true);
        assertEquals(1, popupCount.get());
    }

    // The lifetime of the shown update alert ends and the alert manager shows no alert
    @Test
    void footerLinkEndsWithTheShownUpdateAlert() {
        Preferences preferences = mock(Preferences.class);
        when(preferences.showAgain(anyString())).thenReturn(true);
        ObjectProperty<Alert> shownAlert = new SimpleObjectProperty<>();
        BisqSetup bisqSetup = createBisqSetup(preferences, mock(User.class), shownAlert);
        AtomicInteger popupCount = new AtomicInteger();
        bisqSetup.setDisplayUpdateHandler((alert, key) -> popupCount.incrementAndGet());

        shownAlert.set(new Alert("New version available", true, false, "99.99.98"));
        assertEquals(1, popupCount.get());
        assertTrue(bisqSetup.getNewVersionAvailableProperty().get());
        bisqSetup.displayShownUpdateAlert();
        assertEquals(2, popupCount.get());

        shownAlert.set(null);

        assertFalse(bisqSetup.getNewVersionAvailableProperty().get());
        bisqSetup.displayShownUpdateAlert();
        assertEquals(2, popupCount.get(), "the ended update alert is not shown again");
    }

    // A received update alert reaches the end of its signed lifetime in the alert manager
    @Test
    void footerLinkEndsWithTheSignedLifetimeOfTheUpdateAlert() {
        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        try {
            AtomicLong now = new AtomicLong(1_800_000_000_000L);
            Clock clock = clockOf(now);
            Alert updateAlert = new Alert("New version available", true, false, "99.99.98");
            KeyRing publisherKeyRing = mock(KeyRing.class);
            when(publisherKeyRing.getSignatureKeyPair()).thenReturn(Sig.generateKeyPair());
            AlertManager publisher = new AlertManager(mock(P2PService.class), publisherKeyRing, mock(User.class), clock,
                    false, true);
            assertTrue(publisher.addAlertMessageIfKeyIsValid(updateAlert, DevEnv.getDEV_PRIVILEGE_PRIV_KEY()));
            P2PService p2PService = mock(P2PService.class);
            AlertManager alertManager = new AlertManager(p2PService, mock(KeyRing.class), mock(User.class), clock,
                    false, true);
            ArgumentCaptor<HashMapChangedListener> listener = ArgumentCaptor.forClass(HashMapChangedListener.class);
            verify(p2PService).addHashSetChangedListener(listener.capture());
            Preferences preferences = mock(Preferences.class);
            when(preferences.showAgain(anyString())).thenReturn(true);
            BisqSetup bisqSetup = createBisqSetup(preferences, mock(User.class), alertManager);
            AtomicInteger popupCount = new AtomicInteger();
            bisqSetup.setDisplayUpdateHandler((alert, key) -> popupCount.incrementAndGet());
            ProtectedStorageEntry entry = mock(ProtectedStorageEntry.class);
            when(entry.getProtectedStoragePayload()).thenReturn(updateAlert);
            listener.getValue().onAdded(List.of(entry));
            assertEquals(1, popupCount.get());
            assertTrue(bisqSetup.getNewVersionAvailableProperty().get());

            now.addAndGet(Alert.TTL + 1);
            ManualTimer.firePendingTimers();

            assertFalse(bisqSetup.getNewVersionAvailableProperty().get());
            bisqSetup.displayShownUpdateAlert();
            assertEquals(1, popupCount.get(), "the ended update alert is not shown again");
        } finally {
            UserThread.setTimerClass(FrameRateTimer.class);
            ManualTimer.clear();
        }
    }

    @Test
    void footerLinkEndsWhenANormalAlertReplacesTheUpdateAlert() {
        Preferences preferences = mock(Preferences.class);
        when(preferences.showAgain(anyString())).thenReturn(true);
        ObjectProperty<Alert> shownAlert = new SimpleObjectProperty<>();
        BisqSetup bisqSetup = createBisqSetup(preferences, mock(User.class), shownAlert);
        AtomicInteger updatePopupCount = new AtomicInteger();
        bisqSetup.setDisplayUpdateHandler((alert, key) -> updatePopupCount.incrementAndGet());
        AtomicInteger alertPopupCount = new AtomicInteger();
        bisqSetup.setDisplayAlertHandler(alert -> alertPopupCount.incrementAndGet());
        shownAlert.set(new Alert("New version available", true, false, "99.99.98"));

        shownAlert.set(new Alert("Notice", false, false, ""));

        assertEquals(1, alertPopupCount.get());
        assertFalse(bisqSetup.getNewVersionAvailableProperty().get());
        bisqSetup.displayShownUpdateAlert();
        assertEquals(1, updatePopupCount.get());
        assertEquals(1, alertPopupCount.get(), "the footer link does not show a normal alert");
    }

    @Test
    void ineligibleUpdatesDoNotOpenEitherPopup() {
        BisqSetup bisqSetup = createBisqSetup(mock(Preferences.class));
        bisqSetup.setDisplayAlertHandler(alert -> fail("An update reached the normal alert handler"));
        bisqSetup.setDisplayUpdateHandler((alert, key) -> fail("An ineligible update reached the download handler"));

        bisqSetup.displayAlertIfPresent(new Alert("Older release", true, false, "0.0.1"), true);
        assertFalse(bisqSetup.getNewVersionAvailableProperty().get());
        bisqSetup.displayAlertIfPresent(new Alert("Pre-release", false, true, "99.99.99"), true);
        assertFalse(bisqSetup.getNewVersionAvailableProperty().get());
    }

    // A normal alert which the user closed is not shown again when it is shown after an update alert
    @Test
    void updateAlertDoesNotReplaceTheClosedNormalAlert() {
        Preferences preferences = mock(Preferences.class);
        when(preferences.showAgain(anyString())).thenReturn(true);
        User user = mock(User.class);
        AtomicReference<Alert> displayedAlert = new AtomicReference<>();
        doAnswer(invocation -> {
            displayedAlert.set(invocation.getArgument(0));
            return null;
        }).when(user).setDisplayedAlert(any());
        when(user.getDisplayedAlert()).thenAnswer(invocation -> displayedAlert.get());
        ObjectProperty<Alert> shownAlert = new SimpleObjectProperty<>();
        BisqSetup bisqSetup = createBisqSetup(preferences, user, shownAlert);
        bisqSetup.setDisplayUpdateHandler((alert, key) -> {
        });
        AtomicInteger alertPopupCount = new AtomicInteger();
        // As the desktop does when the user closes the window
        bisqSetup.setDisplayAlertHandler(alert -> {
            alertPopupCount.incrementAndGet();
            user.setDisplayedAlert(alert);
        });
        Alert normalAlert = new Alert("Notice", false, false, "");
        shownAlert.set(normalAlert);
        shownAlert.set(new Alert("New version available", true, false, "99.99.98"));

        shownAlert.set(normalAlert);

        assertEquals(1, alertPopupCount.get());
    }

    // A local node that the wallet cannot use is replaced by other Bitcoin nodes only after the user agreed
    @Test
    void asksBeforeContinuingWithoutAnUnusableLocalNode() {
        LocalBitcoinNode localBitcoinNode = mock(LocalBitcoinNode.class);
        when(localBitcoinNode.getUnusableReason()).thenReturn(Optional.of("bloom filters are not enabled"));
        BisqSetup bisqSetup = createBisqSetup(mock(Preferences.class), localBitcoinNode);
        AtomicReference<String> askedReason = new AtomicReference<>();
        AtomicReference<Runnable> continueWithoutLocalNode = new AtomicReference<>();
        bisqSetup.setLocalBitcoinNodeUnusableHandler((reason, continueHandler) -> {
            askedReason.set(reason);
            continueWithoutLocalNode.set(continueHandler);
        });
        AtomicInteger nextStepCount = new AtomicInteger();

        bisqSetup.maybeAskToContinueWithoutLocalBitcoinNode(nextStepCount::incrementAndGet);

        assertEquals("bloom filters are not enabled", askedReason.get());
        assertEquals(0, nextStepCount.get(), "the wallet does not start before the user agreed");
        continueWithoutLocalNode.get().run();
        assertEquals(1, nextStepCount.get());
    }

    @Test
    void doesNotContinueWithoutAnUnusableLocalNodeWhenNobodyCanBeAsked() {
        LocalBitcoinNode localBitcoinNode = mock(LocalBitcoinNode.class);
        when(localBitcoinNode.getUnusableReason()).thenReturn(Optional.of("bloom filters are not enabled"));
        BisqSetup bisqSetup = createBisqSetup(mock(Preferences.class), localBitcoinNode);
        AtomicInteger nextStepCount = new AtomicInteger();

        bisqSetup.maybeAskToContinueWithoutLocalBitcoinNode(nextStepCount::incrementAndGet);

        assertEquals(0, nextStepCount.get());
    }

    // Positive control: without an unusable local node the setup continues at once
    @Test
    void continuesAtOnceWithoutAnUnusableLocalNode() {
        LocalBitcoinNode localBitcoinNode = mock(LocalBitcoinNode.class);
        when(localBitcoinNode.getUnusableReason()).thenReturn(Optional.empty());
        BisqSetup bisqSetup = createBisqSetup(mock(Preferences.class), localBitcoinNode);
        bisqSetup.setLocalBitcoinNodeUnusableHandler((reason, continueHandler) -> fail("nothing to ask"));
        AtomicInteger nextStepCount = new AtomicInteger();

        bisqSetup.maybeAskToContinueWithoutLocalBitcoinNode(nextStepCount::incrementAndGet);

        assertEquals(1, nextStepCount.get());
    }

    // The question comes after the resources are read and before the P2P network and the wallet start
    @Test
    void asksBeforeTheP2pNetworkAndTheWalletStart() {
        LocalBitcoinNode localBitcoinNode = mock(LocalBitcoinNode.class);
        when(localBitcoinNode.getUnusableReason()).thenReturn(Optional.of("bloom filters are not enabled"));
        // A real Config, as the start of the wallet reads its data directory
        Config config = new Config();
        P2PService p2PService = mock(P2PService.class);
        P2PDataStorage p2PDataStorage = mock(P2PDataStorage.class);
        when(p2PService.getP2PDataStorage()).thenReturn(p2PDataStorage);
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(1)).run();
            return null;
        }).when(p2PDataStorage).readFromResources(anyString(), any());
        P2PNetworkSetup p2PNetworkSetup = mock(P2PNetworkSetup.class);
        when(p2PNetworkSetup.init(any(), any())).thenReturn(new SimpleBooleanProperty(false));
        BisqSetup bisqSetup = createBisqSetup(mock(Preferences.class), localBitcoinNode, config, p2PService,
                p2PNetworkSetup);
        AtomicReference<Runnable> continueWithoutLocalNode = new AtomicReference<>();
        bisqSetup.setLocalBitcoinNodeUnusableHandler((reason, continueHandler) ->
                continueWithoutLocalNode.set(continueHandler));
        BisqSetup.BisqSetupListener listener = mock(BisqSetup.BisqSetupListener.class);
        bisqSetup.addBisqSetupListener(listener);
        UserThread.setTimerClass(ManualTimer.class);
        try {
            bisqSetup.step2();

            verify(p2PDataStorage).readFromResources(anyString(), any());
            verify(listener, never()).onInitP2pNetwork();
            verify(listener, never()).onInitWallet();

            continueWithoutLocalNode.get().run();

            verify(listener).onInitP2pNetwork();
            verify(listener).onInitWallet();
        } finally {
            UserThread.setTimerClass(FrameRateTimer.class);
            ManualTimer.clear();
        }
    }

    // Without the option a start with terms not yet accepted waits for the user
    @Test
    void asksForTheTermsBeforeTheNextStep() {
        Preferences preferences = mock(Preferences.class);
        BisqSetup bisqSetup = createBisqSetup(preferences);
        AtomicReference<Runnable> acceptTerms = new AtomicReference<>();
        bisqSetup.setDisplayTacHandler(acceptTerms::set);
        AtomicInteger nextStepCount = new AtomicInteger();

        bisqSetup.maybeShowTac(nextStepCount::incrementAndGet);

        assertEquals(0, nextStepCount.get(), "the setup does not continue before the user accepted the terms");
        acceptTerms.get().run();
        assertEquals(1, nextStepCount.get());
        verify(preferences).setTacAcceptedV1_10_1(true);
    }

    // The option is the acceptance of the user: the setup stores it and continues without asking
    @Test
    void acceptsAndStoresTheTermsWithTheOption() {
        Preferences preferences = mock(Preferences.class);
        Config config = new Config("--" + Config.ACCEPT_TERMS + "=true");
        BisqSetup bisqSetup = createBisqSetup(preferences, mock(LocalBitcoinNode.class), config,
                mock(P2PService.class), mock(P2PNetworkSetup.class));
        bisqSetup.setDisplayTacHandler(acceptedHandler -> fail("the terms window is not shown"));
        AtomicInteger nextStepCount = new AtomicInteger();

        bisqSetup.maybeShowTac(nextStepCount::incrementAndGet);

        assertEquals(1, nextStepCount.get());
        verify(preferences).setTacAcceptedV1_10_1(true);
    }

    @Test
    void continuesAtOnceWhenTheTermsWereAccepted() {
        Preferences preferences = mock(Preferences.class);
        when(preferences.isTacAcceptedV1_10_1()).thenReturn(true);
        BisqSetup bisqSetup = createBisqSetup(preferences);
        bisqSetup.setDisplayTacHandler(acceptedHandler -> fail("the terms window is not shown"));
        AtomicInteger nextStepCount = new AtomicInteger();

        bisqSetup.maybeShowTac(nextStepCount::incrementAndGet);

        assertEquals(1, nextStepCount.get());
        verify(preferences, never()).setTacAcceptedV1_10_1(anyBoolean());
    }

    private static BisqSetup createBisqSetup(Preferences preferences) {
        return createBisqSetup(preferences, mock(LocalBitcoinNode.class));
    }

    private static BisqSetup createBisqSetup(Preferences preferences, LocalBitcoinNode localBitcoinNode) {
        return createBisqSetup(preferences, localBitcoinNode, mock(Config.class), mock(P2PService.class),
                mock(P2PNetworkSetup.class));
    }

    private static BisqSetup createBisqSetup(Preferences preferences,
                                             LocalBitcoinNode localBitcoinNode,
                                             Config config,
                                             P2PService p2PService,
                                             P2PNetworkSetup p2PNetworkSetup) {
        return createBisqSetup(preferences, localBitcoinNode, config, p2PService, p2PNetworkSetup, mock(User.class),
                mock(AlertManager.class));
    }

    // An alert manager which shows the alerts of the property
    private static BisqSetup createBisqSetup(Preferences preferences, User user, ObjectProperty<Alert> shownAlert) {
        AlertManager alertManager = mock(AlertManager.class);
        when(alertManager.alertMessageProperty()).thenReturn(shownAlert);
        return createBisqSetup(preferences, user, alertManager);
    }

    // Shows the alerts of the alert manager as the setup does once the domain services are initialized
    private static BisqSetup createBisqSetup(Preferences preferences, User user, AlertManager alertManager) {
        BisqSetup bisqSetup = createBisqSetup(preferences, mock(LocalBitcoinNode.class), mock(Config.class),
                mock(P2PService.class), mock(P2PNetworkSetup.class), user, alertManager);
        alertManager.alertMessageProperty().addListener((observable, oldValue, newValue) ->
                bisqSetup.displayAlertIfPresent(newValue, false));
        return bisqSetup;
    }

    private static Clock clockOf(AtomicLong millis) {
        return new Clock() {
            @Override
            public long millis() {
                return millis.get();
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochMilli(millis.get());
            }

            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }
        };
    }

    private static BisqSetup createBisqSetup(Preferences preferences,
                                             LocalBitcoinNode localBitcoinNode,
                                             Config config,
                                             P2PService p2PService,
                                             P2PNetworkSetup p2PNetworkSetup,
                                             User user,
                                             AlertManager alertManager) {
        return new BisqSetup(
                mock(DomainInitialisation.class),
                p2PNetworkSetup,
                mock(WalletAppSetup.class),
                mock(WalletsManager.class),
                mock(WalletsSetup.class),
                mock(BtcWalletService.class),
                p2PService,
                mock(PrivateNotificationManager.class),
                mock(SignedWitnessStorageService.class),
                mock(TradeManager.class),
                mock(OpenOfferManager.class),
                preferences,
                user,
                alertManager,
                mock(UnconfirmedBsqChangeOutputListService.class),
                config,
                mock(AccountAgeWitnessService.class),
                mock(CoinFormatter.class),
                localBitcoinNode,
                mock(AppStartupState.class),
                mock(Socks5ProxyProvider.class),
                mock(MediationManager.class),
                mock(RefundManager.class),
                mock(ArbitrationManager.class));
    }
}
