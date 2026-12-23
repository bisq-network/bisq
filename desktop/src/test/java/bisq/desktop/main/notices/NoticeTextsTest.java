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
import bisq.core.notice.NoticeSigners;
import bisq.core.notice.NoticeType;

import bisq.common.config.Config;

import java.util.Arrays;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class NoticeTextsTest {
    @BeforeAll
    static void setupResources() {
        Res.setup();
    }

    @Test
    void everyTypeHasAHeadline() {
        Arrays.stream(NoticeType.values())
                .forEach(type -> assertFalse(NoticeTexts.getHeadline(type).startsWith("notice."), type.name()));
    }

    @Test
    void namesPgpSigners() {
        NoticeSigner pgpKey = new NoticeSigners(new Config()).getSigners(NoticeType.SOFTWARE).get(0);

        assertEquals(Res.get("notice.pgpKey", "B8A5D214ADFAA387A14C8BCF02AA2BAE387C8307"),
                NoticeTexts.getName(pgpKey));
    }
}
