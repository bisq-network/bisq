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

import static bisq.cli.opts.OptLabel.OPT_NOTICE_ID;
import static bisq.cli.opts.OptLabel.OPT_NOTICE_TYPE;

public class AnswerNoticeOptionParser extends AcceptOptionParser {

    final OptionSpec<String> noticeTypeOpt = parser.accepts(OPT_NOTICE_TYPE, "software, trade or node")
            .withRequiredArg();

    final OptionSpec<String> noticeIdOpt = parser.accepts(OPT_NOTICE_ID, "Security Advisory ID shown by getnotices")
            .withRequiredArg();

    public AnswerNoticeOptionParser(String[] args) {
        super(args);
    }

    public AnswerNoticeOptionParser parse() {
        super.parse();

        // Short circuit opt validation if user just wants help.
        if (options.has(helpOpt))
            return this;

        if (!options.has(noticeTypeOpt) || options.valueOf(noticeTypeOpt).isEmpty())
            throw new IllegalArgumentException("missing Security Advisory type, use --notice-type");

        if (!options.has(noticeIdOpt) || options.valueOf(noticeIdOpt).isEmpty())
            throw new IllegalArgumentException("missing Security Advisory ID, use --notice-id");

        return this;
    }

    public String getNoticeType() {
        return options.valueOf(noticeTypeOpt).toUpperCase(Locale.ROOT);
    }

    public String getNoticeId() {
        return options.valueOf(noticeIdOpt);
    }
}
