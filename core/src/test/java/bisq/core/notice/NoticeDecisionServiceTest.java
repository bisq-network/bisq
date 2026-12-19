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

package bisq.core.notice;

import bisq.core.dao.governance.LogCapture;
import bisq.core.filter.PaymentAccountFilter;
import bisq.core.filter.PaymentAccountFilterMatcher;

import bisq.network.p2p.P2PService;
import bisq.network.p2p.storage.HashMapChangedListener;
import bisq.network.p2p.storage.P2PDataStorage;
import bisq.network.p2p.storage.payload.ProtectedStorageEntry;

import bisq.common.UserThread;
import bisq.common.config.Config;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.Sig;
import bisq.common.persistence.PersistenceManager;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static bisq.core.notice.NoticeFixtures.NODE_NOTICE;
import static bisq.core.notice.NoticeFixtures.accountFilter;
import static bisq.core.notice.NoticeFixtures.signedNotice;
import static bisq.core.notice.NoticeFixtures.signerKey;
import static bisq.core.notice.NoticeFixtures.toSigner;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
public class NoticeDecisionServiceTest {
    private static final long NOW = TimeUnit.DAYS.toMillis(20_000);
    private static final NoticeEntry TRADER_A = new NoticeEntry(NoticeEntry.Kind.TRADER, "a.onion:9999");
    private static final NoticeEntry TRADER_B = new NoticeEntry(NoticeEntry.Kind.TRADER, "b.onion:9999");

    private final P2PService p2PService = mock(P2PService.class);
    private final PersistenceManager<NoticeStore> persistenceManager = mock(PersistenceManager.class);
    private NoticeService noticeService;
    private NoticeDecisionService decisionService;
    private long date = NOW - 1000;
    private Executor previousExecutor;

    @BeforeEach
    void setUp() {
        // The notices which arrive within a task of the user thread apply after it
        previousExecutor = UserThread.getExecutor();
        UserThread.setExecutor(Runnable::run);
        when(p2PService.getDataMap()).thenReturn(new HashMap<P2PDataStorage.ByteArray, ProtectedStorageEntry>());
        KeyRing keyRing = mock(KeyRing.class);
        when(keyRing.getSignatureKeyPair()).thenReturn(Sig.generateKeyPair());
        noticeService = new NoticeService(p2PService, keyRing, NoticeFixtures.SIGNERS, persistenceManager,
                Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC));
        decisionService = createDecisionService();
        noticeService.onAllServicesInitialized();
        decisionService.onAllServicesInitialized();
    }

    @AfterEach
    void tearDown() {
        UserThread.setExecutor(previousExecutor);
    }

    @Test
    void newTradesPauseWhileAnEntryWaitsUntilTheUserChoosesToCarryOn() {
        assertFalse(decisionService.isNewTradePaused());

        receive(traders("a.onion:9999"));
        assertTrue(decisionService.isNewTradePaused());

        decisionService.setAwayChoice(AwayChoice.CARRY_ON);
        assertFalse(decisionService.isNewTradePaused());

        decisionService.setAwayChoice(AwayChoice.PAUSE);
        assertTrue(decisionService.isNewTradePaused());

        decisionService.answer(List.of(TRADER_A), false);
        assertFalse(decisionService.isNewTradePaused());
    }

    @Test
    void theOptionOverridesTheStoredAwayChoice() {
        decisionService.setAwayChoice(AwayChoice.PAUSE);
        receive(traders("a.onion:9999"));

        NoticeDecisionService carryOn = createDecisionService("--pauseUntilNoticeAnswered=false");
        assertEquals(Optional.of(AwayChoice.CARRY_ON), carryOn.getAwayChoice());
        assertTrue(carryOn.isAwayChoiceSetByOption());
        assertFalse(carryOn.isNewTradePaused());

        decisionService.setAwayChoice(AwayChoice.CARRY_ON);
        NoticeDecisionService pause = createDecisionService("--pauseUntilNoticeAnswered=true");
        assertTrue(pause.isNewTradePaused());
        assertFalse(decisionService.isAwayChoiceSetByOption());
    }

    @Test
    void theBanListAndTheHaltApplyUntilTheUserRejectsThem() {
        assertTrue(decisionService.isBanListApplied());
        assertTrue(decisionService.isHaltApplied());
        assertEquals(Optional.empty(), decisionService.getBanListAccepted());

        decisionService.setBanListAccepted(false);
        decisionService.setHaltAccepted(false);
        assertFalse(decisionService.isBanListApplied());
        assertFalse(decisionService.isHaltApplied());

        decisionService.setBanListAccepted(true);
        decisionService.setHaltAccepted(true);
        assertTrue(decisionService.isBanListApplied());
        assertTrue(decisionService.isHaltApplied());
    }

    @Test
    void onlyAcceptedEntriesApply() {
        receive(traders("a.onion:9999", "b.onion:9999"));
        assertEquals(List.of(), decisionService.getAppliedValues(NoticeEntry.Kind.TRADER));

        decisionService.answer(List.of(TRADER_A), true);
        decisionService.answer(List.of(TRADER_B), false);

        assertEquals(List.of("a.onion:9999"), decisionService.getAppliedValues(NoticeEntry.Kind.TRADER));
        assertTrue(decisionService.isApplied(NoticeEntry.Kind.TRADER));
        assertFalse(decisionService.isApplied(NoticeEntry.Kind.MEDIATOR));
    }

    @Test
    void aNewerNoticeAsksOnlyAboutItsNewEntries() {
        receive(traders("a.onion:9999"));
        decisionService.answer(List.of(TRADER_A), true);

        receive(traders("a.onion:9999", "b.onion:9999"));

        assertEquals(List.of(TRADER_B), decisionService.getPendingEntries(NoticeType.TRADE));
        assertEquals(List.of("a.onion:9999"), decisionService.getAppliedValues(NoticeEntry.Kind.TRADER));
    }

    // The user sees the newest notice first, whatever its type is
    @Test
    void listsTheNoticesWhichWaitWithTheirSignersTheNewestOneFirst() {
        assertEquals(List.of(), decisionService.getPendingNotices());

        receive(new SoftwareNotice("99.0.0", "", false, false, false, false));
        receive(NODE_NOTICE);
        receive(traders("a.onion:9999"));
        assertEquals(List.of(NoticeType.TRADE, NoticeType.NODE, NoticeType.SOFTWARE), getPendingTypes());

        receive(new SoftwareNotice("99.0.1", "", false, false, false, false));
        assertEquals(List.of(NoticeType.SOFTWARE, NoticeType.TRADE, NoticeType.NODE), getPendingTypes());
        PendingNotice newest = decisionService.getPendingNotices().get(0);
        assertEquals(new PendingNotice(NoticeType.SOFTWARE,
                noticeService.getNoticeId(NoticeType.SOFTWARE).orElseThrow(),
                date - 1,
                toSigner(signerKey(NoticeType.SOFTWARE)),
                List.of(new NoticeEntry(NoticeEntry.Kind.TRADE_BELOW_VERSION, "99.0.1"))), newest);

        // An answered notice does not wait, and of a notice only the entries without an answer wait
        decisionService.answer(newest.entries(), true);
        decisionService.answer(List.of(TRADER_A), false);
        receive(traders("a.onion:9999", "b.onion:9999"));
        assertEquals(List.of(NoticeType.TRADE, NoticeType.NODE), getPendingTypes());
        assertEquals(List.of(TRADER_B), decisionService.getPendingNotices().get(0).entries());
    }

    private List<NoticeType> getPendingTypes() {
        return decisionService.getPendingNotices().stream().map(PendingNotice::type).toList();
    }

    @Test
    void anEntryWhichTheSignersWithdrawAndAddAgainIsAskedAgain() {
        receive(traders("a.onion:9999"));
        decisionService.answer(List.of(TRADER_A), false);

        receive(traders());
        receive(traders("a.onion:9999"));

        assertEquals(List.of(TRADER_A), decisionService.getPendingEntries(NoticeType.TRADE));
    }

    // The signers can have ended the stop and used it again for another problem while the node was offline
    @Test
    void aNewerNoticeAsksAgainAboutARejectedStopWithoutAVersion() {
        NoticeEntry version = new NoticeEntry(NoticeEntry.Kind.TRADE_BELOW_VERSION, "99.0.0");
        NoticeEntry bsqSwap = new NoticeEntry(NoticeEntry.Kind.BSQ_SWAP, "");
        NoticeEntry autoConf = new NoticeEntry(NoticeEntry.Kind.AUTO_CONF, "");
        receive(new SoftwareNotice("99.0.0", "", false, true, false, true));
        decisionService.answer(List.of(version, bsqSwap), false);
        decisionService.answer(List.of(autoConf), true);

        // As after a restart without a newer notice
        decisionService.onAllServicesInitialized();
        assertEquals(List.of(), decisionService.getPendingEntries(NoticeType.SOFTWARE));
        receive(traders("a.onion:9999"));
        assertEquals(List.of(), decisionService.getPendingEntries(NoticeType.SOFTWARE));

        receive(new SoftwareNotice("99.0.0", "", false, true, false, true));

        assertEquals(List.of(bsqSwap), decisionService.getPendingEntries(NoticeType.SOFTWARE));
        assertEquals(Optional.of(false), decisionService.getAnswer(version));
        assertTrue(decisionService.isApplied(NoticeEntry.Kind.AUTO_CONF));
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
        assertEquals(List.of(TRADER_A, TRADER_B), decisionService.getPendingEntries(NoticeType.TRADE));
        assertEquals(List.of(), decisionService.getAppliedValues(NoticeEntry.Kind.TRADER));
        assertTrue(decisionService.isNewTradePaused());
        assertEquals(1, changes.get());
    }

    @Test
    void anAnswerCountsOnlyForEntriesOfTheCurrentNotices() {
        receive(traders("a.onion:9999"));
        List<NoticeEntry> seen = decisionService.getPendingEntries(NoticeType.TRADE);
        receive(traders("b.onion:9999"));

        decisionService.answer(seen, true);

        assertEquals(List.of(TRADER_B), decisionService.getPendingEntries(NoticeType.TRADE));
        assertEquals(List.of(), decisionService.getAppliedValues(NoticeEntry.Kind.TRADER));
        receive(traders("a.onion:9999", "b.onion:9999"));
        assertEquals(List.of(TRADER_A, TRADER_B), decisionService.getPendingEntries(NoticeType.TRADE));
    }

    @Test
    void aStopBelowAVersionConcernsOnlyOlderVersions() {
        receive(new SoftwareNotice("0.0.1", "0.0.1", false, false, false, false));
        assertEquals(List.of(), decisionService.getPendingEntries(NoticeType.SOFTWARE));
        assertFalse(decisionService.isNewTradePaused());

        receive(new SoftwareNotice("99.0.0", "", false, true, false, false));
        assertEquals(List.of(new NoticeEntry(NoticeEntry.Kind.TRADE_BELOW_VERSION, "99.0.0"),
                        new NoticeEntry(NoticeEntry.Kind.BSQ_SWAP, "")),
                decisionService.getPendingEntries(NoticeType.SOFTWARE));
    }

    @Test
    void appliesOnlyTheAcceptedPaymentAccounts() {
        TradeNotice tradeNotice = new TradeNotice(List.of(),
                List.of(accountFilter("DE1"), accountFilter("DE2"), accountFilter("DE3")));
        receive(tradeNotice);

        decisionService.answer(List.of(NoticeEntry.of(accountFilter("DE1"))), true);
        decisionService.answer(List.of(NoticeEntry.of(accountFilter("DE2"))), false);

        assertEquals(List.of(accountFilter("DE1")), decisionService.getBannedPaymentAccounts());
    }

    // For example an answer which another version has stored
    @Test
    void appliesNoAccountWhichItsFieldDoesNotIdentify() {
        PaymentAccountFilter bank = new PaymentAccountFilter("SEPA", "getBic",
                PaymentAccountFilterMatcher.hashValue("SEPA", "getBic", "COBADEFFXXX"));
        receive(new TradeNotice(List.of(), List.of(bank)));

        assertEquals(List.of(), decisionService.getPendingNotices());
        decisionService.answer(List.of(NoticeEntry.of(bank)), true);

        assertEquals(List.of(), decisionService.getBannedPaymentAccounts());
    }

    @Test
    void entriesOfANodeNotice() {
        receive(NODE_NOTICE);

        assertEquals(List.of(new NoticeEntry(NoticeEntry.Kind.MEDIATOR, "mediator.onion:9999"),
                        new NoticeEntry(NoticeEntry.Kind.REFUND_AGENT, "refundagent.onion:9999"),
                        new NoticeEntry(NoticeEntry.Kind.SEED_NODE, "seed.onion:8000"),
                        new NoticeEntry(NoticeEntry.Kind.BTC_NODE, "btcnode.onion:8333"),
                        new NoticeEntry(NoticeEntry.Kind.PRICE_RELAY_NODE, "pricenode")),
                decisionService.getPendingEntries(NoticeType.NODE));
    }

    @Test
    void tellsListenersAboutNoticesAndDecisions() {
        AtomicInteger changes = new AtomicInteger();
        decisionService.addListener(changes::incrementAndGet);

        receive(traders("a.onion:9999"));
        decisionService.answer(List.of(TRADER_A), true);
        decisionService.setAwayChoice(AwayChoice.CARRY_ON);

        assertEquals(3, changes.get());
    }

    @Test
    void persistsTheChoices() {
        receive(traders("a.onion:9999", "b.onion:9999"));
        decisionService.setAwayChoice(AwayChoice.CARRY_ON);
        decisionService.setBanListAccepted(false);
        decisionService.answer(List.of(TRADER_A), true);
        decisionService.answer(List.of(TRADER_B), false);

        protobuf.NoticeChoices proto = noticeService.getChoices().toProtoMessage();
        NoticeChoices restored = NoticeChoices.fromProto(proto);

        assertEquals(AwayChoice.CARRY_ON, restored.getAwayChoice());
        assertEquals(false, restored.getBanListAccepted());
        assertEquals(null, restored.getHaltAccepted());
        assertEquals(noticeService.getChoices().getAnswerByEntry(), restored.getAnswerByEntry());
    }

    @Test
    void aStoredValueWhichThisVersionDoesNotKnowCountsAsNotChosen() {
        NoticeChoices restored = NoticeChoices.fromProto(protobuf.NoticeChoices.newBuilder()
                .setAwayChoice("LATER")
                .setBanListChoice("MAYBE")
                .addRejectedEntries("TRADER/a.onion:9999")
                .addAcceptedEntries("TRADER/a.onion:9999")
                .build());

        assertEquals(null, restored.getAwayChoice());
        assertEquals(null, restored.getBanListAccepted());
        assertEquals(true, restored.getAnswerByEntry().get("TRADER/a.onion:9999"));
    }

    private NoticeDecisionService createDecisionService(String... options) {
        return new NoticeDecisionService(noticeService, new Config(options));
    }

    // Users share their logs with support
    @Test
    void theLogNamesNoTradersOrAccountsOfATradeNotice() {
        List<String> messages = LogCapture.captureMessages(NoticeDecisionService.class, () -> receive(
                new TradeNotice(List.of("a.onion:9999", "b.onion:9999"), List.of(accountFilter("DE1")))));

        assertEquals(1, messages.size());
        assertTrue(messages.get(0).contains("{TRADER=2, PAYMENT_ACCOUNT=1}"), messages.get(0));
        assertFalse(messages.get(0).contains("onion"), messages.get(0));
        assertFalse(messages.get(0).contains(accountFilter("DE1").getValue()), messages.get(0));

        // A stop below a later version concerns this version
        messages = LogCapture.captureMessages(NoticeDecisionService.class,
                () -> receive(new SoftwareNotice("99.0.0", "", false, false, false, false)));

        assertEquals(1, messages.size());
        assertTrue(messages.get(0).contains("99.0.0"), messages.get(0));
    }

    // Nobody sees the notices of a daemon whose answers were withdrawn with the API
    @Test
    void logsTheEntriesWhichWaitAgainAfterTheAnswersWereWithdrawn() {
        receive(new SoftwareNotice("99.0.0", "", false, false, false, false));
        decisionService.answer(decisionService.getEntries(NoticeType.SOFTWARE), true);

        List<String> messages = LogCapture.captureMessages(NoticeDecisionService.class,
                () -> decisionService.withdrawAnswers());

        assertEquals(1, messages.size());
        assertTrue(messages.get(0).contains("99.0.0"), messages.get(0));
    }

    private static TradeNotice traders(String... addresses) {
        return new TradeNotice(List.of(addresses), List.of());
    }

    private void receive(NoticeContent content) {
        NoticePayload payload = new NoticePayload(signedNotice(content, date++), Sig.generateKeyPair().getPublic());
        ProtectedStorageEntry entry = mock(ProtectedStorageEntry.class);
        when(entry.getProtectedStoragePayload()).thenReturn(payload);
        ArgumentCaptor<HashMapChangedListener> captor = ArgumentCaptor.forClass(HashMapChangedListener.class);
        verify(p2PService, atLeastOnce()).addHashSetChangedListener(captor.capture());
        captor.getValue().onAdded(List.of(entry));
    }
}
