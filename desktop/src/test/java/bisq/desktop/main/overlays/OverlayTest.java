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

package bisq.desktop.main.overlays;

import bisq.desktop.main.overlays.popups.Popup;

import bisq.core.locale.GlobalSettings;
import bisq.core.locale.Res;

import bisq.common.util.Utilities;

import javafx.application.Platform;

import javafx.scene.Parent;
import javafx.scene.Scene;

import java.text.MessageFormat;

import java.lang.reflect.Field;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

public class OverlayTest {
    // The error of a trade for account data which the trade peer revealed with a link tag as payment method ID
    private static final String TRADE_ERROR = "An error occurred at task: SellerProcessShareBuyerPaymentAccountMessage\n" +
            "Exception message: peersPaymentMethodId mismatch. current=[HYPERLINK:https://peer.example/v3/7c1d], " +
            "expected=SEPA";
    // A reject message of a Bitcoin peer, as the wallet and a failed broadcast report it
    private static final String REJECT_REASON = "Reject: tx " +
            "9a8b7c6d5e4f00112233445566778899aabbccddeeff00112233445566778899 for reason " +
            "'mandatory-script-verify-flag-failed see [HYPERLINK:https://peer.example/v3/r/4b2e]' (16)";

    private Locale previousLocale;

    // The fixtures are English texts and links, so the tests do not depend on the default locale of the JVM. Res
    // must be loaded before the locale is set, to follow the change.
    @BeforeEach
    void setUp() {
        Res.setup();
        previousLocale = GlobalSettings.getLocale();
        GlobalSettings.setLocale(Locale.ENGLISH);
    }

    @AfterEach
    void tearDown() {
        GlobalSettings.setLocale(previousLocale);
    }

    @Test
    public void typeSafeCreation() {
        new A();
        new C();
        new D<>();
    }

    @Test
    public void typeUnsafeCreation() {
        assertThrows(RuntimeException.class, B::new);
    }

    @Test
    void headlineHasADistanceToTheMessage() throws Exception {
        assumeFalse(Utilities.isLinux() && System.getenv("DISPLAY") == null, "JavaFX needs a display server");
        FutureTask<Double> distance = new FutureTask<>(() -> {
            Popup popup = new Popup().headLine("Headline").message("Message");
            popup.createGridPane();
            popup.addHeadLine();
            popup.addMessage();
            new Scene(popup.gridPane);
            popup.gridPane.applyCss();
            popup.gridPane.layout();

            Parent headline = popup.headLineLabel.getParent();
            return popup.messageLabel.getBoundsInParent().getMinY() - headline.getBoundsInParent().getMaxY();
        });
        try {
            Platform.startup(distance);
        } catch (IllegalStateException alreadyStarted) {
            Platform.runLater(distance);
        }

        // The gap of the rows and the margin of the message are 8 pixels
        assertEquals(8 + Overlay.HEADLINE_BOTTOM_MARGIN, distance.get(10, TimeUnit.SECONDS), 1);
    }

    @Test
    public void hyperlinksAreReplacedByReferences() {
        List<String> hyperlinks = new ArrayList<>();

        String text = Overlay.extractHyperlinks("See [HYPERLINK:https://bisq.wiki/Trading_fees] and " +
                "[HYPERLINK:https://bisq.network/downloads].", hyperlinks);

        assertEquals("See [1] and [2].", text);
        assertEquals(List.of("https://bisq.wiki/Trading_fees", "https://bisq.network/downloads"), hyperlinks);
    }

    // A trade step shows an error which the trade gets later, for example for a rejected deposit transaction, as the
    // message of an error popup
    @Test
    void errorPopupOfATradeStepHasNoLinkOfOthers() throws ReflectiveOperationException {
        for (String tradeError : List.of(TRADE_ERROR, REJECT_REASON)) {
            Popup popup = new Popup().error(tradeError);

            assertEquals(tradeError, popup.message);
            assertHasNoLinks(popup);
        }
    }

    // The take offer screen shows the error of the trade of the taker as TakeOfferViewModel and TakeOfferView build it
    @Test
    void errorPopupOfTheTakeOfferScreenHasNoLinkOfThePeer() throws ReflectiveOperationException {
        String errorMessage = TRADE_ERROR + Res.get("takeOffer.error.feePaid");
        String message = Res.get("takeOffer.error.message", errorMessage) + "\n\n" +
                Res.get("popup.error.tryRestart");

        Popup popup = new Popup().error(message);

        assertEquals(message, popup.message);
        assertHasNoLinks(popup);
    }

    // Popups which put the error of a trade or the reject message of a Bitcoin peer into our text
    @ParameterizedTest
    @ValueSource(strings = {
            "portfolio.pending.step2_buyer.tradeHasError",
            "takeOffer.error.message",
            "popup.error.takeOfferRequestFailed",
            "mainView.walletServiceErrorMsg.rejectedTxException",
            "dao.wallet.send.broadcastFailed"})
    void linkTagInTextOfOthersStaysText(String key) {
        for (String textOfOthers : List.of(TRADE_ERROR, REJECT_REASON)) {
            String message = Res.get(key, textOfOthers);
            List<String> hyperlinks = new ArrayList<>();

            String text = Overlay.extractHyperlinks(message, hyperlinks);

            assertEquals(message, text);
            assertTrue(hyperlinks.isEmpty(), hyperlinks.toString());
        }
    }

    // The info about a failed trade has our link after the error of the trade
    @Test
    void ourLinkAfterTextOfOthersStaysALink() {
        String message = Res.get("portfolio.pending.failedTrade.errorMsgSet", TRADE_ERROR);
        List<String> hyperlinks = new ArrayList<>();

        String text = Overlay.extractHyperlinks(message, hyperlinks);

        assertEquals(List.of("https://github.com/bisq-network/support/issues"), hyperlinks);
        assertTrue(text.contains("current=[HYPERLINK:https://peer.example/v3/7c1d]"), text);
        assertTrue(text.endsWith("[1]"), text);
    }

    // Text of others can repeat a link tag of our texts, also one of a page of others. It becomes a link like the tag
    // of our text, and our link after it gets the next number (known gap in
    // docs/specifications/application/popup-links.md).
    @Test
    void linkTagOfOurTextsInTextOfOthersBecomesALink() {
        String message = Res.get("portfolio.pending.failedTrade.errorMsgSet",
                "peersPaymentMethodId mismatch. current=[HYPERLINK:https://bluedollar.net/]");
        List<String> hyperlinks = new ArrayList<>();

        String text = Overlay.extractHyperlinks(message, hyperlinks);

        assertEquals(List.of("https://bluedollar.net/", "https://github.com/bisq-network/support/issues"), hyperlinks);
        assertTrue(text.contains("current=[1]"), text);
        assertTrue(text.endsWith("[2]"), text);
    }

    // Our texts write their link tags without placeholders, so a formatted text keeps them and they stay links, also
    // after the user changed the language
    @ParameterizedTest
    @ValueSource(strings = {"en", "de", "es", "ja", "ru"})
    void everyLinkTagOfOurTextsBecomesALink(String language) {
        Locale previousLocale = GlobalSettings.getLocale();
        GlobalSettings.setLocale(Locale.forLanguageTag(language));
        try {
            Pattern linkTag = Pattern.compile("\\[HYPERLINK:(.*?)\\]");
            int numTextsWithLinks = 0;
            for (String key : Collections.list(Res.getResourceBundle().getKeys())) {
                String text = Res.get(key);
                List<String> links = new ArrayList<>();
                Matcher matcher = linkTag.matcher(text);
                while (matcher.find()) {
                    links.add(matcher.group(1));
                }
                if (links.isEmpty()) {
                    continue;
                }
                numTextsWithLinks++;
                assertFalse(links.stream().anyMatch(link -> link.contains("{") || link.contains("'")), key);

                List<String> hyperlinks = new ArrayList<>();
                Overlay.extractHyperlinks(MessageFormat.format(text, new Object[0]), hyperlinks);

                assertEquals(links, hyperlinks, key);
            }
            assertTrue(numTextsWithLinks > 40, String.valueOf(numTextsWithLinks));
        } finally {
            GlobalSettings.setLocale(previousLocale);
        }
    }

    @SuppressWarnings("unchecked")
    private static void assertHasNoLinks(Overlay<?> overlay) throws ReflectiveOperationException {
        Field field = Overlay.class.getDeclaredField("messageHyperlinks");
        field.setAccessible(true);
        List<String> hyperlinks = (List<String>) field.get(overlay);
        assertTrue(hyperlinks == null || hyperlinks.isEmpty(), String.valueOf(hyperlinks));
    }

    private static class A extends Overlay<A> {
    }

    private static class B extends Overlay<A> {
    }

    private static class C extends TabbedOverlay<C> {
    }

    private static class D<T> extends Overlay<D<T>> {
    }
}
