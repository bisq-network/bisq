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

package bisq.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class BisqExceptionTest {
    // Many callers pass a finished text, which can contain text of others
    @Test
    void aTextWithoutArgumentsIsTheMessage() {
        String text = "offer with id 'a%sb%n100%' not found";

        assertEquals(text, new BisqException(text).getMessage());
        assertEquals(text, new BisqException(new IllegalStateException(), text).getMessage());
    }

    @Test
    void aFormatWithArgumentsIsFormatted() {
        IllegalStateException cause = new IllegalStateException();

        assertEquals("offer with id 'a%sb' not found",
                new BisqException("offer with id '%s' not found", "a%sb").getMessage());
        BisqException withCause = new BisqException(cause, "%d of %d", 1, 2);
        assertEquals("1 of 2", withCause.getMessage());
        assertSame(cause, withCause.getCause());
    }
}
