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

package bisq.cli;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class GrpcClientTest {
    @Test
    public void closeShutsDownTheGrpcChannel() {
        var client = new GrpcClient("localhost", 1, "password");
        assertFalse(client.isShutdown());
        client.close();
        assertTrue(client.isShutdown());
        client.close();
    }

    @Test
    public void closeDeregistersTheShutdownHook() {
        var hooks = new RecordingShutdownHooks();
        var client = clientWith(hooks);

        assertEquals(1, hooks.added.size());
        Thread hook = hooks.added.get(0);

        client.close();

        assertEquals(List.of(hook), hooks.removed);
        assertFalse(hooks.isRegistered(hook));
        assertTrue(client.isShutdown());
    }

    @Test
    public void closeTwiceDeregistersTheShutdownHookOnlyOnce() {
        var hooks = new RecordingShutdownHooks();
        var client = clientWith(hooks);

        client.close();
        client.close();

        assertEquals(1, hooks.removed.size());
        assertEquals(1, hooks.removeCalls);
    }

    @Test
    public void closeDuringJvmShutdownDoesNotThrow() {
        var hooks = new RecordingShutdownHooks();
        hooks.shutdownInProgress = true;
        var client = clientWith(hooks);

        client.close();
        client.close();

        assertTrue(hooks.removed.isEmpty());
        assertTrue(client.isShutdown());
    }

    @Test
    public void hookStaysRegisteredWhenClientIsNotClosed() {
        var hooks = new RecordingShutdownHooks();
        clientWith(hooks);

        assertEquals(1, hooks.added.size());
        assertTrue(hooks.removed.isEmpty());
        assertTrue(hooks.isRegistered(hooks.added.get(0)));
    }

    private static GrpcClient clientWith(RecordingShutdownHooks hooks) {
        return new GrpcClient(new GrpcStubs("localhost", 1, "password",
                hooks::add, hooks::remove));
    }

    private static final class RecordingShutdownHooks {
        private final List<Thread> added = new ArrayList<>();
        private final List<Thread> removed = new ArrayList<>();
        private boolean shutdownInProgress;
        private int removeCalls;

        private void add(Thread hook) {
            added.add(hook);
        }

        private boolean remove(Thread hook) {
            removeCalls++;
            if (shutdownInProgress) {
                throw new IllegalStateException("Shutdown in progress");
            }
            removed.add(hook);
            return added.remove(hook);
        }

        private boolean isRegistered(Thread hook) {
            return added.contains(hook);
        }
    }
}
