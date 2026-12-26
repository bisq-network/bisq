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
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticeType;

import java.util.Arrays;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class NoticeSignerWindowTest {
    @BeforeAll
    static void setUp() {
        Res.setup();
    }

    @Test
    void everyFieldAndTypeHasATextForTheSigner() {
        Arrays.stream(NoticeEntry.Kind.values()).forEach(kind -> assertFalse(
                Res.get("noticeSigner.field." + kind.name()).startsWith("noticeSigner."), kind.name()));
        Arrays.stream(NoticeType.values()).forEach(type -> assertFalse(
                Res.get("noticeSigner.format." + type.name()).startsWith("noticeSigner."), type.name()));
    }

    // Without the exclamation mark GnuPG prefers a signing subkey, and with the setting textmode in its configuration
    // it signs a text document. Nodes accept neither signature.
    @Test
    void theCommandSignsTheTextAsBinaryDocumentWithExactlyTheKey() {
        assertEquals("printf '%s' 'bisq-notice-v1:ab12' | " +
                        "gpg --digest-algo SHA256 --no-textmode --armor --detach-sign --local-user 'B8A5D214!'",
                NoticeSignerWindow.getPgpCommand("bisq-notice-v1:ab12", "B8A5D214"));
    }
}
