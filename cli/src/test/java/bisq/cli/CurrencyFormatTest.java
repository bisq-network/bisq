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

package bisq.cli;

import org.junit.jupiter.api.Test;

import static bisq.cli.CurrencyFormat.toPositiveSatoshis;
import static bisq.cli.CurrencyFormat.toSatoshis;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

// See docs/specifications/api/cli-btc-amounts.md
public class CurrencyFormatTest {

    @Test
    public void toSatoshisConvertsTheAmountAsWritten() {
        assertEquals(0, toSatoshis("0"));
        assertEquals(0, toSatoshis("0.0"));
        assertEquals(1, toSatoshis("0.00000001"));
        assertEquals(5_000_000, toSatoshis("0.05"));
        assertEquals(5_000_000, toSatoshis("0.050000000000"));
        assertEquals(5_000_000, toSatoshis(".05"));
        assertEquals(100_000, toSatoshis("1e-3"));
        assertEquals(100_000_000, toSatoshis("1"));
        assertEquals(2_100_000_000_000_000L, toSatoshis("21000000"));
        assertEquals(Long.MAX_VALUE, toSatoshis("92233720368.54775807"));
        assertEquals(0, toSatoshis("0e2147483647"));
    }

    // A cut off amount is another amount, and 0 means the full amount of the offer in a take offer request
    @Test
    public void toSatoshisRefusesAFractionOfASatoshi() {
        assertRefused("'0.000000019' has more than 8 decimal places", "0.000000019");
        assertRefused("'0.000000001' has more than 8 decimal places", "0.000000001");
        assertRefused("'1.123456789' has more than 8 decimal places", "1.123456789");
        assertRefused("'1e-2147483647' has more than 8 decimal places", "1e-2147483647");
        assertRefused("'1e-9' has more than 8 decimal places", "1e-9");
    }

    // 2^64 satoshis became 0 before
    @Test
    public void toSatoshisRefusesAnAmountAboveTheRangeOfTheRequest() {
        assertRefused("'92233720368.54775808' is too large", "92233720368.54775808");
        assertRefused("'184467440737.09551616' is too large", "184467440737.09551616");
        assertRefused("'1e30' is too large", "1e30");
        // The largest exponents which a decimal number can hold, and the first which it cannot
        assertRefused("'1e2147483639' is too large", "1e2147483639");
        assertRefused("'1e2147483640' is too large", "1e2147483640");
        assertRefused("'1e2147483648' is too large", "1e2147483648");
        assertRefused("'1e2147483649' is not a number", "1e2147483649");
    }

    @Test
    public void toSatoshisRefusesWhatIsNotAnAmount() {
        assertRefused("'-0.05' is not a positive number", "-0.05");
        assertRefused("'-0' is not a positive number", "-0");
        assertRefused("'abc' is not a number", "abc");
        assertRefused("'' is not a number", "");
        assertRefused("' 0.05' is not a number", " 0.05");
        assertRefused("'0,05' is not a number", "0,05");
        assertRefused("'NaN' is not a number", "NaN");
        assertRefused("'Infinity' is not a number", "Infinity");
    }

    @Test
    public void toPositiveSatoshisRefusesZeroAndNegativeAmounts() {
        assertEquals(1, toPositiveSatoshis("0.00000001"));
        assertEquals(5_000_000, toPositiveSatoshis("0.05"));

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> toPositiveSatoshis("0"));
        assertEquals("'0' is not a positive number", exception.getMessage());
        exception = assertThrows(IllegalArgumentException.class, () -> toPositiveSatoshis("-0.05"));
        assertEquals("'-0.05' is not a positive number", exception.getMessage());
        exception = assertThrows(IllegalArgumentException.class, () -> toPositiveSatoshis("0.00"));
        assertEquals("'0.00' is not a positive number", exception.getMessage());
        exception = assertThrows(IllegalArgumentException.class, () -> toPositiveSatoshis("0.000000001"));
        assertEquals("'0.000000001' has more than 8 decimal places", exception.getMessage());
    }

    private static void assertRefused(String expectedMessage, String btc) {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, () -> toSatoshis(btc));
        assertEquals(expectedMessage, exception.getMessage());
    }
}
