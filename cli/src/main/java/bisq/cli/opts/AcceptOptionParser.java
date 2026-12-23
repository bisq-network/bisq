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

package bisq.cli.opts;


import joptsimple.OptionSpec;

import static bisq.cli.opts.OptLabel.OPT_ACCEPT;
import static java.lang.String.format;

public class AcceptOptionParser extends AbstractMethodOptionParser implements MethodOpts {

    final OptionSpec<String> acceptOpt = parser.accepts(OPT_ACCEPT, "true to accept, false to reject")
            .withRequiredArg();

    public AcceptOptionParser(String[] args) {
        super(args);
    }

    public AcceptOptionParser parse() {
        super.parse();

        // Short circuit opt validation if user just wants help.
        if (options.has(helpOpt))
            return this;

        if (!options.has(acceptOpt) || options.valueOf(acceptOpt).isEmpty())
            throw new IllegalArgumentException("no choice specified, use --accept=<true|false>");

        // Any other text must not count as a rejection
        var accept = options.valueOf(acceptOpt);
        if (!accept.equals("true") && !accept.equals("false"))
            throw new IllegalArgumentException(format("--accept must be true or false, not '%s'", accept));

        return this;
    }

    public boolean getAccept() {
        return options.valueOf(acceptOpt).equals("true");
    }
}
