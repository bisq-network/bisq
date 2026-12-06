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

import java.util.Optional;

import static bisq.cli.opts.OptLabel.OPT_OFFER_HASH;

/**
 * The offer of getoffer: its ID and optionally its payload hash from its listing. The maker chooses the ID, so several
 * offers can have it, and the daemon refuses an ID which does not name one offer. The hash names one offer.
 */
public class GetOfferOptionParser extends OfferIdOptionParser implements MethodOpts {

    final OptionSpec<String> offerHashOpt = parser.accepts(OPT_OFFER_HASH, "payload hash of offer, from its listing")
            .withRequiredArg();

    public GetOfferOptionParser(String[] args) {
        super(args);
    }

    @Override
    public GetOfferOptionParser parse() {
        super.parse();

        // Short circuit opt validation if user just wants help.
        if (isForHelp())
            return this;

        if (options.has(offerHashOpt))
            checkOfferHash(options.valueOf(offerHashOpt));

        return this;
    }

    public Optional<String> getOfferHash() {
        return Optional.ofNullable(options.valueOf(offerHashOpt));
    }
}
