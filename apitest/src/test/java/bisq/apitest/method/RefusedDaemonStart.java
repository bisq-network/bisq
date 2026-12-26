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

import bisq.apitest.dao.DaoTestUtils;

import java.time.Duration;

import java.util.ArrayList;
import java.util.List;

import lombok.extern.slf4j.Slf4j;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Runs the daemon binary of Alice in a throw-away container without network and without
 * the stack's entrypoint, which itself sets the options a start requires. The container
 * has the image and the read-only volumes of Alice, so it runs her binary also where the
 * stack mounts it over the image. A daemon that starts anyway does not exit, so the run
 * has a time limit and the container is removed in any case.
 */
@Slf4j
final class RefusedDaemonStart {
    private static final Duration EXIT_TIMEOUT = Duration.ofSeconds(90);

    private RefusedDaemonStart() {
    }

    /**
     * @return what the daemon printed before it exited with a failure
     */
    static String run(String label, List<String> extraArgs) {
        String alice = System.getProperty("aliceContainer", "alice");
        String alicesImage = DaoTestUtils.runDocker(List.of("inspect", "--format", "{{.Config.Image}}", alice)).trim();
        String container = "apitest-" + label + "-" + System.nanoTime();
        List<String> args = new ArrayList<>(List.of("run", "--name", container, "--network", "none",
                "--volumes-from", alice + ":ro",
                "--entrypoint", "/bisq/daemon/bin/daemon", alicesImage,
                "--baseCurrencyNetwork=BTC_REGTEST",
                "--appName=bisq-BTC_REGTEST_" + label,
                "--appDataDir=/tmp/" + label));
        args.addAll(extraArgs);
        try {
            IllegalStateException exception = assertTimeoutPreemptively(EXIT_TIMEOUT,
                    () -> assertThrows(IllegalStateException.class, () -> DaoTestUtils.runDocker(args)),
                    "daemon (" + label + ") did not exit");
            return exception.getMessage();
        } finally {
            try {
                DaoTestUtils.runDocker(List.of("rm", "--force", container));
            } catch (IllegalStateException ex) {
                log.warn("Could not remove container {}", container, ex);
            }
        }
    }
}
