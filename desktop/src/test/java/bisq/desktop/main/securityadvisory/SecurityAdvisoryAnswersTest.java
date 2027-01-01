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

package bisq.desktop.main.securityadvisory;

import bisq.desktop.main.securityadvisory.QuestionWindow.Answer;

import bisq.core.locale.Res;
import bisq.core.securityadvisory.ArrivalChoice;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The node records the value of the answer which the user selects, and the user sees only its text. Each value must
 * therefore have the text whose key names it, and that text must exist.
 */
class SecurityAdvisoryAnswersTest {
    @BeforeAll
    static void setUp() {
        Res.setup();
    }

    @Test
    void theAnswersAboutASecurityAdvisoryAcceptAndRejectAsTheirTextsSay() {
        assertEquals(Map.of(text("notice.accept"), true,
                        text("notice.reject"), false),
                valueByText(SecurityAdvisoryWindow.getAnswers()));
    }

    @Test
    void theAnswersAboutTheBanListAcceptAndRejectAsTheirTextsSay() {
        assertEquals(Map.of(text("notice.choices.banList.accept"), true,
                        text("notice.choices.banList.reject"), false),
                valueByText(SecurityAdvisoryChoicesWindow.getBanListAnswers()));
    }

    @Test
    void theAnswersAboutNewSecurityAdvisoriesSetTheChoiceWhichTheirTextsName() {
        assertEquals(Map.of(text("notice.choices.arrival.pause"), ArrivalChoice.PAUSE,
                        text("notice.choices.arrival.accept"), ArrivalChoice.ACCEPT,
                        text("notice.choices.arrival.reject"), ArrivalChoice.REJECT),
                valueByText(SecurityAdvisoryChoicesWindow.getArrivalAnswers()));
    }

    // Rule 15 of docs/specifications/application/security-advisory-decisions.md
    @Test
    void onlyTheAnswersWhichRejectWarnAboutReducedSupport() {
        assertEquals(List.of(false), valuesWithWarning(SecurityAdvisoryWindow.getAnswers()));
        assertEquals(List.of(false), valuesWithWarning(SecurityAdvisoryChoicesWindow.getBanListAnswers()));
        assertEquals(List.of(ArrivalChoice.REJECT),
                valuesWithWarning(SecurityAdvisoryChoicesWindow.getArrivalAnswers()));
    }

    // Rule 15 of docs/specifications/application/security-advisory-decisions.md
    @Test
    void theChoiceToAcceptAutomaticallySaysThatABanCanHaltAnOpenTrade() {
        Answer accept = SecurityAdvisoryChoicesWindow.getArrivalAnswers().stream()
                .filter(answer -> answer.value() == ArrivalChoice.ACCEPT)
                .findFirst()
                .orElseThrow();

        assertEquals(text("notice.choices.arrival.accept.halt"), accept.hint());
    }

    private static Map<String, Object> valueByText(List<Answer> answers) {
        return answers.stream().collect(Collectors.toMap(Answer::text, Answer::value));
    }

    private static List<Object> valuesWithWarning(List<Answer> answers) {
        String warning = text("notice.reducedSupport");
        return answers.stream()
                .filter(answer -> answer.isWarning() && warning.equals(answer.hint()))
                .map(Answer::value)
                .toList();
    }

    // Res.get returns the key of a missing text, which would then equal the text of the answer as well
    private static String text(String key) {
        assertTrue(Res.getResourceBundle().containsKey(key), key);
        return Res.get(key);
    }
}
