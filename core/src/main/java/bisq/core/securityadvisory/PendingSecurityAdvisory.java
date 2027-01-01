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

package bisq.core.securityadvisory;

import java.util.List;

/**
 * A security advisory and its entries which wait for an answer of the user.
 *
 * @param id     changes with the security advisory and with the entries which wait, so that no entry is answered unseen
 * @param signer the key which has signed the security advisory
 */
public record PendingSecurityAdvisory(SecurityAdvisoryType type, String id, long date, SecurityAdvisorySigner signer, List<SecurityAdvisoryEntry> entries) {
}
