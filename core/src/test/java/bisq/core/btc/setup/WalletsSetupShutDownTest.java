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

package bisq.core.btc.setup;

import bisq.core.btc.model.AddressEntryList;
import bisq.core.btc.nodes.BtcNodes;
import bisq.core.btc.nodes.LocalBitcoinNode;
import bisq.core.filter.DenyList;
import bisq.core.user.Preferences;

import bisq.network.Socks5ProxyProvider;

import bisq.common.Timer;
import bisq.common.UserThread;
import bisq.common.config.Config;

import org.bitcoinj.params.RegTestParams;

import com.google.common.util.concurrent.Service;

import java.nio.file.Path;

import java.time.Duration;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// WalletsSetup.shutDown must not block the user thread while the WalletConfig service stops. The user thread also
// runs the shutdown timers of our callers, e.g. the 5 sec. timeout in ExecutableForAppWithP2p.
class WalletsSetupShutDownTest {
    private static final long MAX_CALLER_BLOCK_MILLIS = 1000;
    // Well below SHUT_DOWN_TIMEOUT_SEC, so that the timeout timer cannot be what completes shutDownComplete.
    private static final long MAX_COMPLETE_AFTER_RELEASE_MILLIS = 1000;

    @TempDir
    Path tempDir;

    private WalletsSetup walletsSetup;
    private final CountDownLatch releaseWalletConfig = new CountDownLatch(1);

    @BeforeEach
    void setUp() {
        // Other tests replace the user thread executor and the timer class, we need the defaults here.
        UserThread.resetForTests();
        walletsSetup = new WalletsSetup(RegTestHost.NONE, mock(AddressEntryList.class), mock(Preferences.class),
                mock(Socks5ProxyProvider.class), new Config("--appDataDir=" + tempDir), mock(DenyList.class),
                mock(LocalBitcoinNode.class), mock(BtcNodes.class), "Bisq", tempDir.toFile(), false, 9, "ALL");
    }

    @AfterEach
    void tearDown() {
        releaseWalletConfig.countDown();
        UserThread.resetForTests();
    }

    @Test
    void doesNotBlockTheCallerWhileTheWalletConfigStops() throws Exception {
        WalletConfig walletConfig = startedWalletConfig(this::awaitRelease);
        walletsSetup.walletConfig = walletConfig;
        CountDownLatch shutDownComplete = shutDownCompleteLatch();

        long start = System.currentTimeMillis();
        walletsSetup.shutDown();
        long duration = System.currentTimeMillis() - start;

        assertTrue(duration < MAX_CALLER_BLOCK_MILLIS, "shutDown blocked the caller for " + duration + " ms");
        assertEquals(1, shutDownComplete.getCount(), "shutDownComplete must wait for the WalletConfig");

        releaseWalletConfig.countDown();

        assertTrue(shutDownComplete.await(MAX_COMPLETE_AFTER_RELEASE_MILLIS, TimeUnit.MILLISECONDS),
                "shutDownComplete must be set by the service listener, not by the timeout");
        assertEquals(Service.State.TERMINATED, walletConfig.state());
    }

    @Test
    void completesOnTimeoutIfTheWalletConfigDoesNotStop() throws Exception {
        walletsSetup.walletConfig = startedWalletConfig(this::awaitRelease);
        CountDownLatch shutDownComplete = shutDownCompleteLatch();

        walletsSetup.shutDown();

        // We never release the WalletConfig here, so only the timeout can set shutDownComplete.
        assertTrue(shutDownComplete.await(WalletsSetup.SHUT_DOWN_TIMEOUT_SEC + 2, TimeUnit.SECONDS),
                "shutDownComplete must be set after the timeout");
    }

    @Test
    void completesIfTheWalletConfigFails() throws Exception {
        WalletConfig walletConfig = startedWalletConfig(() -> {
            throw new IllegalStateException("shutDown failed");
        });
        walletsSetup.walletConfig = walletConfig;
        CountDownLatch shutDownComplete = shutDownCompleteLatch();

        walletsSetup.shutDown();

        assertTrue(shutDownComplete.await(MAX_COMPLETE_AFTER_RELEASE_MILLIS, TimeUnit.MILLISECONDS),
                "shutDownComplete must be set by the failed callback, not by the timeout");
        assertEquals(Service.State.FAILED, walletConfig.state());
    }

    @Test
    void completesIfTheWalletConfigWasAlreadyStopped() {
        WalletConfig walletConfig = startedWalletConfig(() -> {
        });
        walletConfig.stopAsync().awaitTerminated();
        walletsSetup.walletConfig = walletConfig;

        walletsSetup.shutDown();

        assertTrue(walletsSetup.shutDownComplete.get(), "shutDownComplete must be set without a state transition");
    }

    @Test
    void completesIfTheTimerCannotBeCreated() {
        WalletConfig walletConfig = startedWalletConfig(this::awaitRelease);
        walletsSetup.walletConfig = walletConfig;
        UserThread.setTimerClass(BrokenTimer.class);

        assertDoesNotThrow(() -> walletsSetup.shutDown());

        assertTrue(walletsSetup.shutDownComplete.get(), "shutDownComplete must be set after an error");
        assertEquals(Service.State.STOPPING, walletConfig.state(), "the wallet config must be stopped anyway");
    }

    // A listener which is added after the service reached a terminal state is not called, so shutDown has to look at
    // the state again. Here the listener is dropped, which is that case.
    @Test
    void completesIfTheStateChangedBeforeTheListenerWasAdded() throws Exception {
        WalletConfig walletConfig = mock(WalletConfig.class);
        // RUNNING when shutDown looks first, TERMINATED when it looks again. The mock does not call listeners.
        when(walletConfig.state()).thenReturn(Service.State.RUNNING, Service.State.TERMINATED);
        walletsSetup.walletConfig = walletConfig;
        CountDownLatch shutDownComplete = shutDownCompleteLatch();

        walletsSetup.shutDown();

        assertTrue(shutDownComplete.await(MAX_COMPLETE_AFTER_RELEASE_MILLIS, TimeUnit.MILLISECONDS),
                "shutDownComplete must be set without the listener, not by the timeout");
    }

    @Test
    void gettersDoNotThrowWhileTheWalletConfigStops() throws Exception {
        walletsSetup.walletConfig = startedWalletConfig(this::awaitRelease);
        walletsSetup.shutDown();
        assertEquals(Service.State.STOPPING, walletsSetup.walletConfig.state());

        assertNull(assertDoesNotThrow(() -> walletsSetup.getPeerGroup()));
        assertNull(assertDoesNotThrow(() -> walletsSetup.getBtcWallet()));
        assertNull(assertDoesNotThrow(() -> walletsSetup.getBsqWallet()));
    }

    @Test
    void gettersDoNotThrowWithoutWalletConfig() {
        assertNull(walletsSetup.getPeerGroup());
        assertNull(walletsSetup.getBtcWallet());
        assertNull(walletsSetup.getBsqWallet());
    }

    // OpenOfferManager, DisputeManager, GUIUtil and others call these on the user thread, which keeps running while
    // the WalletConfig stops.
    @Test
    void chainAndBroadcastChecksDoNotThrowWhileTheWalletConfigStops() {
        walletsSetup.walletConfig = startedWalletConfig(this::awaitRelease);
        walletsSetup.shutDown();
        assertEquals(Service.State.STOPPING, walletsSetup.walletConfig.state());

        assertFalse(assertDoesNotThrow(() -> walletsSetup.isChainHeightSyncedWithinTolerance()));
        assertFalse(assertDoesNotThrow(() -> walletsSetup.hasSufficientPeersForBroadcast()),
                "a stopping wallet config cannot broadcast");
    }

    // The failed listener of the WalletConfig sets walletConfig to null.
    @Test
    void chainAndBroadcastChecksDoNotThrowWithoutWalletConfig() {
        assertFalse(assertDoesNotThrow(() -> walletsSetup.isChainHeightSyncedWithinTolerance()));
        assertFalse(assertDoesNotThrow(() -> walletsSetup.hasSufficientPeersForBroadcast()));
        assertDoesNotThrow(() -> walletsSetup.getMinBroadcastConnections());
    }

    @Test
    void completesIfThereIsNoWalletConfig() {
        walletsSetup.shutDown();

        assertTrue(walletsSetup.shutDownComplete.get(), "shutDownComplete must be set");
    }

    // The WalletConfig shutDown runs on the service thread, the shutDown action stands in for stopping the PeerGroup,
    // saving the wallets and closing the SPV file.
    private WalletConfig startedWalletConfig(Runnable shutDownAction) {
        WalletConfig walletConfig = new WalletConfig(RegTestParams.get(), tempDir.toFile(), "bisq") {
            @Override
            protected void startUp() {
            }

            @Override
            protected void shutDown() {
                shutDownAction.run();
            }
        };
        walletConfig.startAsync().awaitRunning();
        return walletConfig;
    }

    // The listener runs on the thread which sets the property, so the latch also publishes that write to the test.
    private CountDownLatch shutDownCompleteLatch() {
        CountDownLatch latch = new CountDownLatch(1);
        walletsSetup.shutDownComplete.addListener((ov, o, n) -> {
            if (n) {
                latch.countDown();
            }
        });
        return latch;
    }

    public static class BrokenTimer implements Timer {
        public BrokenTimer() {
            throw new IllegalStateException("no timer");
        }

        @Override
        public Timer runLater(Duration delay, Runnable action) {
            return this;
        }

        @Override
        public Timer runPeriodically(Duration interval, Runnable runnable) {
            return this;
        }

        @Override
        public void stop() {
        }
    }

    private void awaitRelease() {
        try {
            releaseWalletConfig.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
