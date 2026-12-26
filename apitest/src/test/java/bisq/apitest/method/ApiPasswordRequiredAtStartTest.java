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

package bisq.apitest.method;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The daemon refuses to start without an api password: it exits with a config error
 * before it starts Tor, the P2P network or the wallet. Up to v1.10.11 it kept running,
 * and only the start of the gRPC server failed.
 */
public class ApiPasswordRequiredAtStartTest extends DockerMethodTest {
    private static final String CONFIG_ERROR =
            "error: The 'apiPassword' option must be set. The gRPC API does not start without a password.";

    @Test
    public void testDaemonRefusesToStartWithoutPassword() {
        assertRefusedAtStart("no-password", List.of());
    }

    @Test
    public void testDaemonRefusesToStartWithBlankPassword() {
        assertRefusedAtStart("blank-password", List.of("--apiPassword= "));
    }

    private static void assertRefusedAtStart(String label, List<String> extraArgs) {
        String output = RefusedDaemonStart.run(label, extraArgs);
        assertTrue(output.contains(CONFIG_ERROR), "missing config error (" + label + "): " + output);
    }
}
