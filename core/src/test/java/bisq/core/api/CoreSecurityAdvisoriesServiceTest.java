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

package bisq.core.api;

import bisq.core.api.exception.FailedPreconditionException;
import bisq.core.api.exception.NotFoundException;
import bisq.core.api.model.SecurityAdvisoryStatus;
import bisq.core.securityadvisory.ArrivalChoice;
import bisq.core.securityadvisory.SecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryDecisionService;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.securityadvisory.SecurityAdvisorySigner;
import bisq.core.securityadvisory.SecurityAdvisorySigners;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.PendingSecurityAdvisory;

import bisq.common.config.Config;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CoreSecurityAdvisoriesServiceTest {
    private static final long DATE = 1_800_000_000_000L;
    private static final SecurityAdvisoryEntry TRADE_STOP = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, "9.9.9");
    private static final SecurityAdvisoryEntry TRADER = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADER, "trader.onion:9999");
    private static final SecurityAdvisorySigner SIGNER = new SecurityAdvisorySigners(new Config()).getSigners(SecurityAdvisoryType.SOFTWARE).get(0);

    private final SecurityAdvisoryService securityAdvisoryService = mock(SecurityAdvisoryService.class);
    private final SecurityAdvisoryDecisionService securityAdvisoryDecisionService = mock(SecurityAdvisoryDecisionService.class);
    private final CoreSecurityAdvisoriesService service = new CoreSecurityAdvisoriesService(securityAdvisoryService, securityAdvisoryDecisionService);

    @BeforeEach
    void setUp() {
        when(securityAdvisoryService.getSecurityAdvisory(any())).thenReturn(Optional.of(mock(SecurityAdvisory.class)));
        when(securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.NODE)).thenReturn(Optional.empty());
        when(securityAdvisoryDecisionService.getPendingSecurityAdvisories()).thenReturn(List.of(
                new PendingSecurityAdvisory(SecurityAdvisoryType.TRADE, "trade-id", DATE + 1, SIGNER, List.of(TRADER)),
                new PendingSecurityAdvisory(SecurityAdvisoryType.SOFTWARE, "software-id", DATE, SIGNER, List.of(TRADE_STOP))));
        when(securityAdvisoryDecisionService.answer(any(PendingSecurityAdvisory.class), anyBoolean())).thenReturn(true);
    }

    // A trade security advisory names no traders and accounts to the user, also not with the API
    @Test
    void theStatusListsTheSecurityAdvisoriesWithPendingEntriesWithoutTheTraders() {
        when(securityAdvisoryDecisionService.getArrivalChoice()).thenReturn(Optional.of(ArrivalChoice.ACCEPT));
        when(securityAdvisoryDecisionService.getBanListAccepted()).thenReturn(Optional.of(false));

        SecurityAdvisoryStatus status = service.getSecurityAdvisoryStatus();

        assertEquals(List.of(new PendingSecurityAdvisory(SecurityAdvisoryType.TRADE, "trade-id", DATE + 1, SIGNER,
                        List.of(new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADER, ""))),
                new PendingSecurityAdvisory(SecurityAdvisoryType.SOFTWARE, "software-id", DATE, SIGNER, List.of(TRADE_STOP))),
                status.pendingSecurityAdvisories());
        assertEquals(Optional.of(ArrivalChoice.ACCEPT), status.arrivalChoice());
        assertEquals(Optional.of(false), status.banListAccepted());
    }

    // A rejection ends such a stop, so the operator has to know about it before they answer
    @Test
    void theStatusNamesTheStopsWhichGoOn() {
        assertEquals(List.of(), service.getSecurityAdvisoryStatus().stopsWhichGoOn());

        when(securityAdvisoryDecisionService.getStopsWhichGoOn(List.of(TRADE_STOP))).thenReturn(List.of(TRADE_STOP));

        assertEquals(List.of(TRADE_STOP), service.getSecurityAdvisoryStatus().stopsWhichGoOn());
    }

    @Test
    void anAnswerAcceptsOrRejectsThePendingEntriesOfTheSecurityAdvisoryWithTheId() {
        service.answerSecurityAdvisory("software", "software-id", true);
        verify(securityAdvisoryDecisionService).answer(
                new PendingSecurityAdvisory(SecurityAdvisoryType.SOFTWARE, "software-id", DATE, SIGNER, List.of(TRADE_STOP)), true);

        service.answerSecurityAdvisory("TRADE", "trade-id", false);
        verify(securityAdvisoryDecisionService).answer(
                new PendingSecurityAdvisory(SecurityAdvisoryType.TRADE, "trade-id", DATE + 1, SIGNER, List.of(TRADER)), false);
    }

    // The operator has not seen a newer security advisory or other entries, so the answer must not apply to them
    @Test
    void anAnswerWithAnOlderIdIsRefused() {
        assertThrows(FailedPreconditionException.class, () -> service.answerSecurityAdvisory("SOFTWARE", "older-id", true));
        verify(securityAdvisoryDecisionService, never()).answer(any(PendingSecurityAdvisory.class), anyBoolean());
    }

    @Test
    void anAnswerRefusedAsStaleByTheDecisionServiceFailsWithPrecondition() {
        when(securityAdvisoryDecisionService.answer(any(PendingSecurityAdvisory.class), anyBoolean())).thenReturn(false);

        assertThrows(FailedPreconditionException.class, () -> service.answerSecurityAdvisory("SOFTWARE", "software-id", true));
    }

    @Test
    void anAnswerWithoutASecurityAdvisoryOrPendingEntriesIsRefused() {
        assertThrows(NotFoundException.class, () -> service.answerSecurityAdvisory("NODE", "node-id", true));
        when(securityAdvisoryDecisionService.getPendingSecurityAdvisories()).thenReturn(List.of());
        assertThrows(FailedPreconditionException.class, () -> service.answerSecurityAdvisory("SOFTWARE", "software-id", true));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> service.answerSecurityAdvisory("OTHER", "id", true))
                .getMessage().contains("SOFTWARE"));
        verify(securityAdvisoryDecisionService, never()).answer(any(PendingSecurityAdvisory.class), anyBoolean());
    }

    @Test
    void theAnswersCanBeWithdrawn() {
        service.withdrawSecurityAdvisoryAnswers();
        verify(securityAdvisoryDecisionService).withdrawAnswers();
    }

    @Test
    void theBanListCanBeAcceptedAndRejected() {
        service.setBanListChoice(false);
        verify(securityAdvisoryDecisionService).setBanListAccepted(false);

        service.setBanListChoice(true);
        verify(securityAdvisoryDecisionService).setBanListAccepted(true);
    }
}
