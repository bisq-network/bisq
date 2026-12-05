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
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.core.app.misc;

import bisq.core.app.BisqExecutable;
import bisq.core.btc.model.AddressEntryList;
import bisq.core.btc.nodes.BtcNodes;
import bisq.core.btc.nodes.LocalBitcoinNode;
import bisq.core.btc.setup.RegTestHost;
import bisq.core.btc.setup.WalletsSetup;
import bisq.core.filter.DenyList;
import bisq.core.offer.OpenOfferManager;
import bisq.core.user.Preferences;

import bisq.network.Socks5ProxyProvider;
import bisq.network.p2p.P2PService;

import bisq.common.UserThread;
import bisq.common.app.AppModule;
import bisq.common.config.Config;

import com.google.inject.Injector;

import java.io.File;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExecutableForAppWithP2pTest {
    @Test
    void repeatedRequestDoesNotRepeatSubclassShutdownWork() {
        TestExecutable executable = new TestExecutable();
        AtomicInteger firstCompletionCount = new AtomicInteger();
        AtomicInteger repeatedCompletionCount = new AtomicInteger();

        executable.gracefulShutDown(firstCompletionCount::incrementAndGet);
        executable.gracefulShutDown(repeatedCompletionCount::incrementAndGet);

        assertEquals(1, executable.additionalShutDownCalls);
        assertEquals(BisqExecutable.EXIT_SUCCESS, executable.exitStatus);
        assertEquals(1, firstCompletionCount.get());
        assertEquals(1, repeatedCompletionCount.get());
    }

    @Test
    void laterFailureRequestDoesNotReplaceNormalExitStatus() {
        TestExecutable executable = new TestExecutable();

        executable.gracefulShutDown(() -> {
        });
        executable.requestFailureShutDown();

        assertEquals(BisqExecutable.EXIT_SUCCESS, executable.exitStatus);
        assertEquals(1, executable.additionalShutDownCalls);
    }

    @Test
    void failureRequestRetainsFailureExitStatus() {
        TestExecutable executable = new TestExecutable();

        executable.requestFailureShutDown();

        assertEquals(BisqExecutable.EXIT_FAILURE, executable.exitStatus);
        assertEquals(1, executable.additionalShutDownCalls);
    }

    @Test
    void failedP2PSetupShutsDownWithFailureExitStatus() {
        TestExecutable executable = new TestExecutable();
        AtomicInteger completionCount = new AtomicInteger();

        executable.onP2PSetupFailed();
        executable.gracefulShutDown(completionCount::incrementAndGet);

        assertEquals(BisqExecutable.EXIT_FAILURE, executable.exitStatus);
        assertEquals(1, executable.additionalShutDownCalls);
        assertEquals(1, completionCount.get());
    }

    @Test
    void laterNormalRequestDoesNotReplaceFailureExitStatus() {
        TestExecutable executable = new TestExecutable();
        AtomicInteger completionCount = new AtomicInteger();

        executable.requestFailureShutDown();
        executable.gracefulShutDown(completionCount::incrementAndGet);

        assertEquals(BisqExecutable.EXIT_FAILURE, executable.exitStatus);
        assertEquals(1, executable.additionalShutDownCalls);
        assertEquals(1, completionCount.get());
    }

    @Test
    void failingSubclassShutDownStillCompletesWithFailureExitStatus() {
        TestExecutable executable = new TestExecutable();
        executable.failAdditionalShutDown = true;
        AtomicInteger completionCount = new AtomicInteger();

        executable.gracefulShutDown(completionCount::incrementAndGet);

        assertEquals(BisqExecutable.EXIT_FAILURE, executable.exitStatus);
        assertEquals(1, executable.additionalShutDownCalls);
        assertEquals(1, completionCount.get());
    }

    // The wallet shutdown does not block the user thread anymore. The 5 sec. timeout must not end the process while
    // the wallets are still saved, it waits for the wallet shutdown, which has its own timeout.
    @Test
    void timeoutWaitsForTheWalletShutDownOnceItHasStarted() throws Exception {
        UserThread.resetForTests();
        WalletsSetup walletsSetup = new WalletsSetup(RegTestHost.NONE, mock(AddressEntryList.class),
                mock(Preferences.class), mock(Socks5ProxyProvider.class), new Config(), mock(DenyList.class),
                mock(LocalBitcoinNode.class), mock(BtcNodes.class), "Bisq", new File("."), false, 9, "ALL") {
            @Override
            public void shutDown() {
                // Stands in for a WalletConfig which is still saving the wallets
            }
        };
        OpenOfferManager openOfferManager = mock(OpenOfferManager.class);
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(0)).run();
            return null;
        }).when(openOfferManager).shutDown(any());
        P2PService p2PService = mock(P2PService.class);
        // The wallet shutdown starts late, as the P2P shutdown takes time. The 5 sec. timer fires while it is running.
        doAnswer(invocation -> UserThread.runAfter(invocation.getArgument(0), 3))
                .when(p2PService).shutDown(any());
        Injector injector = mock(Injector.class);
        when(injector.getInstance(any(Class.class))).thenAnswer(invocation -> {
            Class<?> type = invocation.getArgument(0);
            if (type == WalletsSetup.class) {
                return walletsSetup;
            } else if (type == OpenOfferManager.class) {
                return openOfferManager;
            } else if (type == P2PService.class) {
                return p2PService;
            }
            return mock(type);
        });
        TestExecutable executable = new TestExecutable();
        executable.setUp(injector, mock(AppModule.class));

        executable.gracefulShutDown(() -> {
        });

        assertFalse(executable.exited.await(6, TimeUnit.SECONDS),
                "the process must not exit while the wallet shutdown is running");

        walletsSetup.shutDownComplete.set(true);

        assertTrue(executable.exited.await(2, TimeUnit.SECONDS),
                "the process must exit after the wallet shutdown completed");
        UserThread.resetForTests();
    }

    private static final class TestExecutable extends ExecutableForAppWithP2p {
        private final CountDownLatch exited = new CountDownLatch(1);
        private int additionalShutDownCalls;
        private Integer exitStatus;
        private boolean failAdditionalShutDown;

        private TestExecutable() {
            super("test", "test", "test", "test");
        }

        @Override
        protected void shutDownAdditionalServices() {
            additionalShutDownCalls++;
            if (failAdditionalShutDown) {
                throw new IllegalStateException("test");
            }
        }

        // We must not call the base implementation as it would terminate the JVM. We keep the notification of
        // the completion handlers, which the base implementation does before it schedules the exit.
        @Override
        protected void completeShutDown(int status, long delay, TimeUnit timeUnit) {
            assertNull(exitStatus);
            exitStatus = status;
            exited.countDown();
            notifyGracefulShutDownComplete();
        }

        private void setUp(Injector injector, AppModule module) {
            this.injector = injector;
            this.module = module;
        }

        private void requestFailureShutDown() {
            shutDown();
        }
    }
}
