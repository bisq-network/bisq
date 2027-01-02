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

package bisq.core.securityadvisory;

import bisq.core.dao.governance.LogCapture;
import bisq.core.filter.PaymentAccountFilter;
import bisq.core.filter.PaymentAccountFilterMatcher;
import bisq.core.offer.TradeKind;
import bisq.core.proto.persistable.CorePersistenceProtoResolver;
import bisq.core.user.AutoConfirmSettings;
import bisq.core.user.Preferences;

import bisq.network.p2p.P2PService;
import bisq.network.p2p.storage.HashMapChangedListener;
import bisq.network.p2p.storage.P2PDataStorage;
import bisq.network.p2p.storage.payload.ProtectedStorageEntry;

import bisq.common.UserThread;
import bisq.common.config.Config;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.Sig;
import bisq.common.persistence.PersistenceManager;

import com.google.protobuf.ByteString;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.NODE_SECURITY_ADVISORY;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.accountFilter;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.signedSecurityAdvisory;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.signerKey;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.toSigner;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
public class SecurityAdvisoryDecisionServiceTest {
    private static final long NOW = TimeUnit.DAYS.toMillis(20_000);
    private static final SecurityAdvisoryEntry TRADER_A = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADER, "a.onion:9999");
    private static final SecurityAdvisoryEntry TRADER_B = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADER, "b.onion:9999");
    private static final SecurityAdvisoryEntry.Kind TRADE_STOP = SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION;
    private static final SecurityAdvisoryEntry.Kind DAO_STOP = SecurityAdvisoryEntry.Kind.DAO_BELOW_VERSION;

    private static final Set<TradeKind> ALL_TRADES = EnumSet.allOf(TradeKind.class);

    private final AutoConfirmSettings autoConfirmSettings = new AutoConfirmSettings(false, 5, 1, List.of(), "XMR");
    private final Preferences preferences = mock(Preferences.class);
    private final P2PService p2PService = mock(P2PService.class);
    private final KeyRing keyRing = mock(KeyRing.class);
    private final PersistenceManager<SecurityAdvisoryStore> persistenceManager = mock(PersistenceManager.class);
    private final Map<P2PDataStorage.ByteArray, ProtectedStorageEntry> dataMap = new HashMap<>();
    private SecurityAdvisoryService securityAdvisoryService;
    private SecurityAdvisoryDecisionService decisionService;
    private long date = NOW - 1000;
    private Executor previousExecutor;

    @BeforeEach
    void setUp() {
        // The security advisories which arrive within a task of the user thread apply after it
        previousExecutor = UserThread.getExecutor();
        UserThread.setExecutor(Runnable::run);
        when(p2PService.getDataMap()).thenReturn(dataMap);
        when(preferences.findAutoConfirmSettings("XMR")).thenReturn(Optional.of(autoConfirmSettings));
        when(keyRing.getSignatureKeyPair()).thenReturn(Sig.generateKeyPair());
        createServices();
        securityAdvisoryService.onAllServicesInitialized();
        decisionService.onAllServicesInitialized();
    }

    private void createServices() {
        securityAdvisoryService = new SecurityAdvisoryService(p2PService, keyRing, SecurityAdvisoryFixtures.SIGNERS, persistenceManager,
                Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC));
        decisionService = createDecisionService();
    }

    @AfterEach
    void tearDown() {
        UserThread.setExecutor(previousExecutor);
    }

    @Test
    void newTradesPauseWhileAnEntryWaits() {
        assertEquals(Set.of(), decisionService.getPausedTrades());

        receive(traders("a.onion:9999"));
        assertEquals(ALL_TRADES, decisionService.getPausedTrades());

        decisionService.setArrivalChoice(ArrivalChoice.PAUSE);
        assertEquals(ALL_TRADES, decisionService.getPausedTrades());

        decisionService.answer(List.of(TRADER_A), false);
        assertEquals(Set.of(), decisionService.getPausedTrades());
    }

    // A new kind needs a decision about the trades which it concerns
    @Test
    void anEntryPausesTheTradesWhichItConcerns() {
        autoConfirmSettings.setEnabled(true);
        for (SecurityAdvisoryEntry.Kind kind : SecurityAdvisoryEntry.Kind.values()) {
            Set<TradeKind> expected = switch (kind) {
                case TRADING, TRADE_BELOW_VERSION, TRADER, PAYMENT_ACCOUNT, API, DAO, DAO_BELOW_VERSION, MEDIATOR,
                     REFUND_AGENT -> ALL_TRADES;
                case BSQ_SWAP -> Set.of(TradeKind.BSQ_SWAP);
                case AUTO_CONF -> Set.of(TradeKind.XMR);
                case SEED_NODE, BTC_NODE, PRICE_RELAY_NODE -> Set.of();
            };
            assertEquals(expected, decisionService.getPausedTrades(List.of(new SecurityAdvisoryEntry(kind, "value"))),
                    kind.name());
        }
    }

    @Test
    void theWaitingEntriesPauseTogether() {
        autoConfirmSettings.setEnabled(true);
        SecurityAdvisoryEntry bsqSwap = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.BSQ_SWAP, "");
        receive(new SoftwareSecurityAdvisory("", "", false, true, false, true, false));
        assertEquals(Set.of(TradeKind.BSQ_SWAP, TradeKind.XMR), decisionService.getPausedTrades());

        decisionService.answer(List.of(bsqSwap), true);
        assertEquals(Set.of(TradeKind.XMR), decisionService.getPausedTrades());

        receive(new NodeSecurityAdvisory(List.of(), List.of(), List.of("s.onion:1"), List.of("b.onion:1"), List.of("p")));
        assertEquals(Set.of(TradeKind.XMR), decisionService.getPausedTrades());
    }

    // Without the auto-confirmation, its problem does not concern the user
    @Test
    void aWaitingStopOfTheAutoConfirmationPausesXmrTradesOnlyWhileItIsEnabled() {
        receive(new SoftwareSecurityAdvisory("", "", false, false, false, true, false));
        assertEquals(Set.of(), decisionService.getPausedTrades());
        AtomicInteger changes = new AtomicInteger();
        decisionService.addListener(changes::incrementAndGet);

        autoConfirmSettings.setEnabled(true);
        assertEquals(Set.of(TradeKind.XMR), decisionService.getPausedTrades());
        assertEquals(1, changes.get());

        autoConfirmSettings.setEnabled(false);
        assertEquals(Set.of(), decisionService.getPausedTrades());
        assertEquals(2, changes.get());
    }

    @Test
    void theLogNamesTheTradesWhichPause() {
        List<String> messages = LogCapture.captureMessages(SecurityAdvisoryDecisionService.class,
                () -> receive(new SoftwareSecurityAdvisory("", "", false, true, false, false, false)));
        assertTrue(messages.get(0).endsWith("Trades paused until you respond: [BSQ_SWAP]."),
                messages.get(0));

        messages = LogCapture.captureMessages(SecurityAdvisoryDecisionService.class, () -> receive(
                new NodeSecurityAdvisory(List.of(), List.of(), List.of("s.onion:1"), List.of(), List.of())));
        assertTrue(messages.get(0).contains("This advisory does not pause trading while you decide."), messages.get(0));
    }

    // The node selects its seed and Bitcoin nodes at the start
    @Test
    void theLogSaysThatAnAcceptedSeedOrBitcoinNodeNeedsARestart() {
        NodeSecurityAdvisory seedNode = new NodeSecurityAdvisory(List.of(), List.of(), List.of("s.onion:1"), List.of(), List.of());
        NodeSecurityAdvisory bitcoinNode = new NodeSecurityAdvisory(List.of(), List.of(), List.of(), List.of("b.onion:1"), List.of());
        NodeSecurityAdvisory others = new NodeSecurityAdvisory(List.of("m.onion:1"), List.of("r.onion:1"), List.of(), List.of(), List.of("p"));

        assertTrue(logOf(() -> receive(seedNode)).endsWith("exclude the listed default seed nodes and Bitcoin nodes."));
        assertTrue(logOf(() -> decisionService.answer(decisionService.getEntries(SecurityAdvisoryType.NODE), true))
                .endsWith("exclude the listed default seed nodes and Bitcoin nodes."));
        assertTrue(logOf(() -> receive(bitcoinNode)).endsWith("exclude the listed default seed nodes and Bitcoin nodes."));
        assertFalse(logOf(() -> receive(others)).contains("Restart Bisq after accepting"));

        decisionService.setArrivalChoice(ArrivalChoice.ACCEPT);
        assertTrue(logOf(() -> receive(bitcoinNode)).endsWith("exclude the listed default seed nodes and Bitcoin nodes."));
        decisionService.setArrivalChoice(ArrivalChoice.REJECT);
        assertFalse(logOf(() -> receive(bitcoinNode)).contains("Restart Bisq after accepting"));
    }

    private static String logOf(Runnable action) {
        return String.join("\n", LogCapture.captureMessages(SecurityAdvisoryDecisionService.class, action));
    }

    // The automatic answer is not stored, so it changes with the choice
    @Test
    void theArrivalChoiceAnswersTheEntriesWhichTheUserHasNotAnswered() {
        receive(traders("a.onion:9999", "b.onion:9999"));
        decisionService.answer(List.of(TRADER_A), false);

        decisionService.setArrivalChoice(ArrivalChoice.ACCEPT);
        assertEquals(List.of("b.onion:9999"), decisionService.getAppliedValues(SecurityAdvisoryEntry.Kind.TRADER));
        assertEquals(List.of(), decisionService.getPendingSecurityAdvisories());
        assertEquals(Set.of(), decisionService.getPausedTrades());
        receive(traders("b.onion:9999", "c.onion:9999"));
        assertEquals(List.of("b.onion:9999", "c.onion:9999"),
                decisionService.getAppliedValues(SecurityAdvisoryEntry.Kind.TRADER));

        decisionService.setArrivalChoice(ArrivalChoice.REJECT);
        assertEquals(List.of(), decisionService.getAppliedValues(SecurityAdvisoryEntry.Kind.TRADER));
        assertEquals(List.of(), decisionService.getPendingSecurityAdvisories());
        assertEquals(Set.of(), decisionService.getPausedTrades());
        assertFalse(decisionService.hasAnswers());

        decisionService.setArrivalChoice(ArrivalChoice.PAUSE);
        assertEquals(List.of(), decisionService.getAppliedValues(SecurityAdvisoryEntry.Kind.TRADER));
        assertEquals(2, decisionService.getPendingEntries(SecurityAdvisoryType.TRADE).size());
        assertEquals(ALL_TRADES, decisionService.getPausedTrades());
    }

    @Test
    void anAcceptedPaymentAccountOfTheArrivalChoiceIsBanned() {
        receive(new TradeSecurityAdvisory(List.of(), List.of(accountFilter("DE1"))));
        assertEquals(List.of(), decisionService.getBannedPaymentAccounts());

        decisionService.setArrivalChoice(ArrivalChoice.ACCEPT);
        assertEquals(List.of(accountFilter("DE1")), decisionService.getBannedPaymentAccounts());
    }

    // The user has agreed to stop until they have updated, and only their own answer ends that
    @Test
    void anAutomaticRejectionDoesNotEndAStopWhichTheUserHasAcceptedForAnotherVersion() {
        receive(stopsBelow("99.0.0"));
        decisionService.answer(List.of(new SecurityAdvisoryEntry(TRADE_STOP, "99.0.0")), true);
        decisionService.setArrivalChoice(ArrivalChoice.REJECT);

        receive(stopsBelow("99.0.1"));

        assertTrue(decisionService.isApplied(TRADE_STOP));
        assertFalse(decisionService.isApplied(DAO_STOP));
        assertEquals(List.of(new SecurityAdvisoryEntry(TRADE_STOP, "99.0.1")),
                decisionService.getStopsWhichGoOn(decisionService.getEntries(SecurityAdvisoryType.SOFTWARE)));
    }

    @Test
    void informsOnceAboutTheEntriesWithAnAutomaticAnswer() {
        receive(traders("a.onion:9999", "b.onion:9999"));
        decisionService.answer(List.of(TRADER_A), false);
        assertEquals(List.of(), decisionService.getSecurityAdvisoriesToInformAbout());

        decisionService.setArrivalChoice(ArrivalChoice.ACCEPT);
        assertEquals(List.of(List.of(TRADER_B)),
                decisionService.getSecurityAdvisoriesToInformAbout().stream().map(PendingSecurityAdvisory::entries).toList());

        clearInvocations(persistenceManager);
        decisionService.onInformationOpened(decisionService.getSecurityAdvisoriesToInformAbout().get(0));
        decisionService.onInformationClosed();
        assertEquals(List.of(), decisionService.getSecurityAdvisoriesToInformAbout());
        verify(persistenceManager).requestPersistence();
        assertEquals(List.of("b.onion:9999"), decisionService.getAppliedValues(SecurityAdvisoryEntry.Kind.TRADER));

        // The signers withdraw the entry and add it again
        receive(traders());
        receive(traders("b.onion:9999"));
        assertEquals(1, decisionService.getSecurityAdvisoriesToInformAbout().size());
    }

    @Test
    void closingAnOlderWindowOnlyCoversContinuouslyListedEntries() {
        decisionService.setArrivalChoice(ArrivalChoice.ACCEPT);
        receive(traders("a.onion:9999", "b.onion:9999"));
        decisionService.onInformationOpened(decisionService.getSecurityAdvisoriesToInformAbout().get(0));

        receive(traders("a.onion:9999"));
        receive(traders("a.onion:9999", "b.onion:9999"));
        decisionService.onInformationClosed();

        assertEquals(List.of(List.of(TRADER_B)),
                decisionService.getSecurityAdvisoriesToInformAbout().stream().map(PendingSecurityAdvisory::entries).toList());
    }

    @Test
    void theOptionOverridesTheStoredArrivalChoice() {
        decisionService.setArrivalChoice(ArrivalChoice.PAUSE);
        receive(traders("a.onion:9999"));

        SecurityAdvisoryDecisionService accept = createDecisionService("--onNotice=accept");
        assertEquals(Optional.of(ArrivalChoice.ACCEPT), accept.getArrivalChoice());
        assertTrue(accept.isArrivalChoiceSetByOption());
        assertEquals(Set.of(), accept.getPausedTrades());
        assertTrue(accept.isApplied(SecurityAdvisoryEntry.Kind.TRADER));
        assertFalse(createDecisionService("--onNotice=Reject").isApplied(SecurityAdvisoryEntry.Kind.TRADER));

        decisionService.setArrivalChoice(ArrivalChoice.ACCEPT);
        assertEquals(ALL_TRADES, createDecisionService("--onNotice=pause").getPausedTrades());
        assertFalse(decisionService.isArrivalChoiceSetByOption());
    }

    @Test
    void theLogNamesTheAutomaticAnswer() {
        decisionService.setArrivalChoice(ArrivalChoice.REJECT);

        List<String> messages = LogCapture.captureMessages(SecurityAdvisoryDecisionService.class,
                () -> receive(traders("a.onion:9999")));

        assertEquals(1, messages.size(), messages.toString());
        assertTrue(messages.get(0).contains("was declined automatically"), messages.get(0));
        assertTrue(messages.get(0).contains("{TRADER=1}"), messages.get(0));

        decisionService.setArrivalChoice(ArrivalChoice.ACCEPT);
        messages = LogCapture.captureMessages(SecurityAdvisoryDecisionService.class, () -> receive(stopsBelow("99.0.0")));

        assertEquals(1, messages.size(), messages.toString());
        assertTrue(messages.get(0).contains("was accepted automatically"), messages.get(0));
        assertTrue(messages.get(0).contains("99.0.0"), messages.get(0));
    }

    @Test
    void theBanListAppliesUntilTheUserRejectsIt() {
        assertTrue(decisionService.isBanListApplied());
        assertEquals(Optional.empty(), decisionService.getBanListAccepted());

        decisionService.setBanListAccepted(false);
        assertFalse(decisionService.isBanListApplied());

        decisionService.setBanListAccepted(true);
        assertTrue(decisionService.isBanListApplied());
    }

    @Test
    void onlyAcceptedEntriesApply() {
        receive(traders("a.onion:9999", "b.onion:9999"));
        assertEquals(List.of(), decisionService.getAppliedValues(SecurityAdvisoryEntry.Kind.TRADER));

        decisionService.answer(List.of(TRADER_A), true);
        decisionService.answer(List.of(TRADER_B), false);

        assertEquals(List.of("a.onion:9999"), decisionService.getAppliedValues(SecurityAdvisoryEntry.Kind.TRADER));
        assertTrue(decisionService.isApplied(SecurityAdvisoryEntry.Kind.TRADER));
        assertFalse(decisionService.isApplied(SecurityAdvisoryEntry.Kind.MEDIATOR));
    }

    @Test
    void aNewerSecurityAdvisoryAsksOnlyAboutItsNewEntries() {
        receive(traders("a.onion:9999"));
        decisionService.answer(List.of(TRADER_A), true);

        receive(traders("a.onion:9999", "b.onion:9999"));

        assertEquals(List.of(TRADER_B), decisionService.getPendingEntries(SecurityAdvisoryType.TRADE));
        assertEquals(List.of("a.onion:9999"), decisionService.getAppliedValues(SecurityAdvisoryEntry.Kind.TRADER));
    }

    // The user sees the newest security advisory first, whatever its type is
    @Test
    void listsTheSecurityAdvisoriesWhichWaitWithTheirSignersTheNewestOneFirst() {
        assertEquals(List.of(), decisionService.getPendingSecurityAdvisories());

        receive(new SoftwareSecurityAdvisory("99.0.0", "", false, false, false, false, false));
        receive(NODE_SECURITY_ADVISORY);
        receive(traders("a.onion:9999"));
        assertEquals(List.of(SecurityAdvisoryType.TRADE, SecurityAdvisoryType.NODE, SecurityAdvisoryType.SOFTWARE), getPendingTypes());

        receive(new SoftwareSecurityAdvisory("99.0.1", "", false, false, false, false, false));
        assertEquals(List.of(SecurityAdvisoryType.SOFTWARE, SecurityAdvisoryType.TRADE, SecurityAdvisoryType.NODE), getPendingTypes());
        PendingSecurityAdvisory newest = decisionService.getPendingSecurityAdvisories().get(0);
        assertEquals(new PendingSecurityAdvisory(SecurityAdvisoryType.SOFTWARE,
                newest.id(),
                date - 1,
                toSigner(signerKey(SecurityAdvisoryType.SOFTWARE)),
                List.of(new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, "99.0.1"))), newest);

        // An answered security advisory does not wait, and of a security advisory only the entries without an answer wait
        decisionService.answer(newest.entries(), true);
        decisionService.answer(List.of(TRADER_A), false);
        receive(traders("a.onion:9999", "b.onion:9999"));
        assertEquals(List.of(SecurityAdvisoryType.TRADE, SecurityAdvisoryType.NODE), getPendingTypes());
        assertEquals(List.of(TRADER_B), decisionService.getPendingSecurityAdvisories().get(0).entries());
    }

    // Otherwise an answer could concern entries which were not shown with the ID
    @Test
    void theIdChangesWithTheEntriesWhichWait() {
        receive(traders("a.onion:9999", "b.onion:9999"));
        String idOfBoth = decisionService.getPendingSecurityAdvisories().get(0).id();

        decisionService.answer(List.of(TRADER_A), true);
        String idOfOne = decisionService.getPendingSecurityAdvisories().get(0).id();
        assertNotEquals(idOfBoth, idOfOne);

        decisionService.withdrawAnswers();
        assertEquals(idOfBoth, decisionService.getPendingSecurityAdvisories().get(0).id());

        // The same entries of a newer security advisory
        receive(traders("a.onion:9999", "b.onion:9999"));
        assertNotEquals(idOfBoth, decisionService.getPendingSecurityAdvisories().get(0).id());
    }

    @Test
    void aFailingListenerDoesNotKeepTheOthersFromAChange() {
        AtomicInteger changes = new AtomicInteger();
        decisionService.addListener(() -> {
            throw new IllegalStateException("test");
        });
        decisionService.addListener(changes::incrementAndGet);
        receive(traders("a.onion:9999"));
        assertEquals(1, changes.get());

        decisionService.answer(List.of(TRADER_A), true);

        assertEquals(2, changes.get());
        assertEquals(Optional.of(true), decisionService.getAnswer(TRADER_A));
    }

    private List<SecurityAdvisoryType> getPendingTypes() {
        return decisionService.getPendingSecurityAdvisories().stream().map(PendingSecurityAdvisory::type).toList();
    }

    @Test
    void anEntryWhichTheSignersWithdrawAndAddAgainIsAskedAgain() {
        receive(traders("a.onion:9999"));
        decisionService.answer(List.of(TRADER_A), false);

        receive(traders());
        receive(traders("a.onion:9999"));

        assertEquals(List.of(TRADER_A), decisionService.getPendingEntries(SecurityAdvisoryType.TRADE));
    }

    // The signers can have ended the stop and used it again for another problem while the node was offline
    @Test
    void aNewerSecurityAdvisoryAsksAgainAboutARejectedStopWithoutAVersion() {
        SecurityAdvisoryEntry version = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, "99.0.0");
        SecurityAdvisoryEntry bsqSwap = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.BSQ_SWAP, "");
        SecurityAdvisoryEntry autoConf = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.AUTO_CONF, "");
        receive(new SoftwareSecurityAdvisory("99.0.0", "", false, true, false, true, false));
        decisionService.answer(List.of(version, bsqSwap), false);
        decisionService.answer(List.of(autoConf), true);

        // As after a restart without a newer security advisory
        decisionService.onAllServicesInitialized();
        assertEquals(List.of(), decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE));
        receive(traders("a.onion:9999"));
        assertEquals(List.of(), decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE));

        receive(new SoftwareSecurityAdvisory("99.0.0", "", false, true, false, true, false));

        assertEquals(List.of(bsqSwap), decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE));
        assertEquals(Optional.of(false), decisionService.getAnswer(version));
        assertTrue(decisionService.isApplied(SecurityAdvisoryEntry.Kind.AUTO_CONF));
    }

    // The stop can be for another problem than the one about which the window has informed
    @Test
    void aNewerSecurityAdvisoryInformsAgainAboutAStopWithoutAVersion() {
        SecurityAdvisoryEntry version = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, "99.0.0");
        SecurityAdvisoryEntry bsqSwap = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.BSQ_SWAP, "");
        decisionService.setArrivalChoice(ArrivalChoice.REJECT);
        receive(new SoftwareSecurityAdvisory("99.0.0", "", false, true, false, false, false));
        decisionService.onInformationOpened(decisionService.getSecurityAdvisoriesToInformAbout().get(0));
        decisionService.onInformationClosed();
        assertEquals(List.of(), decisionService.getSecurityAdvisoriesToInformAbout());

        receive(new SoftwareSecurityAdvisory("99.0.0", "", false, true, false, false, false));

        assertEquals(List.of(List.of(bsqSwap)),
                decisionService.getSecurityAdvisoriesToInformAbout().stream().map(PendingSecurityAdvisory::entries).toList());
    }

    // Closing an older information window after a newer software security advisory has arrived must not hide the newer stop
    @Test
    void closingAnOlderInformationSecurityAdvisoryDoesNotSuppressANewerStopWithoutAVersion() {
        SecurityAdvisoryEntry bsqSwap = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.BSQ_SWAP, "");
        for (ArrivalChoice choice : List.of(ArrivalChoice.ACCEPT, ArrivalChoice.REJECT)) {
            createServices();
            securityAdvisoryService.onAllServicesInitialized();
            decisionService.onAllServicesInitialized();
            decisionService.setArrivalChoice(choice);
            receive(new SoftwareSecurityAdvisory("99.0.0", "", false, true, false, false, false));
            decisionService.onInformationOpened(decisionService.getSecurityAdvisoriesToInformAbout().get(0));

            receive(new SoftwareSecurityAdvisory("99.0.0", "", false, true, false, false, false));
            decisionService.onInformationClosed();

            assertEquals(List.of(List.of(bsqSwap)),
                    decisionService.getSecurityAdvisoriesToInformAbout().stream().map(PendingSecurityAdvisory::entries).toList(),
                    choice.name());
        }
    }

    // The user can have answered by mistake
    @Test
    void asksAgainAboutAllEntriesWhenTheUserWithdrawsTheAnswers() {
        assertFalse(decisionService.hasAnswers());
        receive(traders("a.onion:9999", "b.onion:9999"));
        decisionService.answer(List.of(TRADER_A), true);
        decisionService.answer(List.of(TRADER_B), false);
        assertTrue(decisionService.hasAnswers());
        AtomicInteger changes = new AtomicInteger();
        decisionService.addListener(changes::incrementAndGet);

        decisionService.withdrawAnswers();

        assertFalse(decisionService.hasAnswers());
        assertEquals(List.of(TRADER_A, TRADER_B), decisionService.getPendingEntries(SecurityAdvisoryType.TRADE));
        assertEquals(List.of(), decisionService.getAppliedValues(SecurityAdvisoryEntry.Kind.TRADER));
        assertEquals(ALL_TRADES, decisionService.getPausedTrades());
        assertEquals(1, changes.get());
    }

    @Test
    void anAnswerCountsOnlyForEntriesOfTheCurrentSecurityAdvisories() {
        receive(traders("a.onion:9999"));
        List<SecurityAdvisoryEntry> seen = decisionService.getPendingEntries(SecurityAdvisoryType.TRADE);
        receive(traders("b.onion:9999"));

        decisionService.answer(seen, true);

        assertEquals(List.of(TRADER_B), decisionService.getPendingEntries(SecurityAdvisoryType.TRADE));
        assertEquals(List.of(), decisionService.getAppliedValues(SecurityAdvisoryEntry.Kind.TRADER));
        receive(traders("a.onion:9999", "b.onion:9999"));
        assertEquals(List.of(TRADER_A, TRADER_B), decisionService.getPendingEntries(SecurityAdvisoryType.TRADE));
    }

    @Test
    void aStopBelowAVersionConcernsOnlyOlderVersions() {
        receive(new SoftwareSecurityAdvisory("0.0.1", "0.0.1", false, false, false, false, false));
        assertEquals(List.of(), decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE));
        assertEquals(Set.of(), decisionService.getPausedTrades());

        receive(new SoftwareSecurityAdvisory("99.0.0", "", false, true, false, false, false));
        assertEquals(List.of(new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, "99.0.0"),
                        new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.BSQ_SWAP, "")),
                decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE));
    }

    // The signers change only the version, for example because the release with the correction gets another number
    @Test
    void anAcceptedStopBelowAVersionGoesOnWhileItsNewVersionWaits() {
        receive(stopsBelow("99.0.0"));
        decisionService.answer(decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE), true);

        receive(stopsBelow("99.0.1"));

        assertEquals(List.of(new SecurityAdvisoryEntry(TRADE_STOP, "99.0.1"), new SecurityAdvisoryEntry(DAO_STOP, "99.0.1")),
                decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE));
        assertTrue(decisionService.isApplied(TRADE_STOP));
        assertTrue(decisionService.isApplied(DAO_STOP));

        // As after a restart
        decisionService.onAllServicesInitialized();
        assertTrue(decisionService.isApplied(TRADE_STOP));
        assertTrue(decisionService.isApplied(DAO_STOP));
    }

    @Test
    void theAnswerAboutTheNewVersionReplacesTheOneAboutTheEarlierVersion() {
        receive(stopsBelow("99.0.0"));
        decisionService.answer(decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE), true);
        receive(stopsBelow("99.0.1"));

        decisionService.answer(List.of(new SecurityAdvisoryEntry(TRADE_STOP, "99.0.1")), false);
        decisionService.answer(List.of(new SecurityAdvisoryEntry(DAO_STOP, "99.0.1")), true);

        assertFalse(decisionService.isApplied(TRADE_STOP));
        assertTrue(decisionService.isApplied(DAO_STOP));
        assertEquals(Optional.empty(), decisionService.getAnswer(new SecurityAdvisoryEntry(TRADE_STOP, "99.0.0")));
        assertEquals(Optional.empty(), decisionService.getAnswer(new SecurityAdvisoryEntry(DAO_STOP, "99.0.0")));

        // The rejected stop does not apply again with the next version, the accepted one goes on
        receive(stopsBelow("99.0.2"));
        assertFalse(decisionService.isApplied(TRADE_STOP));
        assertTrue(decisionService.isApplied(DAO_STOP));
    }

    @Test
    void onlyAnAcceptedStopOfTheSameKindGoesOn() {
        receive(stopsBelow("99.0.0"));
        decisionService.answer(List.of(new SecurityAdvisoryEntry(TRADE_STOP, "99.0.0")), true);
        decisionService.answer(List.of(new SecurityAdvisoryEntry(DAO_STOP, "99.0.0")), false);

        receive(stopsBelow("99.0.1"));

        assertTrue(decisionService.isApplied(TRADE_STOP));
        assertFalse(decisionService.isApplied(DAO_STOP));
    }

    // In an emergency the signers stop a feature on all versions, and below the version with the correction once it is
    // available. Another problem can need the change back.
    @ParameterizedTest
    @EnumSource(names = {"TRADING", "DAO"})
    void anAcceptedStopGoesOnWhileItsChangeFromOrToAllVersionsWaits(SecurityAdvisoryEntry.Kind stopOnAllVersions) {
        boolean isTrading = stopOnAllVersions == SecurityAdvisoryEntry.Kind.TRADING;
        SecurityAdvisoryEntry.Kind stopBelowVersion = isTrading ? TRADE_STOP : DAO_STOP;
        SecurityAdvisoryContent onAllVersions = new SoftwareSecurityAdvisory("", "", !isTrading, false, false, false, isTrading);
        SecurityAdvisoryContent belowVersion = new SoftwareSecurityAdvisory(isTrading ? "99.0.0" : "", isTrading ? "" : "99.0.0",
                false, false, false, false, false);

        receive(onAllVersions);
        decisionService.answer(onAllVersions.getEntries(), true);
        receive(belowVersion);
        assertEquals(belowVersion.getEntries(), decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE));
        assertEquals(belowVersion.getEntries(), decisionService.getStopsWhichGoOn(belowVersion.getEntries()));
        assertTrue(decisionService.isApplied(stopBelowVersion));
        assertFalse(decisionService.isApplied(stopOnAllVersions));
        // As after a restart
        decisionService.onAllServicesInitialized();
        assertTrue(decisionService.isApplied(stopBelowVersion));

        decisionService.answer(belowVersion.getEntries(), true);
        receive(onAllVersions);
        assertEquals(onAllVersions.getEntries(), decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE));
        assertEquals(onAllVersions.getEntries(), decisionService.getStopsWhichGoOn(onAllVersions.getEntries()));
        assertTrue(decisionService.isApplied(stopOnAllVersions));

        // The answer about the new stop ends the accepted one
        decisionService.answer(onAllVersions.getEntries(), false);
        assertFalse(decisionService.isApplied(stopOnAllVersions));
        assertEquals(Map.of(onAllVersions.getEntries().get(0).getKey(), false),
                securityAdvisoryService.getChoices().getAnswerByEntry());
    }

    // The accepted stop applies by its own answer, and a rejection of the other one would not lift it
    @Test
    void aStopWhichTheSecurityAdvisoryStillContainsIsNotHeldOver() {
        SecurityAdvisoryEntry onAllVersions = new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.TRADING, "");
        SecurityAdvisoryEntry belowVersion = new SecurityAdvisoryEntry(TRADE_STOP, "99.0.0");
        receive(new SoftwareSecurityAdvisory("99.0.0", "", false, false, false, false, false));
        decisionService.answer(List.of(belowVersion), true);

        receive(new SoftwareSecurityAdvisory("99.0.0", "", false, false, false, false, true));
        assertEquals(List.of(), decisionService.getStopsWhichGoOn(List.of(onAllVersions)));
        assertFalse(decisionService.isApplied(SecurityAdvisoryEntry.Kind.TRADING));
        assertTrue(decisionService.isApplied(TRADE_STOP));

        decisionService.answer(List.of(onAllVersions), false);
        assertTrue(decisionService.isApplied(TRADE_STOP));
    }

    // The update to the version with the correction ends the stop, without another question
    @Test
    void theStopOnAllVersionsEndsOnTheVersionWhichTheSignersRequireNext() {
        receive(new SoftwareSecurityAdvisory("", "", false, false, false, false, true));
        decisionService.answer(decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE), true);
        assertTrue(decisionService.isApplied(SecurityAdvisoryEntry.Kind.TRADING));

        // This node has the version already
        receive(new SoftwareSecurityAdvisory("0.0.1", "", false, false, false, false, false));

        assertFalse(decisionService.isApplied(SecurityAdvisoryEntry.Kind.TRADING));
        assertFalse(decisionService.isApplied(TRADE_STOP));
        assertFalse(decisionService.hasAnswers());
        assertEquals(Set.of(), decisionService.getPausedTrades());
    }

    // Trading and the DAO are two features
    @Test
    void anAcceptedStopOfAnotherFeatureDoesNotGoOn() {
        receive(new SoftwareSecurityAdvisory("", "", false, true, false, false, true));
        decisionService.answer(decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE), true);

        receive(new SoftwareSecurityAdvisory("", "99.0.0", false, false, true, false, false));

        assertFalse(decisionService.isApplied(DAO_STOP));
        assertFalse(decisionService.isApplied(SecurityAdvisoryEntry.Kind.API));
        assertFalse(decisionService.hasAnswers());
    }

    // The window and the log tell the user that such a stop stays in force until the answer
    @Test
    void namesTheStopsWhichGoOnWhileTheirNewVersionWaits() {
        receive(stopsBelow("99.0.0"));
        assertEquals(List.of(),
                decisionService.getStopsWhichGoOn(decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE)));
        decisionService.answer(List.of(new SecurityAdvisoryEntry(TRADE_STOP, "99.0.0")), true);
        decisionService.answer(List.of(new SecurityAdvisoryEntry(DAO_STOP, "99.0.0")), false);

        receive(stopsBelow("99.0.1"));

        List<SecurityAdvisoryEntry> pendingEntries = decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE);
        assertEquals(List.of(new SecurityAdvisoryEntry(TRADE_STOP, "99.0.1"), new SecurityAdvisoryEntry(DAO_STOP, "99.0.1")),
                pendingEntries);
        assertEquals(List.of(new SecurityAdvisoryEntry(TRADE_STOP, "99.0.1")), decisionService.getStopsWhichGoOn(pendingEntries));

        // An accepted entry applies by its own answer
        decisionService.answer(pendingEntries, true);
        assertEquals(List.of(), decisionService.getStopsWhichGoOn(pendingEntries));
    }

    @Test
    void anAcceptedStopBelowAVersionEndsWhenNoSecurityAdvisoryContainsItAnyMore() {
        receive(stopsBelow("99.0.0"));
        decisionService.answer(decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE), true);

        // This node has the version already
        receive(stopsBelow("0.0.1"));
        assertFalse(decisionService.isApplied(TRADE_STOP));
        assertFalse(decisionService.isApplied(DAO_STOP));
        assertFalse(decisionService.hasAnswers());

        // A stop which the signers add again does not apply before the user has accepted it
        receive(stopsBelow("99.0.1"));
        assertFalse(decisionService.isApplied(TRADE_STOP));
        assertFalse(decisionService.isApplied(DAO_STOP));
    }

    @Test
    void theWithdrawnAnswersEndAStopWhoseNewVersionWaits() {
        receive(stopsBelow("99.0.0"));
        decisionService.answer(decisionService.getPendingEntries(SecurityAdvisoryType.SOFTWARE), true);
        receive(stopsBelow("99.0.1"));

        decisionService.withdrawAnswers();

        assertFalse(decisionService.isApplied(TRADE_STOP));
        assertFalse(decisionService.isApplied(DAO_STOP));
    }

    // The user has updated to the version which they accepted the stop for
    @Test
    void aStopBelowAVersionWhichTheNodeHasReachedDoesNotGoOn() {
        securityAdvisoryService.getChoices().getAnswerByEntry().put(new SecurityAdvisoryEntry(TRADE_STOP, "0.0.1").getKey(), true);
        securityAdvisoryService.getChoices().getAnswerByEntry().put(new SecurityAdvisoryEntry(DAO_STOP, "no version").getKey(), true);

        receive(stopsBelow("99.0.0"));

        assertFalse(decisionService.isApplied(TRADE_STOP));
        assertFalse(decisionService.isApplied(DAO_STOP));
        assertFalse(decisionService.hasAnswers());
    }

    // Only a stop below a version is one thing which the signers ask for with changing values
    @Test
    void anAcceptedEntryOfAnotherKindDoesNotGoOn() {
        receive(new NodeSecurityAdvisory(List.of(), List.of(), List.of(), List.of(), List.of("99.0.0")));
        decisionService.answer(decisionService.getPendingEntries(SecurityAdvisoryType.NODE), true);

        receive(new NodeSecurityAdvisory(List.of(), List.of(), List.of(), List.of(), List.of("99.0.1")));

        assertEquals(List.of(), decisionService.getAppliedValues(SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE));
        assertFalse(decisionService.hasAnswers());
    }

    @Test
    void anAcceptedEntryAppliesOnlyForItsKind() {
        receive(NODE_SECURITY_ADVISORY);
        decisionService.answer(decisionService.getPendingEntries(SecurityAdvisoryType.NODE), true);
        receive(new SoftwareSecurityAdvisory("", "", false, true, false, true, false));
        decisionService.answer(List.of(new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.AUTO_CONF, "")), true);
        decisionService.answer(List.of(new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.BSQ_SWAP, "")), false);

        assertEquals(List.of("seed.onion:8000"), decisionService.getAppliedValues(SecurityAdvisoryEntry.Kind.SEED_NODE));
        assertEquals(List.of("pricenode"), decisionService.getAppliedValues(SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE));
        assertTrue(decisionService.isApplied(SecurityAdvisoryEntry.Kind.AUTO_CONF));
        assertFalse(decisionService.isApplied(SecurityAdvisoryEntry.Kind.BSQ_SWAP));
        assertFalse(decisionService.isApplied(SecurityAdvisoryEntry.Kind.API));
    }

    // The node can have dropped the stored security advisory of an answer at the start, for example as its signer left the release
    @Test
    void dropsTheAnswersAboutEntriesOfNoSecurityAdvisoryAtTheStart() {
        receive(traders("b.onion:9999"));
        decisionService.answer(List.of(TRADER_B), true);
        clearInvocations(persistenceManager);
        decisionService.onAllServicesInitialized();
        verify(persistenceManager, never()).requestPersistence();
        securityAdvisoryService.getChoices().getAnswerByEntry().put(TRADER_A.getKey(), true);

        decisionService.onAllServicesInitialized();

        assertEquals(Optional.empty(), decisionService.getAnswer(TRADER_A));
        assertEquals(Optional.of(true), decisionService.getAnswer(TRADER_B));
        verify(persistenceManager).requestPersistence();
        receive(traders("a.onion:9999"));
        assertEquals(List.of(), decisionService.getAppliedValues(SecurityAdvisoryEntry.Kind.TRADER));
    }

    @Test
    void savesEachDecision() {
        receive(traders("a.onion:9999"));
        clearInvocations(persistenceManager);

        decisionService.answer(List.of(TRADER_A), true);
        verify(persistenceManager).requestPersistence();

        decisionService.setArrivalChoice(ArrivalChoice.ACCEPT);
        decisionService.setBanListAccepted(false);
        decisionService.withdrawAnswers();
        verify(persistenceManager, times(4)).requestPersistence();
    }

    @Test
    void appliesOnlyTheAcceptedPaymentAccounts() {
        TradeSecurityAdvisory tradeSecurityAdvisory = new TradeSecurityAdvisory(List.of(),
                List.of(accountFilter("DE1"), accountFilter("DE2"), accountFilter("DE3")));
        receive(tradeSecurityAdvisory);

        decisionService.answer(List.of(SecurityAdvisoryEntry.of(accountFilter("DE1"))), true);
        decisionService.answer(List.of(SecurityAdvisoryEntry.of(accountFilter("DE2"))), false);

        assertEquals(List.of(accountFilter("DE1")), decisionService.getBannedPaymentAccounts());
    }

    // For example an answer which another version has stored
    @Test
    void appliesNoAccountWhichItsFieldDoesNotIdentify() {
        PaymentAccountFilter bank = new PaymentAccountFilter("SEPA", "getBic",
                PaymentAccountFilterMatcher.hashValue("SEPA", "getBic", "COBADEFFXXX"));
        receive(new TradeSecurityAdvisory(List.of(), List.of(bank)));

        assertEquals(List.of(), decisionService.getPendingSecurityAdvisories());
        decisionService.answer(List.of(SecurityAdvisoryEntry.of(bank)), true);
        assertFalse(decisionService.hasAnswers());

        securityAdvisoryService.getChoices().getAnswerByEntry().put(SecurityAdvisoryEntry.of(bank).getKey(), true);
        assertEquals(List.of(), decisionService.getBannedPaymentAccounts());
    }

    @Test
    void entriesOfANodeSecurityAdvisory() {
        receive(NODE_SECURITY_ADVISORY);

        assertEquals(List.of(new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.MEDIATOR, "mediator.onion:9999"),
                        new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.REFUND_AGENT, "refundagent.onion:9999"),
                        new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.SEED_NODE, "seed.onion:8000"),
                        new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.BTC_NODE, "btcnode.onion:8333"),
                        new SecurityAdvisoryEntry(SecurityAdvisoryEntry.Kind.PRICE_RELAY_NODE, "pricenode")),
                decisionService.getPendingEntries(SecurityAdvisoryType.NODE));
    }

    @Test
    void tellsListenersAboutSecurityAdvisoriesAndDecisions() {
        AtomicInteger changes = new AtomicInteger();
        decisionService.addListener(changes::incrementAndGet);

        receive(traders("a.onion:9999"));
        decisionService.answer(List.of(TRADER_A), true);
        decisionService.setArrivalChoice(ArrivalChoice.ACCEPT);

        assertEquals(3, changes.get());
    }

    @Test
    void persistsTheChoices() {
        receive(traders("a.onion:9999", "b.onion:9999"));
        decisionService.setArrivalChoice(ArrivalChoice.ACCEPT);
        decisionService.setBanListAccepted(false);
        decisionService.answer(List.of(TRADER_B), false);
        decisionService.onInformationOpened(decisionService.getSecurityAdvisoriesToInformAbout().get(0));
        decisionService.onInformationClosed();
        decisionService.answer(List.of(TRADER_A), true);

        protobuf.SecurityAdvisoryChoices proto = securityAdvisoryService.getChoices().toProtoMessage();
        SecurityAdvisoryChoices restored = SecurityAdvisoryChoices.fromProto(proto);

        assertEquals(ArrivalChoice.ACCEPT, restored.getArrivalChoice());
        assertEquals(false, restored.getBanListAccepted());
        assertEquals(securityAdvisoryService.getChoices().getAnswerByEntry(), restored.getAnswerByEntry());
        assertEquals(Set.of("TRADER/a.onion:9999"), restored.getInformedEntries());
    }

    @Test
    void anOversizedStoredSecurityAdvisoryDoesNotLoseStoredChoices() {
        receive(traders("a.onion:9999"));
        decisionService.setArrivalChoice(ArrivalChoice.ACCEPT);
        decisionService.setBanListAccepted(false);
        decisionService.answer(List.of(TRADER_A), true);

        protobuf.SignedSecurityAdvisory oversized = protobuf.SignedSecurityAdvisory.newBuilder()
                .setSecurityAdvisoryBytes(ByteString.copyFrom(new byte[SignedSecurityAdvisory.MAX_SECURITY_ADVISORY_SIZE + 1]))
                .setSignature(ByteString.copyFrom(new byte[]{1}))
                .build();
        protobuf.PersistableEnvelope envelope = protobuf.PersistableEnvelope.newBuilder()
                .setSecurityAdvisoryStore(protobuf.SecurityAdvisoryStore.newBuilder()
                        .addSignedSecurityAdvisories(oversized)
                        .setChoices(securityAdvisoryService.getChoices().toProtoMessage()))
                .build();

        SecurityAdvisoryStore restored = (SecurityAdvisoryStore) new CorePersistenceProtoResolver(null, null).fromProto(envelope);
        assertEquals(List.of(), restored.getSignedSecurityAdvisories());
        assertEquals(ArrivalChoice.ACCEPT, restored.getChoices().getArrivalChoice());
        assertEquals(false, restored.getChoices().getBanListAccepted());
        assertEquals(Map.of("TRADER/a.onion:9999", true), restored.getChoices().getAnswerByEntry());
    }

    @Test
    void aStoredValueWhichThisVersionDoesNotKnowCountsAsNotChosen() {
        SecurityAdvisoryChoices restored = SecurityAdvisoryChoices.fromProto(protobuf.SecurityAdvisoryChoices.newBuilder()
                .setArrivalChoice("LATER")
                .setBanListChoice("MAYBE")
                .addRejectedEntries("TRADER/a.onion:9999")
                .addAcceptedEntries("TRADER/a.onion:9999")
                .build());

        assertEquals(null, restored.getArrivalChoice());
        assertEquals(null, restored.getBanListAccepted());
        assertEquals(true, restored.getAnswerByEntry().get("TRADER/a.onion:9999"));
    }

    private SecurityAdvisoryDecisionService createDecisionService(String... options) {
        return new SecurityAdvisoryDecisionService(securityAdvisoryService, preferences, new Config(options));
    }

    // Users share their logs with support
    @Test
    void theLogNamesNoTradersOrAccountsOfATradeSecurityAdvisory() {
        List<String> messages = LogCapture.captureMessages(SecurityAdvisoryDecisionService.class, () -> receive(
                new TradeSecurityAdvisory(List.of("a.onion:9999", "b.onion:9999"), List.of(accountFilter("DE1")))));

        assertEquals(1, messages.size());
        assertTrue(messages.get(0).contains("{TRADER=2, PAYMENT_ACCOUNT=1}"), messages.get(0));
        assertFalse(messages.get(0).contains("onion"), messages.get(0));
        assertFalse(messages.get(0).contains(accountFilter("DE1").getValue()), messages.get(0));

        // A stop below a later version concerns this version
        messages = LogCapture.captureMessages(SecurityAdvisoryDecisionService.class,
                () -> receive(new SoftwareSecurityAdvisory("99.0.0", "", false, false, false, false, false)));

        assertEquals(1, messages.size());
        assertTrue(messages.get(0).contains("99.0.0"), messages.get(0));
    }

    // Nobody sees the security advisories of a daemon whose answers were withdrawn with the API
    @Test
    void logsTheEntriesWhichWaitAgainAfterTheAnswersWereWithdrawn() {
        receive(new SoftwareSecurityAdvisory("99.0.0", "", false, false, false, false, false));
        decisionService.answer(decisionService.getEntries(SecurityAdvisoryType.SOFTWARE), true);

        List<String> messages = LogCapture.captureMessages(SecurityAdvisoryDecisionService.class,
                () -> decisionService.withdrawAnswers());

        assertEquals(1, messages.size());
        assertTrue(messages.get(0).contains("99.0.0"), messages.get(0));
    }

    // The start applies the security advisories of the initial P2P data and then logs every security advisory which waits
    @Test
    void theStartLogsASecurityAdvisoryOfTheInitialDataOnce() {
        dataMap.put(new P2PDataStorage.ByteArray(new byte[]{1}), toEntry(stopsBelow("99.0.0")));
        createServices();

        List<String> messages = LogCapture.captureMessages(SecurityAdvisoryDecisionService.class, () -> {
            securityAdvisoryService.onAllServicesInitialized();
            decisionService.onAllServicesInitialized();
        });

        assertEquals(1, messages.size(), messages.toString());
        assertTrue(messages.get(0).contains("99.0.0"), messages.get(0));

        // A security advisory which arrives later is logged when it arrives
        messages = LogCapture.captureMessages(SecurityAdvisoryDecisionService.class, () -> receive(traders("a.onion:9999")));

        assertEquals(1, messages.size(), messages.toString());
        assertTrue(messages.get(0).contains("{TRADER=1}"), messages.get(0));
    }

    // The operator of a node without a user interface learns only from the log that a rejection would end such a stop
    @Test
    void theLogNamesTheStopsWhichGoOnWhileTheirNewVersionWaits() {
        receive(stopsBelow("99.0.0"));
        decisionService.answer(List.of(new SecurityAdvisoryEntry(TRADE_STOP, "99.0.0")), true);
        decisionService.answer(List.of(new SecurityAdvisoryEntry(DAO_STOP, "99.0.0")), false);

        List<String> messages = LogCapture.captureMessages(SecurityAdvisoryDecisionService.class,
                () -> receive(stopsBelow("99.0.1")));

        assertEquals(1, messages.size(), messages.toString());
        assertTrue(messages.get(0).endsWith("Trading is paused until you respond. Restrictions accepted from an earlier " +
                "advisory remain in effect until you respond: [SecurityAdvisoryEntry[kind=TRADE_BELOW_VERSION, value=99.0.1]]."),
                messages.get(0));
    }

    // A batch can lift one ban while adding another waiting security advisory; listeners must not see a gap between them
    @Test
    void appliesABatchOfSecurityAdvisoriesAcrossTypesBeforeNotifyingListeners() {
        receive(traders("a.onion:9999"));
        decisionService.answer(List.of(TRADER_A), true);
        AtomicInteger notifications = new AtomicInteger();
        decisionService.addListener(() -> {
            notifications.incrementAndGet();
            assertEquals(List.of(), decisionService.getAppliedValues(SecurityAdvisoryEntry.Kind.TRADER));
            assertEquals(ALL_TRADES, decisionService.getPausedTrades());
        });

        receive(traders(), stopsBelow("99.0.0"));

        assertEquals(1, notifications.get());
    }

    // Saving multiple choice changes together must not expose an unheld intermediate state
    @Test
    void updatesChoicesAndWithdrawsAnswersAtomically() {
        receive(traders("a.onion:9999"));
        decisionService.answer(List.of(TRADER_A), false);
        decisionService.setBanListAccepted(true);
        decisionService.setArrivalChoice(ArrivalChoice.REJECT);
        clearInvocations(persistenceManager);

        AtomicInteger notifications = new AtomicInteger();
        decisionService.addListener(() -> {
            notifications.incrementAndGet();
            assertFalse(decisionService.isBanListApplied());
            assertEquals(Optional.of(ArrivalChoice.PAUSE), decisionService.getArrivalChoice());
            assertEquals(ALL_TRADES, decisionService.getPausedTrades());
        });

        decisionService.updateChoices(false, ArrivalChoice.PAUSE, true);

        assertEquals(1, notifications.get());
        verify(persistenceManager, times(1)).requestPersistence();
    }

    @Test
    void stalePendingSecurityAdvisoryAnswerDoesNotAnswerAReissuedUnversionedStop() {
        receive(new SoftwareSecurityAdvisory("", "", false, true, false, false, false));
        PendingSecurityAdvisory firstQuestion = decisionService.getPendingSecurityAdvisories().get(0);

        // A newer software security advisory reissues the same unversioned BSQ swap stop
        receive(new SoftwareSecurityAdvisory("", "", false, true, false, false, false));
        PendingSecurityAdvisory secondQuestion = decisionService.getPendingSecurityAdvisories().get(0);
        assertNotEquals(firstQuestion.id(), secondQuestion.id());

        assertFalse(decisionService.answer(firstQuestion, false));
        assertEquals(List.of(secondQuestion), decisionService.getPendingSecurityAdvisories());
        assertEquals(Set.of(TradeKind.BSQ_SWAP), decisionService.getPausedTrades());

        assertTrue(decisionService.answer(secondQuestion, false));
        assertEquals(List.of(), decisionService.getPendingSecurityAdvisories());
        assertEquals(Set.of(), decisionService.getPausedTrades());
    }

    @Test
    void stalePendingSecurityAdvisoryAnswerDoesNotAnswerAWithdrawnAndReintroducedEntry() {
        receive(traders("a.onion:9999"));
        PendingSecurityAdvisory firstQuestion = decisionService.getPendingSecurityAdvisories().get(0);

        receive(traders());
        receive(traders("a.onion:9999"));
        PendingSecurityAdvisory reintroducedQuestion = decisionService.getPendingSecurityAdvisories().get(0);
        assertNotEquals(firstQuestion.id(), reintroducedQuestion.id());

        assertFalse(decisionService.answer(firstQuestion, false));
        assertEquals(List.of(reintroducedQuestion), decisionService.getPendingSecurityAdvisories());
    }

    @Test
    void answeringDrainsQueuedArrivedSecurityAdvisoriesBeforeAcceptingOrRejecting() {
        Deque<Runnable> queuedTasks = new ArrayDeque<>();
        UserThread.setExecutor(queuedTasks::add);

        receive(new SoftwareSecurityAdvisory("", "", false, true, false, false, false));
        while (!queuedTasks.isEmpty()) {
            queuedTasks.poll().run();
        }
        PendingSecurityAdvisory firstQuestion = decisionService.getPendingSecurityAdvisories().get(0);

        // A newer security advisory arrives, but its deferred UserThread batch task has not run yet
        receive(new SoftwareSecurityAdvisory("", "", false, true, false, false, false));
        assertFalse(queuedTasks.isEmpty());

        AtomicInteger unpausedSnapshots = new AtomicInteger();
        decisionService.addListener(() -> {
            if (!decisionService.getPausedTrades().contains(TradeKind.BSQ_SWAP)) {
                unpausedSnapshots.incrementAndGet();
            }
        });

        assertFalse(decisionService.answer(firstQuestion, false));
        assertEquals(0, unpausedSnapshots.get());
        assertEquals(Set.of(TradeKind.BSQ_SWAP), decisionService.getPausedTrades());
        PendingSecurityAdvisory replacementQuestion = decisionService.getPendingSecurityAdvisories().get(0);
        assertNotEquals(firstQuestion.id(), replacementQuestion.id());

        while (!queuedTasks.isEmpty()) {
            queuedTasks.poll().run();
        }
        assertEquals(List.of(replacementQuestion), decisionService.getPendingSecurityAdvisories());
    }

    @Test
    void choiceChangesAndWithdrawDrainQueuedArrivedSecurityAdvisoriesBeforeNotifyingListeners() {
        Deque<Runnable> queuedTasks = new ArrayDeque<>();
        UserThread.setExecutor(queuedTasks::add);

        decisionService.setArrivalChoice(ArrivalChoice.PAUSE);
        decisionService.setBanListAccepted(true);

        // A trading stop arrives in arrivedEntries, but its deferred UserThread task has not run yet
        receive(stopsBelow("99.0.0"));
        assertFalse(queuedTasks.isEmpty());

        AtomicInteger unheldSnapshots = new AtomicInteger();
        decisionService.addListener(() -> {
            if (!decisionService.isBanListApplied() && decisionService.getPausedTrades().isEmpty()) {
                unheldSnapshots.incrementAndGet();
            }
        });

        // Disabling the ban list must drain the queued stop first so listeners never observe an unheld gap
        decisionService.setBanListAccepted(false);
        assertEquals(0, unheldSnapshots.get());
        assertEquals(ALL_TRADES, decisionService.getPausedTrades());
        while (!queuedTasks.isEmpty()) {
            queuedTasks.poll().run();
        }
        assertEquals(0, unheldSnapshots.get());

        // Same invariant for atomic combined desktop choices (updateChoices)
        PendingSecurityAdvisory currentStop = decisionService.getPendingSecurityAdvisories().get(0);
        decisionService.setBanListAccepted(true);
        assertTrue(decisionService.answer(currentStop, false));
        assertEquals(Set.of(), decisionService.getPausedTrades());

        receive(stopsBelow("99.0.1"));
        assertFalse(queuedTasks.isEmpty());
        decisionService.updateChoices(false, ArrivalChoice.PAUSE, false);
        assertEquals(0, unheldSnapshots.get());
        assertEquals(ALL_TRADES, decisionService.getPausedTrades());
        while (!queuedTasks.isEmpty()) {
            queuedTasks.poll().run();
        }
        assertEquals(0, unheldSnapshots.get());

        // withdrawAnswers also drains queued arrivals before clearing answers
        PendingSecurityAdvisory secondStop = decisionService.getPendingSecurityAdvisories().get(0);
        assertTrue(decisionService.answer(secondStop, true));
        receive(traders("a.onion:9999"));
        assertFalse(queuedTasks.isEmpty());
        decisionService.withdrawAnswers();
        assertEquals(List.of(SecurityAdvisoryType.TRADE, SecurityAdvisoryType.SOFTWARE), getPendingTypes());
    }

    private static SoftwareSecurityAdvisory stopsBelow(String version) {
        return new SoftwareSecurityAdvisory(version, version, false, false, false, false, false);
    }

    private static TradeSecurityAdvisory traders(String... addresses) {
        return new TradeSecurityAdvisory(List.of(addresses), List.of());
    }

    private void receive(SecurityAdvisoryContent... contents) {
        ArgumentCaptor<HashMapChangedListener> captor = ArgumentCaptor.forClass(HashMapChangedListener.class);
        verify(p2PService, atLeastOnce()).addHashSetChangedListener(captor.capture());
        captor.getValue().onAdded(Arrays.stream(contents).map(this::toEntry).toList());
    }

    private ProtectedStorageEntry toEntry(SecurityAdvisoryContent content) {
        SecurityAdvisoryPayload payload = new SecurityAdvisoryPayload(signedSecurityAdvisory(content, date++), Sig.generateKeyPair().getPublic());
        ProtectedStorageEntry entry = mock(ProtectedStorageEntry.class);
        when(entry.getProtectedStoragePayload()).thenReturn(payload);
        return entry;
    }
}
