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

import java.util.Locale;

import static bisq.cli.opts.OptLabel.OPT_SECURITY_ADVISORY_ID;
import static bisq.cli.opts.OptLabel.OPT_SECURITY_ADVISORY_TYPE;

public class AnswerSecurityAdvisoryOptionParser extends AcceptOptionParser {

    final OptionSpec<String> securityAdvisoryTypeOpt = parser.accepts(OPT_SECURITY_ADVISORY_TYPE, "software, trade or node")
            .withRequiredArg();

    final OptionSpec<String> securityAdvisoryIdOpt = parser.accepts(OPT_SECURITY_ADVISORY_ID, "Security Advisory ID shown by getnotices")
            .withRequiredArg();

    public AnswerSecurityAdvisoryOptionParser(String[] args) {
        super(args);
    }

    public AnswerSecurityAdvisoryOptionParser parse() {
        super.parse();

        // Short circuit opt validation if user just wants help.
        if (options.has(helpOpt))
            return this;

        if (!options.has(securityAdvisoryTypeOpt) || options.valueOf(securityAdvisoryTypeOpt).isEmpty())
            throw new IllegalArgumentException("missing Security Advisory type, use --notice-type");

        if (!options.has(securityAdvisoryIdOpt) || options.valueOf(securityAdvisoryIdOpt).isEmpty())
            throw new IllegalArgumentException("missing Security Advisory ID, use --notice-id");

        return this;
    }

    public String getSecurityAdvisoryType() {
        return options.valueOf(securityAdvisoryTypeOpt).toUpperCase(Locale.ROOT);
    }

    public String getSecurityAdvisoryId() {
        return options.valueOf(securityAdvisoryIdOpt);
    }
}
