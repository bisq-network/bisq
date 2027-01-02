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

package bisq.core.api.model;

import bisq.core.securityadvisory.ArrivalChoice;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.PendingSecurityAdvisory;
import bisq.core.offer.TradeKind;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The security advisories which wait for an answer, the newest one first, and the choices made in advance, for a node without a user interface.
 *
 * @param stopsWhichGoOn those of the waiting entries whose stop stays in force until the answer, as it was accepted
 *                       from an earlier security advisory
 */
public record SecurityAdvisoryStatus(List<PendingSecurityAdvisory> pendingSecurityAdvisories,
                           List<SecurityAdvisoryEntry> stopsWhichGoOn,
                           Optional<Boolean> banListAccepted,
                           Optional<ArrivalChoice> arrivalChoice,
                           Set<TradeKind> pausedTrades) {
}
