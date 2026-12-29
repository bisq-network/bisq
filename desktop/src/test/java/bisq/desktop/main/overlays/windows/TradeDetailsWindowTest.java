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

package bisq.desktop.main.overlays.windows;

import bisq.desktop.util.DisplayUtils;

import bisq.core.locale.Res;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.bisq_v1.TradeHoldPeriod;

import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TradeDetailsWindowTest {
    private static final long START = 1_700_000_000_000L;
    private static final long END = 1_700_000_600_000L;

    @BeforeEach
    void setUp() {
        Res.setup();
    }

    @Test
    void showsEachHold() {
        String start = DisplayUtils.formatDateTime(new Date(START));
        String end = DisplayUtils.formatDateTime(new Date(END));

        assertEquals("Pending Security Advisory from " + start + " to " + end + "; Trading exclusion since " + end,
                TradeDetailsWindow.formatHoldPeriods(List.of(
                        new TradeHoldPeriod(TradeHold.SECURITY_ADVISORY_WAITS.name(), START, END),
                        new TradeHoldPeriod(TradeHold.BANNED.name(), END, 0))));
    }

    @Test
    void namesEachReason() {
        for (TradeHold hold : TradeHold.values()) {
            assertFalse(TradeDetailsWindow.formatHoldPeriods(List.of(new TradeHoldPeriod(hold.name(), START, END)))
                    .contains(hold.name()), hold.name());
        }
        assertTrue(TradeDetailsWindow.formatHoldPeriods(List.of(new TradeHoldPeriod("LATER", START, END)))
                .startsWith("LATER from "));
    }
}
