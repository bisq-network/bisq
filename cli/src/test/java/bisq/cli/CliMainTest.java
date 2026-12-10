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

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CliMainTest {
    // The daemon listens on 127.0.0.1 by default. The name localhost also resolves to ::1, which a client can try
    // first or after 127.0.0.1 refused the connection, and the client sends the API password to whichever process
    // accepts it there.
    @Test
    void connectsTo127001ByDefault() {
        PrintStream stdout = System.out;
        ByteArrayOutputStream help = new ByteArrayOutputStream();
        System.setOut(new PrintStream(help, true, UTF_8));
        try {
            CliMain.run(new String[]{"--help"});
        } finally {
            System.setOut(stdout);
        }

        // The help text wraps long descriptions
        String helpText = help.toString(UTF_8).replaceAll("\\s+", " ");
        assertTrue(helpText.contains("rpc server hostname or ip (default: 127.0.0.1)"), helpText);
    }
}
