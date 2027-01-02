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

import bisq.core.filter.PaymentAccountFilter;
import bisq.core.filter.PaymentAccountFilterMatcher;
import bisq.core.locale.Res;
import bisq.core.securityadvisory.NodeSecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryContent;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.SignedSecurityAdvisory;
import bisq.core.securityadvisory.SoftwareSecurityAdvisory;
import bisq.core.securityadvisory.TradeSecurityAdvisory;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SecurityAdvisoryDraftTest {
    private static final Map<SecurityAdvisoryEntry.Kind, List<String>> STOP_BELOW_VERSION =
            Map.of(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, List.of("1.10.14"));

    private final SecurityAdvisoryService securityAdvisoryService = mock(SecurityAdvisoryService.class);
    private final SignedSecurityAdvisory signedSecurityAdvisory = mock(SignedSecurityAdvisory.class);
    private long date;

    @BeforeAll
    static void setUpTexts() {
        Res.setup();
    }

    @BeforeEach
    void setUp() {
        when(securityAdvisoryService.getSecurityAdvisory(any())).thenReturn(Optional.empty());
        when(securityAdvisoryService.getSecurityAdvisoryId(any())).thenReturn(Optional.empty());
        when(securityAdvisoryService.hasInitialData()).thenReturn(true);
        when(securityAdvisoryService.newSecurityAdvisory(any())).thenAnswer(invocation -> securityAdvisory(invocation.getArgument(0)));
    }

    @Test
    void namesTheChangedEntriesByFieldInTheOrderOfTheFields() {
        setCurrentSecurityAdvisory("id",
                new NodeSecurityAdvisory(List.of(), List.of(), List.of(), List.of("btcnode.onion:8333"), List.of()));
        SecurityAdvisoryDraft draft = new SecurityAdvisoryDraft(securityAdvisoryService, SecurityAdvisoryType.NODE);

        String text = draft.update(Map.of(SecurityAdvisoryEntry.Kind.SEED_NODE, List.of("seed.onion:8000"),
                SecurityAdvisoryEntry.Kind.MEDIATOR, List.of("a.onion:9999", "b.onion:9999")));

        assertEquals(String.join("\n",
                Res.get("noticeSigner.changes.added"),
                "- " + Res.get("noticeSigner.field.MEDIATOR") + ": a.onion:9999, b.onion:9999",
                "- " + Res.get("noticeSigner.field.SEED_NODE") + ": seed.onion:8000",
                Res.get("noticeSigner.changes.removed"),
                "- " + Res.get("noticeSigner.field.BTC_NODE") + ": btcnode.onion:8333"), text);
        assertEquals(new NodeSecurityAdvisory(List.of("a.onion:9999", "b.onion:9999"), List.of(), List.of("seed.onion:8000"),
                List.of(), List.of()), draft.getSecurityAdvisory().orElseThrow().getContent());
    }

    @Test
    void aFlagIsNamedWithoutAValue() {
        setCurrentSecurityAdvisory("id", new SoftwareSecurityAdvisory("", "", true, false, false, false, false));

        assertEquals(Res.get("noticeSigner.changes.removed") + "\n- " + Res.get("noticeSigner.field.DAO"),
                new SecurityAdvisoryDraft(securityAdvisoryService, SecurityAdvisoryType.SOFTWARE).update(Map.of()));
    }

    @Test
    void saysWhenTheEntriesAreTheSame() {
        assertEquals(Res.get("noticeSigner.changes.noEntries"),
                new SecurityAdvisoryDraft(securityAdvisoryService, SecurityAdvisoryType.TRADE).update(Map.of()));

        setCurrentSecurityAdvisory("id", new SoftwareSecurityAdvisory("1.10.14", "", false, false, false, false, false));
        SecurityAdvisoryDraft draft = new SecurityAdvisoryDraft(securityAdvisoryService, SecurityAdvisoryType.SOFTWARE);

        assertEquals(Res.get("noticeSigner.changes.none"),
                draft.update(SecurityAdvisoryFields.toFields(draft.getCurrentContent())));
        assertTrue(draft.getSecurityAdvisory().isPresent());
    }

    @Test
    void thereIsNoSecurityAdvisoryToSignWhileOtherNodesWouldRefuseIt() {
        SecurityAdvisoryDraft draft = new SecurityAdvisoryDraft(securityAdvisoryService, SecurityAdvisoryType.TRADE);
        draft.update(Map.of());
        assertTrue(draft.getSecurityAdvisory().isPresent());

        assertEquals(Res.get("noticeSigner.invalidValues", "Trader"),
                draft.update(Map.of(SecurityAdvisoryEntry.Kind.TRADER, List.of("a.onion:9999", "Trader"))));
        assertEquals(Optional.empty(), draft.getSecurityAdvisory());

        assertEquals(Res.get("noticeSigner.unmatchedAccounts.added", "SEPA|getOther|DE1"),
                draft.update(Map.of(SecurityAdvisoryEntry.Kind.PAYMENT_ACCOUNT, List.of("SEPA|getOther|DE1"))));
        assertEquals(Optional.empty(), draft.getSecurityAdvisory());

        String tooManyEntries = Res.get("noticeSigner.tooManyEntries", SecurityAdvisoryContent.MAX_ENTRIES);
        assertEquals(tooManyEntries, draft.update(Map.of(SecurityAdvisoryEntry.Kind.TRADER,
                Collections.nCopies(SecurityAdvisoryContent.MAX_ENTRIES + 1, "a.onion:9999"))));
        assertEquals(Optional.empty(), draft.getSecurityAdvisory());

        // The limit of the size
        assertEquals(tooManyEntries, draft.update(Map.of(SecurityAdvisoryEntry.Kind.PAYMENT_ACCOUNT,
                Collections.nCopies(SecurityAdvisoryContent.MAX_ENTRIES, "SEPA|getIban|DE1"))));
        assertEquals(Optional.empty(), draft.getSecurityAdvisory());
    }

    @Test
    void namesTheAccountsOfTheCurrentSecurityAdvisoryWhichThisVersionCannotMatch() {
        String value = PaymentAccountFilterMatcher.hashValue("LATER", "getIban", "DE1");
        setCurrentSecurityAdvisory("id", new TradeSecurityAdvisory(List.of(),
                List.of(new PaymentAccountFilter("LATER", "getIban", value))));
        SecurityAdvisoryDraft draft = new SecurityAdvisoryDraft(securityAdvisoryService, SecurityAdvisoryType.TRADE);

        String text = draft.update(SecurityAdvisoryFields.toFields(draft.getCurrentContent()));

        assertTrue(text.endsWith("\n" + Res.get("noticeSigner.unmatchedAccounts.kept", "LATER|getIban|" + value)),
                text);
        assertTrue(draft.getSecurityAdvisory().isPresent());
    }

    // A PGP key signs outside of Bisq, so a security advisory with a new date would need another signature
    @Test
    void theSecurityAdvisoryStaysTheSameUntilItsEntriesChange() {
        SecurityAdvisoryDraft draft = new SecurityAdvisoryDraft(securityAdvisoryService, SecurityAdvisoryType.SOFTWARE);
        draft.update(STOP_BELOW_VERSION);
        SecurityAdvisory securityAdvisory = draft.getSecurityAdvisory().orElseThrow();

        draft.update(STOP_BELOW_VERSION);
        assertSame(securityAdvisory, draft.getSecurityAdvisory().orElseThrow());

        draft.update(Map.of());
        assertNotEquals(securityAdvisory, draft.getSecurityAdvisory().orElseThrow());
    }

    // For example while the node is not connected to the P2P network yet
    @Test
    void theSecurityAdvisoryStaysTheSameWhenItsPublicationIsRefused() {
        setCurrentSecurityAdvisory("id", new SoftwareSecurityAdvisory("", "", false, false, false, false, false));
        SecurityAdvisoryDraft draft = new SecurityAdvisoryDraft(securityAdvisoryService, SecurityAdvisoryType.SOFTWARE);
        draft.update(STOP_BELOW_VERSION);
        SecurityAdvisory securityAdvisory = draft.getSecurityAdvisory().orElseThrow();
        doThrow(new IllegalArgumentException("not connected")).when(securityAdvisoryService).publish(any(), any());

        assertEquals("not connected",
                assertThrows(IllegalArgumentException.class, () -> draft.publish(signedSecurityAdvisory)).getMessage());
        draft.update(STOP_BELOW_VERSION);

        assertSame(securityAdvisory, draft.getSecurityAdvisory().orElseThrow());
    }

    // The new security advisory also replaces the one which has arrived, so its signer has to see the changes and to sign again
    @Test
    void refersToTheSecurityAdvisoryWhichHasArrivedOnlyAfterARefusedPublication() {
        SecurityAdvisoryDraft draft = new SecurityAdvisoryDraft(securityAdvisoryService, SecurityAdvisoryType.SOFTWARE);
        draft.update(STOP_BELOW_VERSION);
        SecurityAdvisory securityAdvisory = draft.getSecurityAdvisory().orElseThrow();
        setCurrentSecurityAdvisory("other", new SoftwareSecurityAdvisory("", "", true, false, false, false, false));
        doThrow(new IllegalArgumentException()).when(securityAdvisoryService).publish(any(), any());

        assertThrows(IllegalArgumentException.class, () -> draft.publish(signedSecurityAdvisory));

        verify(securityAdvisoryService).publish(signedSecurityAdvisory, Optional.empty());
        assertEquals(Optional.empty(), draft.getSecurityAdvisory());
        assertTrue(draft.update(STOP_BELOW_VERSION).contains(Res.get("noticeSigner.field.DAO")));
        assertTrue(draft.getSecurityAdvisory().orElseThrow().getDate() > securityAdvisory.getDate());

        // The window says how many older security advisories of this node the publication has removed
        doReturn(2).when(securityAdvisoryService).publish(any(), any());
        assertEquals(2, draft.publish(signedSecurityAdvisory));
        verify(securityAdvisoryService).publish(signedSecurityAdvisory, Optional.of("other"));
    }

    @Test
    void warnsIfTheNodeHoldsNoSecurityAdvisoryOfTheType() {
        assertEquals(Optional.of(Res.get("noticeSigner.noCurrentNotice")),
                new SecurityAdvisoryDraft(securityAdvisoryService, SecurityAdvisoryType.SOFTWARE).getWarning());

        setCurrentSecurityAdvisory("id", new SoftwareSecurityAdvisory("", "", false, false, false, false, false));
        assertEquals(Optional.empty(), new SecurityAdvisoryDraft(securityAdvisoryService, SecurityAdvisoryType.SOFTWARE).getWarning());
    }

    // The held security advisory is one of an earlier run then, and another security advisory can have replaced it since
    @Test
    void warnsIfTheNodeHasNotAppliedTheDataOfThisRun() {
        setCurrentSecurityAdvisory("id", new SoftwareSecurityAdvisory("", "", false, false, false, false, false));
        when(securityAdvisoryService.hasInitialData()).thenReturn(false);

        assertEquals(Optional.of(Res.get("noticeSigner.noInitialData")),
                new SecurityAdvisoryDraft(securityAdvisoryService, SecurityAdvisoryType.SOFTWARE).getWarning());
    }

    private void setCurrentSecurityAdvisory(String id, SecurityAdvisoryContent content) {
        SecurityAdvisory securityAdvisory = securityAdvisory(content);
        when(securityAdvisoryService.getSecurityAdvisory(content.getType())).thenReturn(Optional.of(securityAdvisory));
        when(securityAdvisoryService.getSecurityAdvisoryId(content.getType())).thenReturn(Optional.of(id));
    }

    private SecurityAdvisory securityAdvisory(SecurityAdvisoryContent content) {
        return new SecurityAdvisory("BTC_REGTEST", ++date, content);
    }
}
