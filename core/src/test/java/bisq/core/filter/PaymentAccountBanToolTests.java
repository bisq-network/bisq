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

package bisq.core.filter;

import bisq.core.payment.payload.PaymentMethod;
import bisq.core.payment.payload.PerfectMoneyAccountPayload;

import java.nio.charset.StandardCharsets;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;

import java.util.List;
import java.util.Properties;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class PaymentAccountBanToolTests {
    @Test
    void denyListBansTheAccountOfAConvertedEntry() {
        List<String> entries = PaymentAccountBanTool.toDenyListEntries(List.of(
                "PERFECT_MONEY|getAccountNr|U12345",
                "",
                " SEPA | getHolderName | Jörg|jun. "));
        Properties properties = new Properties();
        properties.setProperty("bannedPaymentAccounts", String.join(",", entries));
        List<PaymentAccountFilter> bans = DenyList.fromProperties(properties).getBannedPaymentAccounts();

        assertEquals(2, bans.size());
        PerfectMoneyAccountPayload payload = new PerfectMoneyAccountPayload("PERFECT_MONEY", "id");
        payload.setAccountNr("u12345");
        assertTrue(PaymentAccountFilterMatcher.matches(payload, bans.get(0)));
        payload.setAccountNr("u12346");
        assertFalse(PaymentAccountFilterMatcher.matches(payload, bans.get(0)));
        assertEquals(new PaymentAccountFilter("SEPA", "getHolderName",
                        PaymentAccountFilterMatcher.hashValue("SEPA", "getHolderName", "jörg|jun.")),
                bans.get(1));
    }

    // The filter window shows its plain bans in one line, each followed by ", "
    @Test
    void readsTheFieldOfTheFilterWindowAsItIs() {
        assertEquals(PaymentAccountBanTool.toDenyListEntries(List.of(
                        "PERFECT_MONEY|getAccountNr|U12345",
                        "SEPA|getIban|DE00")),
                PaymentAccountBanTool.toDenyListEntries(List.of(
                        "PERFECT_MONEY|getAccountNr|U12345, SEPA|getIban|DE00, ")));
    }

    @Test
    void rejectsAValueWithAComma() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> PaymentAccountBanTool.toDenyListEntries(List.of("SEPA|getHolderName|Doe, John")));

        assertTrue(exception.getMessage().startsWith("line 1, entry 2: "), exception.getMessage());
        assertFalse(exception.getMessage().contains("John"), exception.getMessage());
    }

    @Test
    void printsTheNumberOfHashedBans() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ByteArrayOutputStream errors = new ByteArrayOutputStream();

        int status = PaymentAccountBanTool.run(
                new ByteArrayInputStream("PERFECT_MONEY|getAccountNr|U12345, SEPA|getIban|DE00\n"
                        .getBytes(StandardCharsets.UTF_8)),
                new PrintStream(output, true, StandardCharsets.UTF_8),
                new PrintStream(errors, true, StandardCharsets.UTF_8));

        assertEquals(0, status);
        assertEquals(PaymentAccountBanTool.toDenyListEntries(List.of("PERFECT_MONEY|getAccountNr|U12345",
                        "SEPA|getIban|DE00")).stream().map(entry -> entry + ",\\").toList(),
                output.toString(StandardCharsets.UTF_8).lines().toList());
        assertEquals("2 bans hashed. Check that this is the number of bans in your input.",
                errors.toString(StandardCharsets.UTF_8).strip());
    }

    @Test
    void printsNoEntryWhenABanIsRefused() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ByteArrayOutputStream errors = new ByteArrayOutputStream();

        int status = PaymentAccountBanTool.run(
                new ByteArrayInputStream("SEPA|getIban|DE00\nSEPA|getIban\n".getBytes(StandardCharsets.UTF_8)),
                new PrintStream(output, true, StandardCharsets.UTF_8),
                new PrintStream(errors, true, StandardCharsets.UTF_8));

        assertEquals(1, status);
        assertEquals("", output.toString(StandardCharsets.UTF_8));
        assertEquals(List.of("error: line 2, entry 1: expected PAYMENT_METHOD_ID|getMethodName|plain value. " +
                        "A comma separates two bans, so a value cannot contain one"),
                errors.toString(StandardCharsets.UTF_8).lines().toList());
    }

    // For example a full disk, where the standard output goes into a file
    @Test
    void failsWhenTheEntriesCannotBeWritten() {
        OutputStream failingOutput = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("no space left on device");
            }
        };
        ByteArrayOutputStream errors = new ByteArrayOutputStream();

        int status = PaymentAccountBanTool.run(
                new ByteArrayInputStream("SEPA|getIban|DE00\n".getBytes(StandardCharsets.UTF_8)),
                new PrintStream(failingOutput, true, StandardCharsets.UTF_8),
                new PrintStream(errors, true, StandardCharsets.UTF_8));

        assertEquals(1, status);
        assertEquals(List.of("error: the entries could not be written"),
                errors.toString(StandardCharsets.UTF_8).lines().toList());
    }

    // A file in another encoding, here ISO 8859-1, must not give the hash of another value
    @Test
    void rejectsInputWhichIsNotUtf8() {
        String line = "SEPA|getHolderName|Jörg";
        byte[] utf8 = line.getBytes(StandardCharsets.UTF_8);
        byte[] iso88591 = line.getBytes(StandardCharsets.ISO_8859_1);

        assertEquals(List.of(line), PaymentAccountBanTool.readLines(new ByteArrayInputStream(utf8)));
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> PaymentAccountBanTool.readLines(new ByteArrayInputStream(iso88591)));
        assertEquals("the input is not UTF-8 text", exception.getMessage());
    }

    // Some editors start a UTF-8 file with a byte order mark
    @Test
    void skipsAByteOrderMark() {
        byte[] withMark = "\uFEFFSEPA|getIban|DE00".getBytes(StandardCharsets.UTF_8);

        assertEquals(List.of("SEPA|getIban|DE00"), PaymentAccountBanTool.readLines(new ByteArrayInputStream(withMark)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "PERFECT_MONEY|getAccountNr",
            "PERFECT_MONEY|getAccountNr| ",
            // A hash, as copied from the network filter
            "PERFECT_MONEY|getAccountNr|sha256-v1:12c7200122855bdd8f10789109c175b41497cc56bb19c96dd52da0c48ef71a5b",
            // The name of the constant in PaymentMethod instead of the ID
            "PERFECT_MONEY_ID|getAccountNr|12345",
            "PERFECT_MONEY|getIban|12345"})
    void rejectsAnEntryWhichWouldBanNobody(String line) {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> PaymentAccountBanTool.toDenyListEntries(List.of("SEPA|getIban|DE00", line)));

        assertTrue(exception.getMessage().startsWith("line 2, entry 1: "), exception.getMessage());
        assertFalse(exception.getMessage().contains("12345"), exception.getMessage());
    }

    // A value of control characters is not blank, but trim() removes them
    @Test
    void rejectsAValueWhichTrimsToNothing() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> PaymentAccountBanTool.toDenyListEntries(List.of("SEPA|getIban|\u0001")));

        assertEquals("line 1, entry 1: the payment method ID, the getter and the value must not be empty",
                exception.getMessage());
    }

    @ParameterizedTest
    @CsvSource({
            "SEPA, getIban, true",
            // Inherited from BankAccountPayload
            "NATIONAL_BANK, getAccountNr, true",
            // Not offered any more, but still in old offers and trades
            "VENMO, getVenmoUserName, true",
            "CHASE_QUICK_PAY, getEmail, true",
            "BLOCK_CHAINS, getAddress, true",
            // All account data has a holder name
            "FASTER_PAYMENTS, getHolderName, true",
            "FASTER_PAYMENTS, getIban, false",
            // Not a String
            "SEPA, getAcceptedCountryCodes, false",
            "UNKNOWN, getAccountNr, false"})
    void canMatchOnlyTheAccountDataOfAPaymentMethod(String paymentMethodId, String getMethodName, boolean expected) {
        assertEquals(expected, PaymentAccountBanTool.canMatch(paymentMethodId, getMethodName));
    }

    // The tool can check a ban only if it can create an account of the payment method. Every account data has a
    // holder name.
    @Test
    void canCheckBansOfEveryPaymentMethod() {
        Stream.concat(PaymentMethod.getPaymentMethods().stream().map(PaymentMethod::getId),
                        PaymentMethod.REMOVED_PAYMENT_METHOD_IDS.stream())
                .forEach(id -> assertTrue(PaymentAccountBanTool.canMatch(id, "getHolderName"), id));
    }
}
