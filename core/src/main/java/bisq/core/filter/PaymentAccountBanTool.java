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

import bisq.core.payment.PaymentAccount;
import bisq.core.payment.PaymentAccountFactory;
import bisq.core.payment.payload.PaymentMethod;

import bisq.common.app.Log;

import com.google.common.base.Splitter;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.UncheckedIOException;

import java.util.ArrayList;
import java.util.List;

import ch.qos.logback.classic.Level;

/**
 * Converts payment account bans from plain text into entries of the deny list, which has only the hashes. Started by
 * scripts/hash_payment_account_bans, see docs/filter-and-deny-list.md.
 */
public final class PaymentAccountBanTool {
    private static final String FORMAT = "PAYMENT_METHOD_ID|getMethodName|plain value";
    // As the filter window reads its field of plain bans, so that the field can be copied as it is
    private static final Splitter ENTRY_SPLITTER = Splitter.on(',').trimResults().omitEmptyStrings();
    private static final String BYTE_ORDER_MARK = "\uFEFF";

    private PaymentAccountBanTool() {
    }

    // Reads the bans from the standard input, as arguments would stay in the shell history and the process list.
    public static void main(String[] args) {
        // Log messages go to the standard output as well and would end up between the entries
        Log.setCustomLogLevel("bisq", Level.OFF);

        int status = run(System.in, System.out, System.err);
        if (status != 0) {
            System.exit(status);
        }
    }

    static int run(InputStream input, PrintStream output, PrintStream errors) {
        List<String> entries;
        try {
            entries = toDenyListEntries(readLines(input));
        } catch (IllegalArgumentException e) {
            errors.println("error: " + e.getMessage());
            return 1;
        }
        entries.forEach(entry -> output.println(entry + ",\\"));
        // PrintStream keeps write errors to itself, and the number after lost entries would look like a complete run
        if (output.checkError()) {
            errors.println("error: the entries could not be written");
            return 1;
        }
        // A terminal cuts a long line without an error, also on its way into a file, and the cut line looks complete
        errors.println(entries.size() + (entries.size() == 1 ? " entry" : " entries") +
                " hashed. Check that the count matches your input.");
        return 0;
    }

    // A decoder which replaced the bytes of another encoding would hash another value, which bans nobody
    static List<String> readLines(InputStream inputStream) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            List<String> lines = new ArrayList<>(new BufferedReader(new InputStreamReader(inputStream, decoder))
                    .lines().toList());
            // Some editors start a UTF-8 file with a byte order mark, which would become part of the first ban
            if (!lines.isEmpty() && lines.get(0).startsWith(BYTE_ORDER_MARK)) {
                lines.set(0, lines.get(0).substring(BYTE_ORDER_MARK.length()));
            }
            return lines;
        } catch (UncheckedIOException e) {
            if (e.getCause() instanceof CharacterCodingException) {
                throw new IllegalArgumentException("the input is not UTF-8 text", e);
            }
            throw e;
        }
    }

    // The error messages name the position only, as the content is account data
    static List<String> toDenyListEntries(List<String> lines) {
        List<String> entries = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            List<String> entriesOfLine = ENTRY_SPLITTER.splitToList(lines.get(i));
            for (int j = 0; j < entriesOfLine.size(); j++) {
                try {
                    entries.add(toDenyListEntry(entriesOfLine.get(j)));
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("line " + (i + 1) + ", entry " + (j + 1) + ": " +
                            e.getMessage(), e);
                }
            }
        }
        return entries;
    }

    private static String toDenyListEntry(String entry) {
        String[] parts = entry.split("\\|", 3);
        if (parts.length != 3) {
            throw new IllegalArgumentException("expected " + FORMAT +
                    ". Commas separate entries, so a value cannot contain a comma");
        }
        String paymentMethodId = parts[0].trim();
        String getMethodName = parts[1].trim();
        String value = parts[2].trim();
        // Checked after trim(), as the filter window checks them and as they are hashed. trim() also removes control
        // characters, which isBlank() keeps.
        if (paymentMethodId.isEmpty() || getMethodName.isEmpty() || value.isEmpty()) {
            throw new IllegalArgumentException("the payment method ID, the getter and the value must not be empty");
        }
        if (value.startsWith(PaymentAccountFilterMatcher.HASH_PREFIX)) {
            throw new IllegalArgumentException("the value is a hash already, a hash of it would match no account");
        }
        if (!canMatch(paymentMethodId, getMethodName)) {
            throw new IllegalArgumentException("no payment method with this ID has account data with this getter, " +
                    "so the exclusion would not match any account");
        }
        return paymentMethodId + "|" + getMethodName + "|" +
                PaymentAccountFilterMatcher.hashValue(paymentMethodId, getMethodName, value);
    }

    // PaymentAccountFilterMatcher skips an entry with an unknown payment method or getter, so it would ban nobody
    static boolean canMatch(String paymentMethodId, String getMethodName) {
        PaymentAccount paymentAccount;
        try {
            paymentAccount = PaymentAccountFactory.getPaymentAccount(PaymentMethod.getDummyPaymentMethod(paymentMethodId));
        } catch (RuntimeException e) {
            return false;
        }
        paymentAccount.init();
        try {
            return paymentAccount.getPaymentAccountPayload().getClass()
                    .getMethod(getMethodName)
                    .getReturnType()
                    .equals(String.class);
        } catch (NoSuchMethodException e) {
            return false;
        }
    }
}
