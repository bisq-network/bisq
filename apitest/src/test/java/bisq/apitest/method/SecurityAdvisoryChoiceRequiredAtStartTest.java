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
 * The daemon refuses to start until its operator has chosen what it does when a security advisory
 * arrives, as nobody sees a question of a node without a user interface. It exits with a
 * config error before it starts Tor, the P2P network or the wallet.
 */
public class SecurityAdvisoryChoiceRequiredAtStartTest extends DockerMethodTest {
    private static final String API_PASSWORD = "--apiPassword=xyz";

    @Test
    public void testDaemonRefusesToStartWithoutSecurityAdvisoryChoice() {
        String output = RefusedDaemonStart.run("no-notice-choice", List.of(API_PASSWORD));

        assertTrue(output.contains("error: The 'onNotice' option must be set to pause, accept or reject."), output);
    }

    @Test
    public void testDaemonRefusesToStartWithUnknownSecurityAdvisoryChoice() {
        String output = RefusedDaemonStart.run("unknown-notice-choice", List.of(API_PASSWORD, "--onNotice=later"));

        assertTrue(output.contains("error: problem parsing option 'onNotice'"), output);
    }
}
