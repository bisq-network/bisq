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

import bisq.core.proto.persistable.CorePersistenceProtoResolver;

import bisq.network.p2p.NetworkNotReadyException;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.P2PServiceListener;
import bisq.network.p2p.network.Connection;
import bisq.network.p2p.network.NetworkNode;
import bisq.network.p2p.storage.HashMapChangedListener;
import bisq.network.p2p.storage.P2PDataStorage;
import bisq.network.p2p.storage.payload.ProtectedStorageEntry;

import bisq.common.UserThread;
import bisq.common.app.Capabilities;
import bisq.common.app.Capability;
import bisq.common.config.Config;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.Sig;
import bisq.common.persistence.PersistenceManager;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;

import java.security.KeyPair;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static bisq.core.notice.NoticeFixtures.NODE_NOTICE;
import static bisq.core.notice.NoticeFixtures.SIGNERS;
import static bisq.core.notice.NoticeFixtures.SOFTWARE_NOTICE;
import static bisq.core.notice.NoticeFixtures.TRADE_NOTICE;
import static bisq.core.notice.NoticeFixtures.UNKNOWN_FIELD;
import static bisq.core.notice.NoticeFixtures.notice;
import static bisq.core.notice.NoticeFixtures.otherSignerKey;
import static bisq.core.notice.NoticeFixtures.sign;
import static bisq.core.notice.NoticeFixtures.signBytes;
import static bisq.core.notice.NoticeFixtures.signedNotice;
import static bisq.core.notice.NoticeFixtures.signerKey;
import static bisq.core.notice.NoticeFixtures.toSigner;
import static bisq.core.notice.NoticeFixtures.withOtherSignatureEncoding;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
public class NoticeServiceTest {
    private static final long NOW = TimeUnit.DAYS.toMillis(20_000);
    private static final long HOUR = TimeUnit.HOURS.toMillis(1);
    private static final KeyPair MY_KEY_PAIR = Sig.generateKeyPair();

    private final Map<P2PDataStorage.ByteArray, ProtectedStorageEntry> dataMap = new LinkedHashMap<>();
    private final P2PService p2PService = mock(P2PService.class);
    private PersistenceManager<NoticeStore> persistenceManager;
    private final List<Notice> changes = new ArrayList<>();
    private NoticeService noticeService;

    private Executor previousExecutor;

    @BeforeEach
    void setUp() {
        // The notices which arrive within a task of the user thread apply after it
        previousExecutor = UserThread.getExecutor();
        UserThread.setExecutor(Runnable::run);
        when(p2PService.getDataMap()).thenReturn(dataMap);
        when(p2PService.addProtectedStorageEntry(any())).thenReturn(true);
        noticeService = createService(SIGNERS);
    }

    @AfterEach
    void tearDown() {
        UserThread.setExecutor(previousExecutor);
    }

    @Test
    void holdsTheNewestNoticeOfEachType() {
        start();

        receive(signedNotice(TRADE_NOTICE, NOW - 2));
        receive(signedNotice(SOFTWARE_NOTICE, NOW - 3));
        receive(signedNotice(NODE_NOTICE, NOW - 1));
        receive(signedNotice(new TradeNotice(List.of(), List.of()), NOW - 3));

        assertEquals(Optional.of(notice(TRADE_NOTICE, NOW - 2)), noticeService.getNotice(NoticeType.TRADE));
        assertEquals(Optional.of(notice(SOFTWARE_NOTICE, NOW - 3)), noticeService.getNotice(NoticeType.SOFTWARE));
        assertEquals(Optional.of(notice(NODE_NOTICE, NOW - 1)), noticeService.getNotice(NoticeType.NODE));
        assertEquals(3, changes.size());
    }

    @Test
    void aNewerNoticeReplacesTheOlderOneEntirely() {
        start();
        receive(signedNotice(TRADE_NOTICE, NOW - 2));

        TradeNotice empty = new TradeNotice(List.of(), List.of());
        receive(signedNotice(empty, NOW - 1));

        assertEquals(Optional.of(notice(empty, NOW - 1)), noticeService.getNotice(NoticeType.TRADE));
        assertEquals(List.of(notice(TRADE_NOTICE, NOW - 2), notice(empty, NOW - 1)), changes);
    }

    @Test
    void readsTheNoticesReceivedBeforeTheStart() {
        add(signedNotice(TRADE_NOTICE, NOW));

        start();

        assertEquals(Optional.of(notice(TRADE_NOTICE, NOW)), noticeService.getNotice(NoticeType.TRADE));
    }

    @Test
    void publishDrainsPendingArrivalsBeforeCheckingBaseNoticeId() {
        Queue<Runnable> queued = new ArrayDeque<>();
        UserThread.setExecutor(queued::add);
        start();

        SignedNotice first = signedNotice(new TradeNotice(List.of("a.onion:9999"), List.of()), NOW - 20);
        receive(first);
        queued.remove().run();
        Optional<String> baseId = noticeService.getNoticeId(NoticeType.TRADE);

        // A newer notice arrives, with its admission still queued behind publish
        SignedNotice concurrent = signedNotice(new TradeNotice(List.of("b.onion:9999"), List.of()), NOW - 10);
        receive(concurrent);

        SignedNotice draft = signedNotice(new TradeNotice(List.of("c.onion:9999"), List.of()), NOW - 5);
        assertThrows(IllegalArgumentException.class, () -> noticeService.publish(draft, baseId));
        verify(p2PService, never()).addProtectedStorageEntry(any());
        assertEquals(Optional.of(notice(new TradeNotice(List.of("b.onion:9999"), List.of()), NOW - 10)),
                noticeService.getNotice(NoticeType.TRADE));
    }

    @Test
    void choosesTheSameOfTwoNoticesWithTheSameDateInAnyOrder() throws Exception {
        SignedNotice first = signedNotice(software("1.0.0"), NOW);
        SignedNotice second = signedNotice(software("2.0.0"), NOW);
        start();
        receive(first);
        receive(second);
        Optional<Notice> chosen = noticeService.getNotice(NoticeType.SOFTWARE);

        noticeService = createService(SIGNERS);
        start();
        receive(second);
        receive(first);

        assertEquals(chosen, noticeService.getNotice(NoticeType.SOFTWARE));
        SignedNotice last = Arrays.compareUnsigned(first.getNoticeBytes(), second.getNoticeBytes()) > 0 ? first : second;
        assertEquals(last.getNotice(), chosen.orElseThrow());
    }

    @Test
    void theIdTellsApartNoticesWithTheSameDate() {
        SignedNotice first = signedNotice(software("1.0.0"), NOW);
        SignedNotice second = signedNotice(software("2.0.0"), NOW);
        boolean isFirstChosen = Arrays.compareUnsigned(first.getNoticeBytes(), second.getNoticeBytes()) > 0;
        start();
        assertEquals(Optional.empty(), noticeService.getNoticeId(NoticeType.SOFTWARE));

        receive(isFirstChosen ? second : first);
        String id = noticeService.getNoticeId(NoticeType.SOFTWARE).orElseThrow();
        receive(isFirstChosen ? second : first);
        assertEquals(id, noticeService.getNoticeId(NoticeType.SOFTWARE).orElseThrow());

        receive(isFirstChosen ? first : second);
        assertEquals(2, changes.size());
        assertTrue(!id.equals(noticeService.getNoticeId(NoticeType.SOFTWARE).orElseThrow()));
    }

    @Test
    void ignoresNoticesWhichAreNotValid() {
        start();

        receive(signedNotice(TRADE_NOTICE, NOW, PgpTestKey.generate()));
        receive(signedNotice(TRADE_NOTICE, NOW, signerKey(NoticeType.NODE)));
        receive(withOtherSignatureEncoding(signedNotice(TRADE_NOTICE, NOW)));
        String otherNetwork = Config.baseCurrencyNetwork().isMainnet() ? "BTC_REGTEST" : "BTC_MAINNET";
        receive(sign(new Notice(otherNetwork, NOW, TRADE_NOTICE), signerKey(NoticeType.TRADE)));
        receive(signedNotice(new TradeNotice(List.of("Trader.onion:9999"), List.of()), NOW));
        receive(signBytes(protobuf.Notice.newBuilder().setSchemaVersion(1).setNetwork("BTC_MAINNET").setDate(NOW)
                .build()
                .toByteArray(), signerKey(NoticeType.TRADE)));
        receive(signBytes(new byte[]{1, 2, 3}, signerKey(NoticeType.TRADE)));
        receive(SignedNotice.fromProto(protobuf.SignedNotice.getDefaultInstance()));

        assertTrue(changes.isEmpty());
        assertTrue(noticeService.getNotice(NoticeType.TRADE).isEmpty());
    }

    @Test
    void aNoticeFromTheNetworkHasAValidDate() {
        start();

        receive(signedNotice(TRADE_NOTICE, NOW - NoticePayload.TTL - 1));
        receive(signedNotice(TRADE_NOTICE, NOW + 2 * HOUR + 1));
        receive(signedNotice(TRADE_NOTICE, Long.MIN_VALUE));
        receive(signedNotice(TRADE_NOTICE, Long.MAX_VALUE));
        assertTrue(changes.isEmpty());

        receive(signedNotice(TRADE_NOTICE, NOW - NoticePayload.TTL));
        receive(signedNotice(TRADE_NOTICE, NOW + 2 * HOUR));
        assertEquals(2, changes.size());
    }

    @Test
    void aNoticeStaysWhenItLeavesTheNetwork() {
        start();
        SignedNotice signedNotice = signedNotice(TRADE_NOTICE, NOW);
        receive(signedNotice);

        getNetworkListener().onRemoved(List.of(toEntry(signedNotice)));

        assertEquals(Optional.of(notice(TRADE_NOTICE, NOW)), noticeService.getNotice(NoticeType.TRADE));
    }

    // A peer can remove the newer notice and offer the older one again
    @Test
    void anOlderNoticeDoesNotComeBackAlsoAfterARestart() {
        SignedNotice older = signedNotice(TRADE_NOTICE, NOW - 2);
        TradeNotice lifted = new TradeNotice(List.of(), List.of());
        SignedNotice newer = signedNotice(lifted, NOW - 1);
        start();
        receive(newer);
        getNetworkListener().onRemoved(List.of(toEntry(newer)));
        receive(older);
        assertEquals(Optional.of(notice(lifted, NOW - 1)), noticeService.getNotice(NoticeType.TRADE));

        NoticeStore persisted = getNoticeStore();
        add(older);
        restart(SIGNERS, persisted.getSignedNotices());
        noticeService.onAllServicesInitialized();
        receive(older);

        assertEquals(Optional.of(notice(lifted, NOW - 1)), noticeService.getNotice(NoticeType.TRADE));
    }

    @Test
    void keepsAnOldNoticeAfterARestart() {
        SignedNotice old = signedNotice(TRADE_NOTICE, NOW - 2 * NoticePayload.TTL);

        restart(SIGNERS, List.of(old));

        assertEquals(Optional.of(notice(TRADE_NOTICE, NOW - 2 * NoticePayload.TTL)),
                noticeService.getNotice(NoticeType.TRADE));
    }

    // A stored notice passes the checks of a notice from the network again, except for its age
    @Test
    void dropsAStoredNoticeWhichIsNotValid() {
        String otherNetwork = Config.baseCurrencyNetwork().isMainnet() ? "BTC_REGTEST" : "BTC_MAINNET";
        SignedNotice forOtherNetwork = sign(new Notice(otherNetwork, NOW, TRADE_NOTICE), signerKey(NoticeType.TRADE));
        SignedNotice withInvalidValue = signedNotice(new NodeNotice(List.of("Mediator.onion:9999"), List.of(),
                List.of(), List.of(), List.of()), NOW);
        SignedNotice unreadable = signBytes(new byte[]{1, 2, 3}, signerKey(NoticeType.SOFTWARE));
        byte[] bytesWithFieldOutsideTheSchema = notice(SOFTWARE_NOTICE, NOW).toProtoMessage().toBuilder()
                .setUnknownFields(UNKNOWN_FIELD)
                .build()
                .toByteArray();
        SignedNotice withFieldOutsideTheSchema = signBytes(bytesWithFieldOutsideTheSchema,
                signerKey(NoticeType.SOFTWARE));
        // The signature of the notice without that field
        SignedNotice changedWithFieldOutsideTheSchema = new SignedNotice(bytesWithFieldOutsideTheSchema,
                signedNotice(SOFTWARE_NOTICE, NOW).getSignature());

        NoticeStore noticeStore = restart(SIGNERS, List.of(forOtherNetwork, withInvalidValue, unreadable,
                withFieldOutsideTheSchema, changedWithFieldOutsideTheSchema));

        assertTrue(noticeStore.getSignedNotices().isEmpty());
        for (NoticeType type : NoticeType.values()) {
            assertTrue(noticeService.getNotice(type).isEmpty(), type.name());
        }
    }

    @Test
    void dropsAStoredNoticeWhoseSignerIsNotInTheReleaseAnymore() {
        SignedNotice signedNotice = signedNotice(TRADE_NOTICE, NOW);
        SignedNotice ofOtherType = signedNotice(NODE_NOTICE, NOW);
        NoticeSigners newSigners = new NoticeSigners(Map.of(NoticeType.TRADE, List.of(toSigner(PgpTestKey.generate())),
                NoticeType.NODE, List.of(toSigner(PgpTestKey.generate()), toSigner(signerKey(NoticeType.TRADE)))));

        NoticeStore noticeStore = restart(newSigners, List.of(signedNotice, ofOtherType));

        assertTrue(noticeService.getNotice(NoticeType.TRADE).isEmpty());
        assertTrue(noticeService.getNotice(NoticeType.NODE).isEmpty());
        assertTrue(noticeStore.getSignedNotices().isEmpty());
    }

    // Each type has several signers, and the newest notice counts whoever of them has signed it
    @Test
    void holdsTheNewestNoticeOfSeveralSignersAndItsSignerAlsoAfterARestart() {
        SignedNotice older = signedNotice(software("1.0.0"), NOW - 2, signerKey(NoticeType.SOFTWARE));
        SignedNotice newer = signedNotice(software("2.0.0"), NOW - 1, otherSignerKey(NoticeType.SOFTWARE));
        Optional<NoticeSigner> newerSigner = Optional.of(toSigner(otherSignerKey(NoticeType.SOFTWARE)));
        for (List<SignedNotice> arrivals : List.of(List.of(older, newer), List.of(newer, older))) {
            noticeService = createService(SIGNERS);
            start();
            assertEquals(Optional.empty(), noticeService.getSigner(NoticeType.SOFTWARE));
            arrivals.forEach(this::receive);

            assertEquals(Optional.of(notice(software("2.0.0"), NOW - 1)), noticeService.getNotice(NoticeType.SOFTWARE));
            assertEquals(newerSigner, noticeService.getSigner(NoticeType.SOFTWARE));

            restart(SIGNERS, List.copyOf(getNoticeStore().getSignedNotices()));
            assertEquals(Optional.of(notice(software("2.0.0"), NOW - 1)), noticeService.getNotice(NoticeType.SOFTWARE));
            assertEquals(newerSigner, noticeService.getSigner(NoticeType.SOFTWARE));
        }
    }

    // Two stored notices of one type can only come from an edited file
    @Test
    void keepsTheNewestStoredNoticeOfEachType() throws Exception {
        SignedNotice older = signedNotice(TRADE_NOTICE, NOW - 2);
        SignedNotice newer = signedNotice(new TradeNotice(List.of(), List.of()), NOW - 1);

        NoticeStore noticeStore = restart(SIGNERS, List.of(newer, older));

        assertEquals(List.of(newer), noticeStore.getSignedNotices());
        assertEquals(Optional.of(newer.getNotice()), noticeService.getNotice(NoticeType.TRADE));
    }

    @Test
    void restoresTheChoicesOfTheUser() {
        NoticeChoices choices = new NoticeChoices();
        choices.setArrivalChoice(ArrivalChoice.REJECT);
        choices.getAnswerByEntry().put("TRADER/a.onion:9999", true);
        NoticeStore persisted = new NoticeStore();
        persisted.getChoices().setAll(choices);

        noticeService = createService(SIGNERS);
        doAnswer(invocation -> {
            invocation.getArgument(0, Consumer.class).accept(persisted);
            return null;
        }).when(persistenceManager).readPersisted(any(Consumer.class), any());
        noticeService.readPersisted(() -> {
        });

        assertEquals(choices.toProtoMessage(), noticeService.getChoices().toProtoMessage());
        assertEquals(choices.toProtoMessage(), getNoticeStore().getChoices().toProtoMessage());
    }

    @Test
    void persistsTheNotices() {
        start();
        SignedNotice trade = signedNotice(TRADE_NOTICE, NOW);
        SignedNotice node = signedNotice(NODE_NOTICE, NOW);
        receive(trade);
        receive(node);
        verify(persistenceManager, times(2)).requestPersistence();

        protobuf.PersistableEnvelope proto = (protobuf.PersistableEnvelope) getNoticeStore().toProtoMessage();
        NoticeStore restored = NoticeStore.fromProto(proto.getNoticeStore());

        assertEquals(List.of(trade, node), restored.getSignedNotices());
    }

    // Other nodes would ignore it, while its signers rely on it
    @Test
    void aNewNoticeIsNewerThanTheHeldNoticeOfItsType() {
        start();
        assertEquals(notice(TRADE_NOTICE, NOW), noticeService.newNotice(TRADE_NOTICE));

        // The clock of its signer was ahead
        receive(signedNotice(TRADE_NOTICE, NOW + HOUR));
        assertEquals(notice(TRADE_NOTICE, NOW + HOUR + 1), noticeService.newNotice(TRADE_NOTICE));
        assertEquals(notice(SOFTWARE_NOTICE, NOW), noticeService.newNotice(SOFTWARE_NOTICE));

        receive(signedNotice(NODE_NOTICE, NOW - HOUR));
        assertEquals(notice(NODE_NOTICE, NOW), noticeService.newNotice(NODE_NOTICE));
    }

    @Test
    void refusesToPublishANoticeWhichIsOlderThanTheCurrentOne() {
        start();
        SignedNotice current = signedNotice(TRADE_NOTICE, NOW - 1);
        receive(current);

        assertThrows(IllegalArgumentException.class, () -> publish(signedNotice(TRADE_NOTICE, NOW - 2)));
        verify(p2PService, never()).addProtectedStorageEntry(any());

        publish(current);
        publish(signedNotice(TRADE_NOTICE, NOW));
        verify(p2PService, times(2)).addProtectedStorageEntry(any());
    }

    @Test
    void publishesOnlyWhatOtherNodesAccept() {
        assertThrows(IllegalArgumentException.class, () -> publish(
                signedNotice(TRADE_NOTICE, NOW, PgpTestKey.generate())));
        assertThrows(IllegalArgumentException.class, () -> publish(
                signedNotice(TRADE_NOTICE, NOW + 3 * HOUR)));
        assertThrows(IllegalArgumentException.class, () -> publish(
                signedNotice(new TradeNotice(List.of("trader"), List.of()), NOW)));
        verify(p2PService, never()).addProtectedStorageEntry(any());

        publish(signedNotice(TRADE_NOTICE, NOW));
        verify(p2PService).addProtectedStorageEntry(any());
    }

    @Test
    void removesMyOlderNoticesOfTheSameTypeWhenPublishing() {
        NoticePayload myOld = new NoticePayload(signedNotice(TRADE_NOTICE, NOW - 1), MY_KEY_PAIR.getPublic());
        NoticePayload myOther = new NoticePayload(signedNotice(NODE_NOTICE, NOW - 1), MY_KEY_PAIR.getPublic());
        NoticePayload ofOtherNode = new NoticePayload(signedNotice(TRADE_NOTICE, NOW - 1),
                Sig.generateKeyPair().getPublic());
        List.of(myOld, myOther, ofOtherNode).forEach(this::add);

        publish(signedNotice(TRADE_NOTICE, NOW));

        verify(p2PService).removeData(myOld);
        verify(p2PService, never()).removeData(myOther);
        verify(p2PService, never()).removeData(ofOtherNode);
    }

    // The nodes of an earlier version cannot read the new one
    @Test
    void keepsMyOlderNoticeOfAnEarlierSchemaVersionWhenPublishing() throws Exception {
        NoticePayload myOlder = myOlderNoticeOfSchemaVersion(Notice.SCHEMA_VERSION - 1);

        publish(signedNotice(SOFTWARE_NOTICE, NOW));

        verify(p2PService, never()).removeData(myOlder);
    }

    @Test
    void removesMyOlderNoticeOfALaterSchemaVersionWhenPublishing() throws Exception {
        NoticePayload myOlder = myOlderNoticeOfSchemaVersion(Notice.SCHEMA_VERSION + 1);

        publish(signedNotice(SOFTWARE_NOTICE, NOW));

        verify(p2PService).removeData(myOlder);
    }

    // There is no second schema version yet
    private NoticePayload myOlderNoticeOfSchemaVersion(int schemaVersion) throws Exception {
        Notice notice = mock(Notice.class);
        when(notice.getSchemaVersion()).thenReturn(schemaVersion);
        when(notice.getType()).thenReturn(NoticeType.SOFTWARE);
        when(notice.getDate()).thenReturn(NOW - 1);
        SignedNotice signedNotice = mock(SignedNotice.class);
        when(signedNotice.getNotice()).thenReturn(notice);
        NoticePayload payload = new NoticePayload(signedNotice, MY_KEY_PAIR.getPublic());
        add(payload);
        return payload;
    }

    @Test
    void removesMyOlderNoticeWithTheSameDateWhenPublishing() {
        SignedNotice first = signedNotice(software("1.0.0"), NOW);
        SignedNotice second = signedNotice(software("2.0.0"), NOW);
        boolean firstIsNewer = Arrays.compareUnsigned(first.getNoticeBytes(), second.getNoticeBytes()) > 0;
        SignedNotice older = firstIsNewer ? second : first;
        SignedNotice newer = firstIsNewer ? first : second;

        NoticePayload myOlderSameDate = new NoticePayload(older, MY_KEY_PAIR.getPublic());
        NoticePayload mySameNotice = new NoticePayload(newer, MY_KEY_PAIR.getPublic());
        List.of(myOlderSameDate, mySameNotice).forEach(this::add);

        publish(newer);

        verify(p2PService).removeData(myOlderSameDate);
        verify(p2PService, never()).removeData(mySameNotice);
    }

    @Test
    void notifiesListenersOnceWithAllChangedNoticesOfABatch() {
        start();
        List<List<Notice>> batches = new ArrayList<>();
        noticeService.addListener(batch -> {
            assertEquals(Optional.of(notice(TRADE_NOTICE, NOW - 1)), noticeService.getNotice(NoticeType.TRADE));
            assertEquals(Optional.of(notice(NODE_NOTICE, NOW - 2)), noticeService.getNotice(NoticeType.NODE));
            batches.add(batch);
        });
        clearInvocations(persistenceManager);

        getNetworkListener().onAdded(List.of(toEntry(signedNotice(TRADE_NOTICE, NOW - 1)),
                toEntry(signedNotice(NODE_NOTICE, NOW - 2))));

        assertEquals(List.of(List.of(notice(TRADE_NOTICE, NOW - 1), notice(NODE_NOTICE, NOW - 2))), batches);
        verify(persistenceManager, times(1)).requestPersistence();
    }

    // A GetDataResponse adds its entries and signals onDataReceived within one task of the user thread
    @Test
    void appliesArrivedNoticesBeforeBootstrapCompletes() {
        when(p2PService.isBootstrapped()).thenReturn(false);
        start();
        Queue<Runnable> tasks = new ArrayDeque<>();
        UserThread.setExecutor(tasks::add);

        receive(signedNotice(TRADE_NOTICE, NOW - 1));
        assertTrue(noticeService.getNotice(NoticeType.TRADE).isEmpty());

        ArgumentCaptor<P2PServiceListener> bootstrapCaptor = ArgumentCaptor.forClass(P2PServiceListener.class);
        verify(p2PService).addP2PServiceListener(bootstrapCaptor.capture());
        bootstrapCaptor.getValue().onDataReceived();

        assertEquals(Optional.of(notice(TRADE_NOTICE, NOW - 1)), noticeService.getNotice(NoticeType.TRADE));
        assertEquals(List.of(notice(TRADE_NOTICE, NOW - 1)), changes);

        // Draining the already-queued user-thread task does not re-apply the batch
        runAll(tasks);
        assertEquals(1, changes.size());
    }

    // The decisions drop the answers of the entries which a notice no longer has
    @Test
    void appliesOnlyTheNewestNoticeOfATypeFromABatch() {
        // The bytes of the older notice are last in unsigned order, so only its date makes it older
        long newerDate = (NOW - HOUR) / 128 * 128;
        SignedNotice older = signedNotice(new TradeNotice(List.of("other.onion:9999"), List.of()), newerDate - 1);
        SignedNotice newer = signedNotice(TRADE_NOTICE, newerDate);
        assertTrue(Arrays.compareUnsigned(older.getNoticeBytes(), newer.getNoticeBytes()) > 0);
        add(older);
        add(newer);
        start();

        assertEquals(List.of(notice(TRADE_NOTICE, newerDate)), changes);

        getNetworkListener().onAdded(List.of(toEntry(signedNotice(NODE_NOTICE, NOW - 2)),
                toEntry(signedNotice(NODE_NOTICE, NOW - 1)),
                toEntry(signedNotice(NODE_NOTICE, NOW, PgpTestKey.generate()))));

        assertEquals(List.of(notice(TRADE_NOTICE, newerDate), notice(NODE_NOTICE, NOW - 1)), changes);
    }

    // A failing listener must not prevent later listeners from seeing the batch
    @Test
    void aFailingListenerDoesNotKeepOtherListenersFromABatch() {
        noticeService.addListener(notices -> {
            throw new IllegalStateException("A listener failed");
        });
        start();

        getNetworkListener().onAdded(List.of(toEntry(signedNotice(TRADE_NOTICE, NOW - 1)),
                toEntry(signedNotice(NODE_NOTICE, NOW - 2))));

        assertEquals(List.of(notice(TRADE_NOTICE, NOW - 1), notice(NODE_NOTICE, NOW - 2)), changes);
        assertEquals(Optional.of(notice(NODE_NOTICE, NOW - 2)), noticeService.getNotice(NoticeType.NODE));
    }

    // Notices with the same date are ordered by their bytes, which are copied when read
    @Test
    void readsTheBytesOfEachNoticeOfABatchOnceForSorting() {
        List<SignedNotice> signedNotices = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            signedNotices.add(spy(signedNotice(new TradeNotice(List.of(i + ".onion:9999"), List.of()), NOW - 100)));
        }
        SignedNotice newest = signedNotices.stream()
                .max(Comparator.comparing(SignedNotice::getNoticeBytes, Arrays::compareUnsigned))
                .orElseThrow();
        signedNotices.forEach(this::add);
        clearInvocations(signedNotices.toArray());

        start();

        assertEquals(1, changes.size());
        for (SignedNotice signedNotice : signedNotices) {
            if (signedNotice != newest) {
                // For sorting, and to compare it with the held notice
                verify(signedNotice, atMost(2)).getNoticeBytes();
            }
        }
    }

    // A data response adds its entries one by one within one task of the user thread
    @Test
    void appliesOnlyTheNewestNoticeOfATypeWhichArrivesWithinOneTask() {
        start();
        Queue<Runnable> tasks = new ArrayDeque<>();
        UserThread.setExecutor(tasks::add);

        receive(signedNotice(new TradeNotice(List.of("other.onion:9999"), List.of()), NOW - 2));
        receive(signedNotice(TRADE_NOTICE, NOW - 1));
        assertEquals(List.of(), changes);
        runAll(tasks);

        assertEquals(List.of(notice(TRADE_NOTICE, NOW - 1)), changes);

        receive(signedNotice(TRADE_NOTICE, NOW));
        assertEquals(1, changes.size());
        runAll(tasks);

        assertEquals(List.of(notice(TRADE_NOTICE, NOW - 1), notice(TRADE_NOTICE, NOW)), changes);
    }

    private static void runAll(Queue<Runnable> tasks) {
        while (!tasks.isEmpty()) {
            tasks.remove().run();
        }
    }

    // Any node can add notices, so sorting must not read them for each comparison. A read notice takes much more memory
    // than its bytes, so it is not kept after the sorting but read again.
    @Test
    void readsEachNoticeOfABatchOnceForSortingAndKeepsNone() throws Exception {
        List<SignedNotice> signedNotices = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            // Distinct dates in a shuffled order
            long date = NOW - 100 + i * 7 % 16;
            SignedNotice signedNotice = spy(signedNotice(new TradeNotice(List.of(i + ".onion:9999"), List.of()), date));
            signedNotices.add(signedNotice);
            add(signedNotice);
        }

        start();

        for (SignedNotice signedNotice : signedNotices) {
            // For sorting, to apply it and to find its signer
            verify(signedNotice, atLeast(2)).getNotice();
            verify(signedNotice, atMost(3)).getNotice();
        }
    }

    // Also a copy with the signature of the original, so the original still arrives
    @Test
    void ignoresANoticeWhichIsNotTheCanonicalEncodingOfItsValues() {
        start();
        SignedNotice signedNotice = signedNotice(TRADE_NOTICE, NOW - 2);
        protobuf.Notice proto = notice(TRADE_NOTICE, NOW - 2).toProtoMessage();
        byte[] withFieldOutsideTheSchema = proto.toBuilder()
                .setTradeNotice(proto.getTradeNotice().toBuilder().setUnknownFields(UNKNOWN_FIELD))
                .build()
                .toByteArray();

        receive(signBytes(withFieldOutsideTheSchema, signerKey(NoticeType.TRADE)));
        receive(new SignedNotice(withFieldOutsideTheSchema, signedNotice.getSignature()));

        assertTrue(changes.isEmpty());
        assertTrue(noticeService.getNotice(NoticeType.TRADE).isEmpty());

        receive(signedNotice);
        assertEquals(List.of(notice(TRADE_NOTICE, NOW - 2)), changes);
    }

    // The nodes of a later version can know the schema version. This one keeps its notice.
    @Test
    void keepsItsNoticeWhenANoticeOfAnUnknownSchemaVersionArrives() {
        start();
        receive(signedNotice(SOFTWARE_NOTICE, NOW - 2));
        byte[] laterVersion = notice(software("9.9.9"), NOW - 1).toProtoMessage().toBuilder()
                .setSchemaVersion(2)
                .build()
                .toByteArray();

        receive(signBytes(laterVersion, 2, signerKey(NoticeType.SOFTWARE)));

        assertEquals(List.of(notice(SOFTWARE_NOTICE, NOW - 2)), changes);
        assertEquals(Optional.of(notice(SOFTWARE_NOTICE, NOW - 2)), noticeService.getNotice(NoticeType.SOFTWARE));
    }

    // A newer notice replaces the current one with all its entries
    @Test
    void refusesToPublishIfTheNoticeOfItsTypeChangedSinceTheSignerStarted() {
        start();
        receive(signedNotice(TRADE_NOTICE, NOW - 2));
        Optional<String> base = noticeService.getNoticeId(NoticeType.TRADE);
        receive(signedNotice(new TradeNotice(List.of("other.onion:9999"), List.of()), NOW - 1));

        assertThrows(IllegalArgumentException.class,
                () -> noticeService.publish(signedNotice(TRADE_NOTICE, NOW), base));
        assertThrows(IllegalArgumentException.class,
                () -> noticeService.publish(signedNotice(TRADE_NOTICE, NOW), Optional.empty()));
        verify(p2PService, never()).addProtectedStorageEntry(any());

        noticeService.publish(signedNotice(TRADE_NOTICE, NOW), noticeService.getNoticeId(NoticeType.TRADE));
        noticeService.publish(signedNotice(NODE_NOTICE, NOW), Optional.empty());
        verify(p2PService, times(2)).addProtectedStorageEntry(any());
    }

    @Test
    void tellsTheSignerIfTheNodeIsNotConnectedYet() {
        when(p2PService.addProtectedStorageEntry(any())).thenThrow(new NetworkNotReadyException());

        assertThrows(IllegalArgumentException.class, () -> publish(signedNotice(TRADE_NOTICE, NOW)));
    }

    // The node sends a notice once, and only to the peers which know notices. Peers of an earlier version and peers
    // which have not told their capabilities yet get none.
    @Test
    void tellsTheSignerIfNoPeerWouldGetTheNotice() {
        when(p2PService.isBootstrapped()).thenReturn(true);
        Connection peerOfEarlierVersion = connection(new Capabilities(Capability.BSQ_SWAP_OFFER));
        Connection peerWithoutKnownCapabilities = connection(new Capabilities());
        NetworkNode networkNode = mock(NetworkNode.class);
        when(p2PService.getNetworkNode()).thenReturn(networkNode);
        when(networkNode.getConfirmedConnections())
                .thenReturn(Set.of(peerOfEarlierVersion, peerWithoutKnownCapabilities));
        SignedNotice signedNotice = signedNotice(TRADE_NOTICE, NOW);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> publish(signedNotice));
        assertTrue(exception.getMessage().startsWith("No connected peer supports Security Advisories"), exception.getMessage());
        verify(p2PService, never()).addProtectedStorageEntry(any());

        Connection peer = connection(new Capabilities(Capability.BSQ_SWAP_OFFER, Capability.SIGNED_NOTICE));
        when(networkNode.getConfirmedConnections()).thenReturn(Set.of(peerOfEarlierVersion, peer));
        publish(signedNotice);
        verify(p2PService).addProtectedStorageEntry(any());
    }

    private static Connection connection(Capabilities capabilities) {
        Connection connection = mock(Connection.class);
        when(connection.getCapabilities()).thenReturn(capabilities);
        return connection;
    }

    // One oversized persisted entry must not cause the whole notice store to be discarded on startup
    @Test
    void dropsOversizedStoredNoticeWithoutLosingValidSiblings() {
        SignedNotice software = signedNotice(SOFTWARE_NOTICE, NOW - 2);
        SignedNotice node = signedNotice(NODE_NOTICE, NOW - 1);
        protobuf.SignedNotice oversizedNotice = protobuf.SignedNotice.newBuilder()
                .setNoticeBytes(ByteString.copyFrom(new byte[SignedNotice.MAX_NOTICE_SIZE + 1]))
                .setSignature(ByteString.copyFrom(new byte[]{1}))
                .build();
        protobuf.SignedNotice oversizedSignature = protobuf.SignedNotice.newBuilder()
                .setNoticeBytes(ByteString.copyFrom(software.getNoticeBytes()))
                .setSignature(ByteString.copyFrom(new byte[SignedNotice.MAX_SIGNATURE_SIZE + 1]))
                .build();
        protobuf.PersistableEnvelope envelope = protobuf.PersistableEnvelope.newBuilder()
                .setNoticeStore(protobuf.NoticeStore.newBuilder()
                        .addSignedNotices(software.toProtoMessage())
                        .addSignedNotices(oversizedNotice)
                        .addSignedNotices(oversizedSignature)
                        .addSignedNotices(node.toProtoMessage()))
                .build();

        CorePersistenceProtoResolver resolver = new CorePersistenceProtoResolver(null, null);
        NoticeStore decoded = (NoticeStore) resolver.fromProto(envelope);

        assertEquals(List.of(software, node), decoded.getSignedNotices());
        NoticeStore restored = restart(SIGNERS, decoded.getSignedNotices());
        assertEquals(Optional.of(notice(SOFTWARE_NOTICE, NOW - 2)), noticeService.getNotice(NoticeType.SOFTWARE));
        assertEquals(Optional.of(notice(NODE_NOTICE, NOW - 1)), noticeService.getNotice(NoticeType.NODE));
        assertEquals(2, restored.getSignedNotices().size());
    }

    private void publish(SignedNotice signedNotice) {
        try {
            noticeService.publish(signedNotice, noticeService.getNoticeId(signedNotice.getNotice().getType()));
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalStateException(e);
        }
    }

    private static SoftwareNotice software(String disableTradeBelowVersion) {
        return new SoftwareNotice(disableTradeBelowVersion, "", false, false, false, false);
    }

    private NoticeService createService(NoticeSigners signers) {
        persistenceManager = mock(PersistenceManager.class);
        KeyRing keyRing = mock(KeyRing.class);
        when(keyRing.getSignatureKeyPair()).thenReturn(MY_KEY_PAIR);
        return new NoticeService(p2PService, keyRing, signers, persistenceManager,
                Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC));
    }

    private void start() {
        noticeService.addListener(changes::addAll);
        noticeService.onAllServicesInitialized();
    }

    private NoticeStore restart(NoticeSigners signers, List<SignedNotice> persisted) {
        noticeService = createService(signers);
        NoticeStore persistedStore = new NoticeStore();
        persistedStore.setAll(persisted);
        doAnswer(invocation -> {
            invocation.getArgument(0, Consumer.class).accept(persistedStore);
            return null;
        }).when(persistenceManager).readPersisted(any(Consumer.class), any());
        noticeService.readPersisted(() -> {
        });
        return getNoticeStore();
    }

    private NoticeStore getNoticeStore() {
        ArgumentCaptor<NoticeStore> captor = ArgumentCaptor.forClass(NoticeStore.class);
        verify(persistenceManager, atLeastOnce()).initialize(captor.capture(), any());
        return captor.getValue();
    }

    private void receive(SignedNotice signedNotice) {
        getNetworkListener().onAdded(List.of(toEntry(signedNotice)));
    }

    private HashMapChangedListener getNetworkListener() {
        ArgumentCaptor<HashMapChangedListener> captor = ArgumentCaptor.forClass(HashMapChangedListener.class);
        verify(p2PService, atLeastOnce()).addHashSetChangedListener(captor.capture());
        return captor.getValue();
    }

    private void add(SignedNotice signedNotice) {
        add(new NoticePayload(signedNotice, Sig.generateKeyPair().getPublic()));
    }

    private void add(NoticePayload payload) {
        dataMap.put(new P2PDataStorage.ByteArray(new byte[]{(byte) dataMap.size()}), toEntry(payload));
    }

    private static ProtectedStorageEntry toEntry(SignedNotice signedNotice) {
        return toEntry(new NoticePayload(signedNotice, Sig.generateKeyPair().getPublic()));
    }

    private static ProtectedStorageEntry toEntry(NoticePayload payload) {
        ProtectedStorageEntry entry = mock(ProtectedStorageEntry.class);
        when(entry.getProtectedStoragePayload()).thenReturn(payload);
        return entry;
    }
}
