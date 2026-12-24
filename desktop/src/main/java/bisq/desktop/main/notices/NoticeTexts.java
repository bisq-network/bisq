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

package bisq.desktop.main.notices;

import bisq.core.locale.Res;
import bisq.core.notice.NoticeSigner;
import bisq.core.notice.NoticeType;

/**
 * Turns notice types and signers into texts for the desktop windows.
 */
final class NoticeTexts {
    private NoticeTexts() {
    }

    static String getHeadline(NoticeType type) {
        return Res.get("notice.headline." + type.name());
    }

    static String getName(NoticeSigner signer) {
        return Res.get("notice.pgpKey", signer.getId());
    }
}
