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

package bisq.core.app;

import bisq.common.config.Config;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BisqHeadlessAppMainTest {
    // Nobody sees a question of a node without the desktop application, see security-advisory-decisions.md
    @Test
    void theStartIsRefusedWithoutTheOptionForSecurityAdvisories() {
        List<String> errors = new ArrayList<>();
        BisqHeadlessAppMain main = new BisqHeadlessAppMain() {
            @Override
            protected void handleConfigError(String message) {
                errors.add(message);
            }

            @Override
            protected void launchApplication() {
                throw new AssertionError("started without the option");
            }
        };
        main.config = new Config();

        main.doExecute();

        assertEquals(1, errors.size());
        assertTrue(errors.get(0).contains("'onNotice'"), errors.get(0));
    }
}
