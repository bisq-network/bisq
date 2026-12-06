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

import java.util.regex.Pattern;

import static bisq.cli.opts.OptLabel.OPT_OFFER_HASH;

/**
 * The offer of a take: its ID and its payload hash, both from the listing of the offer. The maker chooses the ID,
 * so several offers can have it. The hash names the offer whose terms the user has chosen.
 */
public class TakeOfferSelectionOptionParser extends OfferIdOptionParser implements MethodOpts {

    private static final Pattern OFFER_HASH = Pattern.compile("[0-9a-fA-F]{64}");

    final OptionSpec<String> offerHashOpt = parser.accepts(OPT_OFFER_HASH, "payload hash of offer, from its listing")
            .withRequiredArg();

    public TakeOfferSelectionOptionParser(String[] args) {
        super(args, true);
    }

    @Override
    public TakeOfferSelectionOptionParser parse() {
        super.parse();

        // Short circuit opt validation if user just wants help.
        if (isForHelp())
            return this;

        if (!options.has(offerHashOpt) || options.valueOf(offerHashOpt).isEmpty())
            throw new IllegalArgumentException("no offer hash specified: take the hash from the listing of the offer");

        if (!OFFER_HASH.matcher(options.valueOf(offerHashOpt)).matches())
            throw new IllegalArgumentException("invalid offer hash: '" + options.valueOf(offerHashOpt)
                    + "' is not a hash of 64 hex digits");

        return this;
    }

    public String getOfferHash() {
        return options.valueOf(offerHashOpt);
    }
}
