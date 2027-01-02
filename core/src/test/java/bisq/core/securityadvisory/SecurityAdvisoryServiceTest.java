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

import bisq.core.proto.persistable.CorePersistenceProtoResolver;

import bisq.network.p2p.NetworkNotReadyException;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.P2PServiceListener;
import bisq.network.p2p.network.Connection;
import bisq.network.p2p.network.NetworkNode;
import bisq.network.p2p.peers.Broadcaster;
import bisq.network.p2p.storage.HashMapChangedListener;
import bisq.network.p2p.storage.P2PDataStorage;
import bisq.network.p2p.storage.messages.AddDataMessage;
import bisq.network.p2p.storage.messages.BroadcastMessage;
import bisq.network.p2p.storage.messages.RemoveDataMessage;
import bisq.network.p2p.storage.payload.ProtectedStorageEntry;
import bisq.network.p2p.storage.persistence.AppendOnlyDataStoreService;
import bisq.network.p2p.storage.persistence.ProtectedDataStoreService;
import bisq.network.p2p.storage.persistence.RemovedPayloadsService;
import bisq.network.p2p.storage.persistence.ResourceDataStoreService;

import bisq.common.UserThread;
import bisq.common.app.Capabilities;
import bisq.common.app.Capability;
import bisq.common.config.Config;
import bisq.common.crypto.Hash;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.Sig;
import bisq.common.persistence.PersistenceManager;
import bisq.common.util.Hex;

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
import java.util.stream.LongStream;
import java.util.stream.Stream;

import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.Answer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.NODE_SECURITY_ADVISORY;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.SIGNERS;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.SOFTWARE_SECURITY_ADVISORY;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.TRADE_SECURITY_ADVISORY;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.UNKNOWN_FIELD;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.securityAdvisory;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.otherSignerKey;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.sign;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.signBytes;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.signedSecurityAdvisory;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.signerKey;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.toSigner;
import static bisq.core.securityadvisory.SecurityAdvisoryFixtures.withOtherSignatureEncoding;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
public class SecurityAdvisoryServiceTest {
    private static final long NOW = TimeUnit.DAYS.toMillis(20_000);
    private static final long HOUR = TimeUnit.HOURS.toMillis(1);
    private static final KeyPair MY_KEY_PAIR = Sig.generateKeyPair();

    private final Map<P2PDataStorage.ByteArray, ProtectedStorageEntry> dataMap = new LinkedHashMap<>();
    private final P2PService p2PService = mock(P2PService.class);
    private PersistenceManager<SecurityAdvisoryStore> persistenceManager;
    private final List<SecurityAdvisory> changes = new ArrayList<>();
    private SecurityAdvisoryService securityAdvisoryService;

    private Executor previousExecutor;

    @BeforeEach
    void setUp() {
        // The security advisories which arrive within a task of the user thread apply after it
        previousExecutor = UserThread.getExecutor();
        UserThread.setExecutor(Runnable::run);
        when(p2PService.getDataMap()).thenReturn(dataMap);
        when(p2PService.addProtectedStorageEntry(any())).thenReturn(true);
        securityAdvisoryService = createService(SIGNERS);
    }

    @AfterEach
    void tearDown() {
        UserThread.setExecutor(previousExecutor);
    }

    @Test
    void holdsTheNewestSecurityAdvisoryOfEachType() {
        start();

        receive(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2));
        receive(signedSecurityAdvisory(SOFTWARE_SECURITY_ADVISORY, NOW - 3));
        receive(signedSecurityAdvisory(NODE_SECURITY_ADVISORY, NOW - 1));
        receive(signedSecurityAdvisory(new TradeSecurityAdvisory(List.of(), List.of()), NOW - 3));

        assertEquals(Optional.of(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE));
        assertEquals(Optional.of(securityAdvisory(SOFTWARE_SECURITY_ADVISORY, NOW - 3)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.SOFTWARE));
        assertEquals(Optional.of(securityAdvisory(NODE_SECURITY_ADVISORY, NOW - 1)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.NODE));
        assertEquals(3, changes.size());
    }

    @Test
    void aNewerSecurityAdvisoryReplacesTheOlderOneEntirely() {
        start();
        receive(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2));

        TradeSecurityAdvisory empty = new TradeSecurityAdvisory(List.of(), List.of());
        receive(signedSecurityAdvisory(empty, NOW - 1));

        assertEquals(Optional.of(securityAdvisory(empty, NOW - 1)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE));
        assertEquals(List.of(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2), securityAdvisory(empty, NOW - 1)), changes);
    }

    @Test
    void readsTheSecurityAdvisoriesReceivedBeforeTheStart() {
        add(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW));

        start();

        assertEquals(Optional.of(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE));
    }

    @Test
    void publishDrainsPendingArrivalsBeforeCheckingBaseSecurityAdvisoryId() {
        Queue<Runnable> queued = new ArrayDeque<>();
        UserThread.setExecutor(queued::add);
        start();

        SignedSecurityAdvisory first = signedSecurityAdvisory(new TradeSecurityAdvisory(List.of("a.onion:9999"), List.of()), NOW - 20);
        receive(first);
        queued.remove().run();
        Optional<String> baseId = securityAdvisoryService.getSecurityAdvisoryId(SecurityAdvisoryType.TRADE);

        // A newer security advisory arrives, with its admission still queued behind publish
        SignedSecurityAdvisory concurrent = signedSecurityAdvisory(new TradeSecurityAdvisory(List.of("b.onion:9999"), List.of()), NOW - 10);
        receive(concurrent);

        SignedSecurityAdvisory draft = signedSecurityAdvisory(new TradeSecurityAdvisory(List.of("c.onion:9999"), List.of()), NOW - 5);
        assertThrows(IllegalArgumentException.class, () -> securityAdvisoryService.publish(draft, baseId));
        verify(p2PService, never()).addProtectedStorageEntry(any());
        assertEquals(Optional.of(securityAdvisory(new TradeSecurityAdvisory(List.of("b.onion:9999"), List.of()), NOW - 10)),
                securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE));
    }

    @Test
    void choosesTheSameOfTwoSecurityAdvisoriesWithTheSameDateInAnyOrder() throws Exception {
        SignedSecurityAdvisory first = signedSecurityAdvisory(software("1.0.0"), NOW);
        SignedSecurityAdvisory second = signedSecurityAdvisory(software("2.0.0"), NOW);
        start();
        receive(first);
        receive(second);
        Optional<SecurityAdvisory> chosen = securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.SOFTWARE);

        securityAdvisoryService = createService(SIGNERS);
        start();
        receive(second);
        receive(first);

        assertEquals(chosen, securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.SOFTWARE));
        SignedSecurityAdvisory last = Arrays.compareUnsigned(first.getSecurityAdvisoryBytes(), second.getSecurityAdvisoryBytes()) > 0 ? first : second;
        assertEquals(last.getSecurityAdvisory(), chosen.orElseThrow());
    }

    @Test
    void theIdTellsApartSecurityAdvisoriesWithTheSameDate() {
        SignedSecurityAdvisory first = signedSecurityAdvisory(software("1.0.0"), NOW);
        SignedSecurityAdvisory second = signedSecurityAdvisory(software("2.0.0"), NOW);
        boolean isFirstChosen = Arrays.compareUnsigned(first.getSecurityAdvisoryBytes(), second.getSecurityAdvisoryBytes()) > 0;
        start();
        assertEquals(Optional.empty(), securityAdvisoryService.getSecurityAdvisoryId(SecurityAdvisoryType.SOFTWARE));

        receive(isFirstChosen ? second : first);
        String id = securityAdvisoryService.getSecurityAdvisoryId(SecurityAdvisoryType.SOFTWARE).orElseThrow();
        receive(isFirstChosen ? second : first);
        assertEquals(id, securityAdvisoryService.getSecurityAdvisoryId(SecurityAdvisoryType.SOFTWARE).orElseThrow());

        receive(isFirstChosen ? first : second);
        assertEquals(2, changes.size());
        assertTrue(!id.equals(securityAdvisoryService.getSecurityAdvisoryId(SecurityAdvisoryType.SOFTWARE).orElseThrow()));
    }

    @Test
    void ignoresSecurityAdvisoriesWhichAreNotValid() {
        start();

        receive(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW, PgpTestKey.generate()));
        receive(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW, signerKey(SecurityAdvisoryType.NODE)));
        receive(withOtherSignatureEncoding(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW)));
        String otherNetwork = Config.baseCurrencyNetwork().isMainnet() ? "BTC_REGTEST" : "BTC_MAINNET";
        receive(sign(new SecurityAdvisory(otherNetwork, NOW, TRADE_SECURITY_ADVISORY), signerKey(SecurityAdvisoryType.TRADE)));
        receive(signedSecurityAdvisory(new TradeSecurityAdvisory(List.of("Trader.onion:9999"), List.of()), NOW));
        receive(signBytes(protobuf.SecurityAdvisory.newBuilder().setSchemaVersion(1).setNetwork("BTC_MAINNET").setDate(NOW)
                .build()
                .toByteArray(), signerKey(SecurityAdvisoryType.TRADE)));
        receive(signBytes(new byte[]{1, 2, 3}, signerKey(SecurityAdvisoryType.TRADE)));
        receive(SignedSecurityAdvisory.fromProto(protobuf.SignedSecurityAdvisory.getDefaultInstance()));

        assertTrue(changes.isEmpty());
        assertTrue(securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE).isEmpty());
    }

    @Test
    void aSecurityAdvisoryFromTheNetworkHasAValidDate() {
        start();

        receive(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - SecurityAdvisoryPayload.TTL - 1));
        receive(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW + 2 * HOUR + 1));
        receive(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, Long.MIN_VALUE));
        receive(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, Long.MAX_VALUE));
        assertTrue(changes.isEmpty());

        receive(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - SecurityAdvisoryPayload.TTL));
        receive(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW + 2 * HOUR));
        assertEquals(2, changes.size());
    }

    @Test
    void aSecurityAdvisoryStaysWhenItLeavesTheNetwork() {
        start();
        SignedSecurityAdvisory signedSecurityAdvisory = signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW);
        receive(signedSecurityAdvisory);

        getNetworkListener().onRemoved(List.of(toEntry(signedSecurityAdvisory)));

        assertEquals(Optional.of(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE));
    }

    // A peer can remove the newer security advisory and offer the older one again
    @Test
    void anOlderSecurityAdvisoryDoesNotComeBackAlsoAfterARestart() {
        SignedSecurityAdvisory older = signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2);
        TradeSecurityAdvisory lifted = new TradeSecurityAdvisory(List.of(), List.of());
        SignedSecurityAdvisory newer = signedSecurityAdvisory(lifted, NOW - 1);
        start();
        receive(newer);
        getNetworkListener().onRemoved(List.of(toEntry(newer)));
        receive(older);
        assertEquals(Optional.of(securityAdvisory(lifted, NOW - 1)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE));

        SecurityAdvisoryStore persisted = getSecurityAdvisoryStore();
        add(older);
        restart(SIGNERS, persisted.getSignedSecurityAdvisories());
        securityAdvisoryService.onAllServicesInitialized();
        receive(older);

        assertEquals(Optional.of(securityAdvisory(lifted, NOW - 1)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE));
    }

    @Test
    void keepsAnOldSecurityAdvisoryAfterARestart() {
        SignedSecurityAdvisory old = signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2 * SecurityAdvisoryPayload.TTL);

        restart(SIGNERS, List.of(old));

        assertEquals(Optional.of(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2 * SecurityAdvisoryPayload.TTL)),
                securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE));
    }

    // A stored security advisory passes the checks of a security advisory from the network again, except for its age
    @Test
    void dropsAStoredSecurityAdvisoryWhichIsNotValid() {
        String otherNetwork = Config.baseCurrencyNetwork().isMainnet() ? "BTC_REGTEST" : "BTC_MAINNET";
        SignedSecurityAdvisory forOtherNetwork = sign(new SecurityAdvisory(otherNetwork, NOW, TRADE_SECURITY_ADVISORY), signerKey(SecurityAdvisoryType.TRADE));
        SignedSecurityAdvisory withInvalidValue = signedSecurityAdvisory(new NodeSecurityAdvisory(List.of("Mediator.onion:9999"), List.of(),
                List.of(), List.of(), List.of()), NOW);
        SignedSecurityAdvisory unreadable = signBytes(new byte[]{1, 2, 3}, signerKey(SecurityAdvisoryType.SOFTWARE));
        byte[] bytesWithFieldOutsideTheSchema = securityAdvisory(SOFTWARE_SECURITY_ADVISORY, NOW).toProtoMessage().toBuilder()
                .setUnknownFields(UNKNOWN_FIELD)
                .build()
                .toByteArray();
        SignedSecurityAdvisory withFieldOutsideTheSchema = signBytes(bytesWithFieldOutsideTheSchema,
                signerKey(SecurityAdvisoryType.SOFTWARE));
        // The signature of the security advisory without that field
        SignedSecurityAdvisory changedWithFieldOutsideTheSchema = new SignedSecurityAdvisory(bytesWithFieldOutsideTheSchema,
                signedSecurityAdvisory(SOFTWARE_SECURITY_ADVISORY, NOW).getSignature());

        SecurityAdvisoryStore securityAdvisoryStore = restart(SIGNERS, List.of(forOtherNetwork, withInvalidValue, unreadable,
                withFieldOutsideTheSchema, changedWithFieldOutsideTheSchema));

        assertTrue(securityAdvisoryStore.getSignedSecurityAdvisories().isEmpty());
        for (SecurityAdvisoryType type : SecurityAdvisoryType.values()) {
            assertTrue(securityAdvisoryService.getSecurityAdvisory(type).isEmpty(), type.name());
        }
    }

    @Test
    void dropsAStoredSecurityAdvisoryWhoseSignerIsNotInTheReleaseAnymore() {
        SignedSecurityAdvisory signedSecurityAdvisory = signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW);
        SignedSecurityAdvisory ofOtherType = signedSecurityAdvisory(NODE_SECURITY_ADVISORY, NOW);
        SecurityAdvisorySigners newSigners = new SecurityAdvisorySigners(Map.of(SecurityAdvisoryType.TRADE, List.of(toSigner(PgpTestKey.generate())),
                SecurityAdvisoryType.NODE, List.of(toSigner(PgpTestKey.generate()), toSigner(signerKey(SecurityAdvisoryType.TRADE)))));

        SecurityAdvisoryStore securityAdvisoryStore = restart(newSigners, List.of(signedSecurityAdvisory, ofOtherType));

        assertTrue(securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE).isEmpty());
        assertTrue(securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.NODE).isEmpty());
        assertTrue(securityAdvisoryStore.getSignedSecurityAdvisories().isEmpty());
    }

    // Each type has several signers, and the newest security advisory counts whoever of them has signed it
    @Test
    void holdsTheNewestSecurityAdvisoryOfSeveralSignersAndItsSignerAlsoAfterARestart() {
        SignedSecurityAdvisory older = signedSecurityAdvisory(software("1.0.0"), NOW - 2, signerKey(SecurityAdvisoryType.SOFTWARE));
        SignedSecurityAdvisory newer = signedSecurityAdvisory(software("2.0.0"), NOW - 1, otherSignerKey(SecurityAdvisoryType.SOFTWARE));
        Optional<SecurityAdvisorySigner> newerSigner = Optional.of(toSigner(otherSignerKey(SecurityAdvisoryType.SOFTWARE)));
        for (List<SignedSecurityAdvisory> arrivals : List.of(List.of(older, newer), List.of(newer, older))) {
            securityAdvisoryService = createService(SIGNERS);
            start();
            assertEquals(Optional.empty(), securityAdvisoryService.getSigner(SecurityAdvisoryType.SOFTWARE));
            arrivals.forEach(this::receive);

            assertEquals(Optional.of(securityAdvisory(software("2.0.0"), NOW - 1)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.SOFTWARE));
            assertEquals(newerSigner, securityAdvisoryService.getSigner(SecurityAdvisoryType.SOFTWARE));

            restart(SIGNERS, List.copyOf(getSecurityAdvisoryStore().getSignedSecurityAdvisories()));
            assertEquals(Optional.of(securityAdvisory(software("2.0.0"), NOW - 1)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.SOFTWARE));
            assertEquals(newerSigner, securityAdvisoryService.getSigner(SecurityAdvisoryType.SOFTWARE));
        }
    }

    // Two stored security advisories of one type can only come from an edited file
    @Test
    void keepsTheNewestStoredSecurityAdvisoryOfEachType() throws Exception {
        SignedSecurityAdvisory older = signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2);
        SignedSecurityAdvisory newer = signedSecurityAdvisory(new TradeSecurityAdvisory(List.of(), List.of()), NOW - 1);

        SecurityAdvisoryStore securityAdvisoryStore = restart(SIGNERS, List.of(newer, older));

        assertEquals(List.of(newer), securityAdvisoryStore.getSignedSecurityAdvisories());
        assertEquals(Optional.of(newer.getSecurityAdvisory()), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE));
    }

    @Test
    void restoresTheChoicesOfTheUser() {
        SecurityAdvisoryChoices choices = new SecurityAdvisoryChoices();
        choices.setArrivalChoice(ArrivalChoice.REJECT);
        choices.getAnswerByEntry().put("TRADER/a.onion:9999", true);
        SecurityAdvisoryStore persisted = new SecurityAdvisoryStore();
        persisted.getChoices().setAll(choices);

        securityAdvisoryService = createService(SIGNERS);
        doAnswer(invocation -> {
            invocation.getArgument(0, Consumer.class).accept(persisted);
            return null;
        }).when(persistenceManager).readPersisted(any(Consumer.class), any());
        securityAdvisoryService.readPersisted(() -> {
        });

        assertEquals(choices.toProtoMessage(), securityAdvisoryService.getChoices().toProtoMessage());
        assertEquals(choices.toProtoMessage(), getSecurityAdvisoryStore().getChoices().toProtoMessage());
    }

    @Test
    void persistsTheSecurityAdvisories() {
        start();
        SignedSecurityAdvisory trade = signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW);
        SignedSecurityAdvisory node = signedSecurityAdvisory(NODE_SECURITY_ADVISORY, NOW);
        receive(trade);
        receive(node);
        verify(persistenceManager, times(2)).requestPersistence();

        protobuf.PersistableEnvelope proto = (protobuf.PersistableEnvelope) getSecurityAdvisoryStore().toProtoMessage();
        SecurityAdvisoryStore restored = SecurityAdvisoryStore.fromProto(proto.getSecurityAdvisoryStore());

        assertEquals(List.of(trade, node), restored.getSignedSecurityAdvisories());
    }

    // Other nodes would ignore it, while its signers rely on it
    @Test
    void aNewSecurityAdvisoryIsNewerThanTheHeldSecurityAdvisoryOfItsType() {
        start();
        assertEquals(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW), securityAdvisoryService.newSecurityAdvisory(TRADE_SECURITY_ADVISORY));

        // The clock of its signer was ahead
        receive(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW + HOUR));
        assertEquals(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW + HOUR + 1), securityAdvisoryService.newSecurityAdvisory(TRADE_SECURITY_ADVISORY));
        assertEquals(securityAdvisory(SOFTWARE_SECURITY_ADVISORY, NOW), securityAdvisoryService.newSecurityAdvisory(SOFTWARE_SECURITY_ADVISORY));

        receive(signedSecurityAdvisory(NODE_SECURITY_ADVISORY, NOW - HOUR));
        assertEquals(securityAdvisory(NODE_SECURITY_ADVISORY, NOW), securityAdvisoryService.newSecurityAdvisory(NODE_SECURITY_ADVISORY));
    }

    @Test
    void refusesToPublishASecurityAdvisoryWhichIsOlderThanTheCurrentOne() {
        start();
        SignedSecurityAdvisory current = signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1);
        receive(current);

        assertThrows(IllegalArgumentException.class, () -> publish(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2)));
        verify(p2PService, never()).addProtectedStorageEntry(any());

        publish(current);
        publish(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW));
        verify(p2PService, times(2)).addProtectedStorageEntry(any());
    }

    @Test
    void publishesOnlyWhatOtherNodesAccept() {
        assertThrows(IllegalArgumentException.class, () -> publish(
                signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW, PgpTestKey.generate())));
        assertThrows(IllegalArgumentException.class, () -> publish(
                signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW + 3 * HOUR)));
        assertThrows(IllegalArgumentException.class, () -> publish(
                signedSecurityAdvisory(new TradeSecurityAdvisory(List.of("trader"), List.of()), NOW)));
        verify(p2PService, never()).addProtectedStorageEntry(any());

        publish(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW));
        verify(p2PService).addProtectedStorageEntry(any());
    }

    @Test
    void removesMyOlderSecurityAdvisoriesOfTheSameTypeWhenPublishing() {
        SecurityAdvisoryPayload myOld = new SecurityAdvisoryPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1), MY_KEY_PAIR.getPublic());
        SecurityAdvisoryPayload myOther = new SecurityAdvisoryPayload(signedSecurityAdvisory(NODE_SECURITY_ADVISORY, NOW - 1), MY_KEY_PAIR.getPublic());
        SecurityAdvisoryPayload ofOtherNode = new SecurityAdvisoryPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1),
                Sig.generateKeyPair().getPublic());
        List.of(myOld, myOther, ofOtherNode).forEach(this::add);

        publish(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW));

        verify(p2PService).removeData(myOld);
        verify(p2PService, never()).removeData(myOther);
        verify(p2PService, never()).removeData(ofOtherNode);
    }

    // The nodes of an earlier version cannot read the new one
    @Test
    void keepsMyOlderSecurityAdvisoryOfAnEarlierSchemaVersionWhenPublishing() throws Exception {
        SecurityAdvisoryPayload myOlder = myOlderSecurityAdvisoryOfSchemaVersion(SecurityAdvisory.SCHEMA_VERSION - 1);

        publish(signedSecurityAdvisory(SOFTWARE_SECURITY_ADVISORY, NOW));

        verify(p2PService, never()).removeData(myOlder);
    }

    @Test
    void removesMyOlderSecurityAdvisoryOfALaterSchemaVersionWhenPublishing() throws Exception {
        SecurityAdvisoryPayload myOlder = myOlderSecurityAdvisoryOfSchemaVersion(SecurityAdvisory.SCHEMA_VERSION + 1);

        publish(signedSecurityAdvisory(SOFTWARE_SECURITY_ADVISORY, NOW));

        verify(p2PService).removeData(myOlder);
    }

    // There is no second schema version yet
    private SecurityAdvisoryPayload myOlderSecurityAdvisoryOfSchemaVersion(int schemaVersion) throws Exception {
        SecurityAdvisory securityAdvisory = mock(SecurityAdvisory.class);
        when(securityAdvisory.getSchemaVersion()).thenReturn(schemaVersion);
        when(securityAdvisory.getType()).thenReturn(SecurityAdvisoryType.SOFTWARE);
        when(securityAdvisory.getDate()).thenReturn(NOW - 1);
        byte[] bytes = {(byte) schemaVersion};
        when(securityAdvisory.encodeCanonical()).thenReturn(bytes);
        SignedSecurityAdvisory signedSecurityAdvisory = mock(SignedSecurityAdvisory.class);
        when(signedSecurityAdvisory.getSecurityAdvisory()).thenReturn(securityAdvisory);
        when(signedSecurityAdvisory.getSecurityAdvisoryBytes()).thenReturn(bytes);
        // Of the key which signs the new one, as a publication removes only the older ones of its own key
        byte[] signature = signBytes(bytes, schemaVersion, signerKey(SecurityAdvisoryType.SOFTWARE)).getSignature();
        when(signedSecurityAdvisory.getSignature()).thenReturn(signature);
        byte[] encoded = new SignedSecurityAdvisory(bytes, signature).encodeCanonical();
        when(signedSecurityAdvisory.encodeCanonical()).thenReturn(encoded);
        SecurityAdvisoryPayload payload = new SecurityAdvisoryPayload(signedSecurityAdvisory, MY_KEY_PAIR.getPublic());
        add(payload);
        return payload;
    }

    @Test
    void removesMyOlderSecurityAdvisoryWithTheSameDateWhenPublishing() {
        SignedSecurityAdvisory first = signedSecurityAdvisory(software("1.0.0"), NOW);
        SignedSecurityAdvisory second = signedSecurityAdvisory(software("2.0.0"), NOW);
        boolean firstIsNewer = Arrays.compareUnsigned(first.getSecurityAdvisoryBytes(), second.getSecurityAdvisoryBytes()) > 0;
        SignedSecurityAdvisory older = firstIsNewer ? second : first;
        SignedSecurityAdvisory newer = firstIsNewer ? first : second;

        SecurityAdvisoryPayload myOlderSameDate = new SecurityAdvisoryPayload(older, MY_KEY_PAIR.getPublic());
        SecurityAdvisoryPayload mySameSecurityAdvisory = new SecurityAdvisoryPayload(newer, MY_KEY_PAIR.getPublic());
        List.of(myOlderSameDate, mySameSecurityAdvisory).forEach(this::add);

        publish(newer);

        verify(p2PService).removeData(myOlderSameDate);
        verify(p2PService, never()).removeData(mySameSecurityAdvisory);
    }

    // A version of Bisq which does not list the key of the new one refuses it, and still needs the older one of a key
    // which it lists. The node does not know the keys which the other versions list.
    @Test
    void keepsMyOlderSecurityAdvisoriesOfOtherKeysWhenPublishing() {
        SecurityAdvisoryPayload ofSameKey = myPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1));
        SecurityAdvisoryPayload ofOtherKey = myPayload(
                signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2, otherSignerKey(SecurityAdvisoryType.TRADE)));
        // This version does not list it, an earlier one may
        SecurityAdvisoryPayload ofUnlistedKey = myPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 3, PgpTestKey.generate()));
        List.of(ofSameKey, ofOtherKey, ofUnlistedKey).forEach(this::add);
        when(p2PService.removeData(any())).thenReturn(true);

        assertEquals(1, securityAdvisoryService.publish(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW), Optional.empty()));

        verify(p2PService).removeData(ofSameKey);
        verify(p2PService, never()).removeData(ofOtherKey);
        verify(p2PService, never()).removeData(ofUnlistedKey);
    }

    @Test
    void publishingReportsHowManyOfMyOlderSecurityAdvisoriesItRemoved() {
        SecurityAdvisoryPayload removed = myPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1));
        SecurityAdvisoryPayload alsoRemoved = myPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2));
        SecurityAdvisoryPayload notRemoved = myPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 3));
        List.of(removed, alsoRemoved, notRemoved).forEach(this::add);
        when(p2PService.removeData(removed)).thenReturn(true);
        when(p2PService.removeData(alsoRemoved)).thenReturn(true);

        SignedSecurityAdvisory trade = signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW);
        assertEquals(2, securityAdvisoryService.publish(trade, Optional.empty()));
        assertEquals(0, securityAdvisoryService.publish(signedSecurityAdvisory(NODE_SECURITY_ADVISORY, NOW), Optional.empty()));
    }

    // The node of another signer has published the newer one, or this node has published it before the older ones
    // arrived, so the publication has not removed them
    @Test
    void listsMySecurityAdvisoriesWhichAreOlderThanTheHeldOne() {
        OlderSecurityAdvisories older = addOlderSecurityAdvisories();

        assertEquals(List.of(
                        older(older.mine().get(0), NOW - 3, Optional.of(toSigner(signerKey(SecurityAdvisoryType.TRADE)))),
                        older(older.mine().get(1), NOW - 4, Optional.of(toSigner(otherSignerKey(SecurityAdvisoryType.TRADE))))),
                securityAdvisoryService.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE));
        assertEquals(List.of(), securityAdvisoryService.getMyOlderSecurityAdvisories(SecurityAdvisoryType.NODE));
        assertEquals(List.of(), securityAdvisoryService.getMyOlderSecurityAdvisories(SecurityAdvisoryType.SOFTWARE));
        verify(p2PService, never()).removeData(any());
    }

    // A removal ends no security advisory, so the one which the node holds has to stay for the nodes which start
    @Test
    void removesOnlyMySecurityAdvisoriesWhichAreOlderThanTheHeldOne() {
        OlderSecurityAdvisories older = addOlderSecurityAdvisories();
        when(p2PService.removeData(any())).thenReturn(true);

        assertEquals(2, removeWhatTheWindowLists(SecurityAdvisoryType.TRADE));

        older.mine().forEach(payload -> verify(p2PService).removeData(payload));
        older.others().forEach(payload -> verify(p2PService, never()).removeData(payload));
        assertEquals(0, removeWhatTheWindowLists(SecurityAdvisoryType.NODE));
        assertEquals(0, removeWhatTheWindowLists(SecurityAdvisoryType.SOFTWARE));
        verify(p2PService, times(2)).removeData(any());
    }

    @Test
    void countsOnlyTheOlderSecurityAdvisoriesWhichTheNodeHasRemoved() {
        OlderSecurityAdvisories older = addOlderSecurityAdvisories();
        when(p2PService.removeData(older.mine().get(0))).thenReturn(true);

        assertEquals(1, removeWhatTheWindowLists(SecurityAdvisoryType.TRADE));
    }

    @Test
    void refusesToRemoveMyOlderSecurityAdvisoriesWhileTheNodeIsNotConnected() {
        addOlderSecurityAdvisories();
        when(p2PService.removeData(any())).thenThrow(new NetworkNotReadyException());

        String message = assertThrows(IllegalArgumentException.class,
                () -> removeWhatTheWindowLists(SecurityAdvisoryType.TRADE)).getMessage();
        assertEquals("Wait for Bisq to connect to the P2P network and try again.", message);
    }

    // The node forgets an entry which it removes, so it could not repeat a removal which has reached no peer
    @Test
    void keepsMyOlderSecurityAdvisoriesWhileNoPeerWouldGetTheirRemoval() {
        addOlderSecurityAdvisories();
        when(p2PService.isBootstrapped()).thenReturn(true);
        NetworkNode networkNode = mock(NetworkNode.class);
        when(p2PService.getNetworkNode()).thenReturn(networkNode);
        Connection peerOfEarlierVersion = connection(new Capabilities(Capability.BSQ_SWAP_OFFER));
        Connection peer = connection(new Capabilities(Capability.SIGNED_SECURITY_ADVISORY));
        when(networkNode.getConfirmedConnections()).thenReturn(Set.of(peerOfEarlierVersion));
        when(p2PService.removeData(any())).thenReturn(true);

        String message = assertThrows(IllegalArgumentException.class,
                () -> removeWhatTheWindowLists(SecurityAdvisoryType.TRADE)).getMessage();
        assertEquals("No connected peer supports Security Advisories. Try again later.", message);
        verify(p2PService, never()).removeData(any());
        // Nothing to remove, so nothing to send
        assertEquals(0, removeWhatTheWindowLists(SecurityAdvisoryType.NODE));

        when(networkNode.getConfirmedConnections()).thenReturn(Set.of(peerOfEarlierVersion, peer));
        assertEquals(2, removeWhatTheWindowLists(SecurityAdvisoryType.TRADE));
    }

    // With the P2P data of the node and of a peer instead of mocks
    // So the signers withdraw a security advisory. The older one is valid for the rest of its 180 days, and any node can
    // publish it again.
    @Test
    void aSecurityAdvisoryWithoutEntriesEndsTheHeldOneForGood() {
        SignedSecurityAdvisory withEntries = signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1);
        SignedSecurityAdvisory withoutEntries = signedSecurityAdvisory(new TradeSecurityAdvisory(List.of(), List.of()), NOW);
        start();
        receive(withEntries);
        assertFalse(securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE).orElseThrow().getContent().getEntries().isEmpty());

        receive(withoutEntries);
        receive(withEntries);

        assertEquals(List.of(), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE).orElseThrow().getContent().getEntries());
        assertEquals(List.of(withoutEntries), getSecurityAdvisoryStore().getSignedSecurityAdvisories());
    }

    @Test
    void onlyTheLastOfSeveralPublicationsWithTheSameKeyStaysInTheNetwork() throws Exception {
        P2PDataStorage peerStorage = createStorage(mock(Broadcaster.class));
        Broadcaster broadcaster = mock(Broadcaster.class);
        Answer<Void> sendToPeer = invocation -> {
            BroadcastMessage message = invocation.getArgument(0);
            if (message instanceof AddDataMessage add) {
                assertTrue(peerStorage.addProtectedStorageEntry(add.getProtectedStorageEntry(), null, null));
            } else {
                assertTrue(peerStorage.remove(((RemoveDataMessage) message).getProtectedStorageEntry(), null));
            }
            return null;
        };
        doAnswer(sendToPeer).when(broadcaster).broadcast(any(), any());
        doAnswer(sendToPeer).when(broadcaster).broadcast(any(), any(), any());
        P2PDataStorage storage = createStorage(broadcaster);
        when(p2PService.getDataMap()).thenReturn(storage.getMap());
        when(p2PService.addProtectedStorageEntry(any())).thenAnswer(invocation -> {
            ProtectedStorageEntry entry = storage.getProtectedStorageEntry(invocation.getArgument(0), MY_KEY_PAIR);
            boolean added = storage.addProtectedStorageEntry(entry, null, null);
            getNetworkListener().onAdded(List.of(entry));
            return added;
        });
        when(p2PService.removeData(any())).thenAnswer(invocation ->
                storage.remove(storage.getProtectedStorageEntry(invocation.getArgument(0), MY_KEY_PAIR), null));
        start();

        List<SignedSecurityAdvisory> published = LongStream.rangeClosed(NOW - 2, NOW)
                .mapToObj(date -> signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, date))
                .toList();
        List<Integer> numRemoved = published.stream()
                .map(signedSecurityAdvisory -> securityAdvisoryService.publish(signedSecurityAdvisory,
                        securityAdvisoryService.getSecurityAdvisoryId(SecurityAdvisoryType.TRADE)))
                .toList();

        assertEquals(List.of(0, 1, 1), numRemoved);
        // Another signature of the same security advisory would contain another time
        SecurityAdvisoryPayload last = myPayload(published.get(2));
        for (P2PDataStorage each : List.of(storage, peerStorage)) {
            assertEquals(List.of(last), each.getMap().values().stream()
                    .map(ProtectedStorageEntry::getProtectedStoragePayload)
                    .toList());
        }
        // So the window has nothing to offer
        assertEquals(List.of(), securityAdvisoryService.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE));

        // The older one of another key stays, and the window offers it
        assertEquals(0, securityAdvisoryService.publish(
                signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW + 1, otherSignerKey(SecurityAdvisoryType.TRADE)),
                securityAdvisoryService.getSecurityAdvisoryId(SecurityAdvisoryType.TRADE)));
        assertEquals(1, securityAdvisoryService.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE).size());
        assertEquals(1, removeWhatTheWindowLists(SecurityAdvisoryType.TRADE));
        assertEquals(1, storage.getMap().size());
        assertEquals(1, peerStorage.getMap().size());
    }

    private static P2PDataStorage createStorage(Broadcaster broadcaster) {
        return new P2PDataStorage(mock(NetworkNode.class), broadcaster, mock(AppendOnlyDataStoreService.class),
                mock(ProtectedDataStoreService.class), mock(ResourceDataStoreService.class), mock(PersistenceManager.class),
                mock(RemovedPayloadsService.class), Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC), 1000,
                P2PDataStorage.getDefaultMaxSize());
    }

    // The list above the button is what the signer agrees to
    @Test
    void refusesToRemoveOtherOlderSecurityAdvisoriesThanTheOnesWhichTheSignerHasSeen() {
        OlderSecurityAdvisories older = addOlderSecurityAdvisories();
        when(p2PService.removeData(any())).thenReturn(true);
        Optional<String> baseId = securityAdvisoryService.getSecurityAdvisoryId(SecurityAdvisoryType.TRADE);
        List<SecurityAdvisoryService.OlderSecurityAdvisory> seen = securityAdvisoryService.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE);

        // Another older one of this node arrives
        add(myPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 6)));

        String message = assertThrows(IllegalArgumentException.class,
                () -> securityAdvisoryService.removeMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE, baseId, seen)).getMessage();
        assertEquals("The advisories of this type have changed. Check the older advisories again.", message);
        // One which the signer has seen is gone
        assertThrows(IllegalArgumentException.class, () -> securityAdvisoryService.removeMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE,
                baseId, Stream.concat(seen.stream(), Stream.of(older(older.others().get(1), NOW - 2, Optional.empty()))).toList()));
        verify(p2PService, never()).removeData(any());

        assertEquals(3, removeWhatTheWindowLists(SecurityAdvisoryType.TRADE));
    }

    // The P2P data hold each of them as an entry of its own, and the window names the key of each
    @Test
    void refusesToRemoveAnOlderSecurityAdvisoryWithAnotherSignatureThanTheOneWhichTheSignerHasSeen() {
        add(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW));
        add(myPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1)));
        start();
        when(p2PService.removeData(any())).thenReturn(true);
        Optional<String> baseId = securityAdvisoryService.getSecurityAdvisoryId(SecurityAdvisoryType.TRADE);
        List<SecurityAdvisoryService.OlderSecurityAdvisory> seen = securityAdvisoryService.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE);
        assertEquals(1, seen.size());

        add(myPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1, otherSignerKey(SecurityAdvisoryType.TRADE))));

        assertThrows(IllegalArgumentException.class,
                () -> securityAdvisoryService.removeMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE, baseId, seen));
        verify(p2PService, never()).removeData(any());
        assertEquals(2, removeWhatTheWindowLists(SecurityAdvisoryType.TRADE));
    }

    // The signer has to see the security advisory which has replaced the one that the window names
    @Test
    void refusesToRemoveAfterANewerSecurityAdvisoryHasReplacedTheOneWhichTheSignerHasSeen() {
        add(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1));
        add(myPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 3)));
        start();
        when(p2PService.removeData(any())).thenReturn(true);
        Optional<String> baseId = securityAdvisoryService.getSecurityAdvisoryId(SecurityAdvisoryType.TRADE);
        List<SecurityAdvisoryService.OlderSecurityAdvisory> seen = securityAdvisoryService.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE);
        assertEquals(1, seen.size());

        // The node has not applied it yet
        Queue<Runnable> queued = new ArrayDeque<>();
        UserThread.setExecutor(queued::add);
        SignedSecurityAdvisory newer = signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW);
        add(newer);
        receive(newer);

        assertThrows(IllegalArgumentException.class,
                () -> securityAdvisoryService.removeMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE, baseId, seen));
        verify(p2PService, never()).removeData(any());
        assertEquals(Optional.of(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE));
        // The older ones of this node are the same, and the signer has now seen the new one
        assertEquals(seen, securityAdvisoryService.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE));
        assertEquals(1, removeWhatTheWindowLists(SecurityAdvisoryType.TRADE));
    }

    // Nothing replaces them, for example if the release has removed the key of the only one
    @Test
    void keepsMySecurityAdvisoriesOfATypeWithoutAHeldOne() {
        start();
        add(myPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1, PgpTestKey.generate())));

        assertEquals(List.of(), securityAdvisoryService.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE));
        assertEquals(0, removeWhatTheWindowLists(SecurityAdvisoryType.TRADE));
        verify(p2PService, never()).removeData(any());
    }

    // Its publisher has removed the held one, or it has left the P2P network after its 180 days. A node which starts
    // then gets the newest one which is left.
    @Test
    void keepsMyOlderSecurityAdvisoriesWhileTheP2PDataDoNotContainTheHeldOne() {
        start();
        SignedSecurityAdvisory held = signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1);
        receive(held);
        SecurityAdvisoryPayload myOlder = myPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2));
        add(myOlder);
        // Any node can add these bytes without the signature
        add(new SignedSecurityAdvisory(held.getSecurityAdvisoryBytes(), new byte[]{1}));

        assertEquals(List.of(), securityAdvisoryService.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE));
        assertEquals(0, removeWhatTheWindowLists(SecurityAdvisoryType.TRADE));
        verify(p2PService, never()).removeData(any());

        add(held);
        assertEquals(List.of(older(myOlder, NOW - 2, Optional.of(toSigner(signerKey(SecurityAdvisoryType.TRADE))))),
                securityAdvisoryService.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE));
    }

    // The release can have removed the key of an older security advisory since this node has published it
    @Test
    void listsMyOlderSecurityAdvisoryOfAKeyWhichIsNoLongerListedWithoutSigner() {
        add(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1));
        SecurityAdvisoryPayload myOlder = myPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2, PgpTestKey.generate()));
        add(myOlder);
        start();

        assertEquals(List.of(older(myOlder, NOW - 2, Optional.empty())),
                securityAdvisoryService.getMyOlderSecurityAdvisories(SecurityAdvisoryType.TRADE));
    }

    // The nodes of an earlier version cannot read the held one
    @Test
    void keepsMyOlderSecurityAdvisoryOfAnEarlierSchemaVersionThanTheHeldOne() throws Exception {
        add(signedSecurityAdvisory(SOFTWARE_SECURITY_ADVISORY, NOW));
        start();
        SecurityAdvisoryPayload ofEarlierSchemaVersion = myOlderSecurityAdvisoryOfSchemaVersion(SecurityAdvisory.SCHEMA_VERSION - 1);
        SecurityAdvisoryPayload ofLaterSchemaVersion = myOlderSecurityAdvisoryOfSchemaVersion(SecurityAdvisory.SCHEMA_VERSION + 1);
        when(p2PService.removeData(any())).thenReturn(true);

        assertEquals(1, removeWhatTheWindowLists(SecurityAdvisoryType.SOFTWARE));

        verify(p2PService, never()).removeData(ofEarlierSchemaVersion);
        verify(p2PService).removeData(ofLaterSchemaVersion);
    }

    /**
     * @param mine   the trade security advisories of this node which are older than the held one, the newest one first
     * @param others what the node must not remove
     */
    private record OlderSecurityAdvisories(List<SecurityAdvisoryPayload> mine, List<SecurityAdvisoryPayload> others) {
    }

    private OlderSecurityAdvisories addOlderSecurityAdvisories() {
        SecurityAdvisoryPayload myOlder = myPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 3));
        SecurityAdvisoryPayload myOldest = myPayload(
                signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 4, otherSignerKey(SecurityAdvisoryType.TRADE)));
        SignedSecurityAdvisory held = signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1, otherSignerKey(SecurityAdvisoryType.TRADE));
        SecurityAdvisoryPayload myCopyOfTheHeldOne = myPayload(held);
        SecurityAdvisoryPayload ofOtherNode = new SecurityAdvisoryPayload(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2),
                Sig.generateKeyPair().getPublic());
        SecurityAdvisoryPayload myHeldOneOfOtherType = myPayload(signedSecurityAdvisory(NODE_SECURITY_ADVISORY, NOW - 5));
        // The oldest one first, so that the order of the entries does not give the order of the result
        List<SecurityAdvisoryPayload> others = List.of(myCopyOfTheHeldOne, ofOtherNode, myHeldOneOfOtherType);
        Stream.concat(Stream.of(myOldest, myOlder), others.stream()).forEach(this::add);
        start();
        assertEquals(Optional.of(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE));
        return new OlderSecurityAdvisories(List.of(myOlder, myOldest), others);
    }

    // As the window of the signers does
    private int removeWhatTheWindowLists(SecurityAdvisoryType type) {
        return securityAdvisoryService.removeMyOlderSecurityAdvisories(type,
                securityAdvisoryService.getSecurityAdvisoryId(type),
                securityAdvisoryService.getMyOlderSecurityAdvisories(type));
    }

    private static SecurityAdvisoryService.OlderSecurityAdvisory older(SecurityAdvisoryPayload payload,
                                                                       long date,
                                                                       Optional<SecurityAdvisorySigner> signer) {
        String id = Hex.encode(Hash.getSha256Hash(payload.getSignedSecurityAdvisory().encodeCanonical()));
        return new SecurityAdvisoryService.OlderSecurityAdvisory(id, date, signer);
    }

    private static SecurityAdvisoryPayload myPayload(SignedSecurityAdvisory signedSecurityAdvisory) {
        return new SecurityAdvisoryPayload(signedSecurityAdvisory, MY_KEY_PAIR.getPublic());
    }

    @Test
    void notifiesListenersOnceWithAllChangedSecurityAdvisoriesOfABatch() {
        start();
        List<List<SecurityAdvisory>> batches = new ArrayList<>();
        securityAdvisoryService.addListener(batch -> {
            assertEquals(Optional.of(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE));
            assertEquals(Optional.of(securityAdvisory(NODE_SECURITY_ADVISORY, NOW - 2)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.NODE));
            batches.add(batch);
        });
        clearInvocations(persistenceManager);

        getNetworkListener().onAdded(List.of(toEntry(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1)),
                toEntry(signedSecurityAdvisory(NODE_SECURITY_ADVISORY, NOW - 2))));

        assertEquals(List.of(List.of(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1), securityAdvisory(NODE_SECURITY_ADVISORY, NOW - 2))), batches);
        verify(persistenceManager, times(1)).requestPersistence();
    }

    // A GetDataResponse adds its entries and signals onDataReceived within one task of the user thread
    @Test
    void appliesArrivedSecurityAdvisoriesBeforeBootstrapCompletes() {
        when(p2PService.isBootstrapped()).thenReturn(false);
        start();
        Queue<Runnable> tasks = new ArrayDeque<>();
        UserThread.setExecutor(tasks::add);

        receive(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1));
        assertTrue(securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE).isEmpty());

        ArgumentCaptor<P2PServiceListener> bootstrapCaptor = ArgumentCaptor.forClass(P2PServiceListener.class);
        verify(p2PService).addP2PServiceListener(bootstrapCaptor.capture());
        bootstrapCaptor.getValue().onDataReceived();

        assertEquals(Optional.of(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE));
        assertEquals(List.of(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1)), changes);

        // Draining the already-queued user-thread task does not re-apply the batch
        runAll(tasks);
        assertEquals(1, changes.size());
    }

    // Until then the node holds only the security advisories of its earlier runs, and a signer could start from a replaced one
    @Test
    void hasInitialDataOnceItHasStartedAndThePeersHaveSentTheirData() {
        when(p2PService.isInitialDataReceived()).thenReturn(true);
        assertFalse(securityAdvisoryService.hasInitialData());

        start();
        assertTrue(securityAdvisoryService.hasInitialData());

        // No seed node has answered
        when(p2PService.isInitialDataReceived()).thenReturn(false);
        assertFalse(securityAdvisoryService.hasInitialData());
    }

    // The decisions drop the answers of the entries which a security advisory no longer has
    @Test
    void appliesOnlyTheNewestSecurityAdvisoryOfATypeFromABatch() {
        // The bytes of the older security advisory are last in unsigned order, so only its date makes it older
        long newerDate = (NOW - HOUR) / 128 * 128;
        SignedSecurityAdvisory older = signedSecurityAdvisory(new TradeSecurityAdvisory(List.of("other.onion:9999"), List.of()), newerDate - 1);
        SignedSecurityAdvisory newer = signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, newerDate);
        assertTrue(Arrays.compareUnsigned(older.getSecurityAdvisoryBytes(), newer.getSecurityAdvisoryBytes()) > 0);
        add(older);
        add(newer);
        start();

        assertEquals(List.of(securityAdvisory(TRADE_SECURITY_ADVISORY, newerDate)), changes);

        getNetworkListener().onAdded(List.of(toEntry(signedSecurityAdvisory(NODE_SECURITY_ADVISORY, NOW - 2)),
                toEntry(signedSecurityAdvisory(NODE_SECURITY_ADVISORY, NOW - 1)),
                toEntry(signedSecurityAdvisory(NODE_SECURITY_ADVISORY, NOW, PgpTestKey.generate()))));

        assertEquals(List.of(securityAdvisory(TRADE_SECURITY_ADVISORY, newerDate), securityAdvisory(NODE_SECURITY_ADVISORY, NOW - 1)), changes);
    }

    // A failing listener must not prevent later listeners from seeing the batch
    @Test
    void aFailingListenerDoesNotKeepOtherListenersFromABatch() {
        securityAdvisoryService.addListener(securityAdvisories -> {
            throw new IllegalStateException("A listener failed");
        });
        start();

        getNetworkListener().onAdded(List.of(toEntry(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1)),
                toEntry(signedSecurityAdvisory(NODE_SECURITY_ADVISORY, NOW - 2))));

        assertEquals(List.of(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1), securityAdvisory(NODE_SECURITY_ADVISORY, NOW - 2)), changes);
        assertEquals(Optional.of(securityAdvisory(NODE_SECURITY_ADVISORY, NOW - 2)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.NODE));
    }

    // Security advisories with the same date are ordered by their bytes, which are copied when read
    @Test
    void readsTheBytesOfEachSecurityAdvisoryOfABatchOnceForSorting() {
        List<SignedSecurityAdvisory> signedSecurityAdvisories = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            signedSecurityAdvisories.add(spy(signedSecurityAdvisory(new TradeSecurityAdvisory(List.of(i + ".onion:9999"), List.of()), NOW - 100)));
        }
        SignedSecurityAdvisory newest = signedSecurityAdvisories.stream()
                .max(Comparator.comparing(SignedSecurityAdvisory::getSecurityAdvisoryBytes, Arrays::compareUnsigned))
                .orElseThrow();
        signedSecurityAdvisories.forEach(this::add);
        clearInvocations(signedSecurityAdvisories.toArray());

        start();

        assertEquals(1, changes.size());
        for (SignedSecurityAdvisory signedSecurityAdvisory : signedSecurityAdvisories) {
            if (signedSecurityAdvisory != newest) {
                // For sorting, and to compare it with the held security advisory
                verify(signedSecurityAdvisory, atMost(2)).getSecurityAdvisoryBytes();
            }
        }
    }

    // A data response adds its entries one by one within one task of the user thread
    @Test
    void appliesOnlyTheNewestSecurityAdvisoryOfATypeWhichArrivesWithinOneTask() {
        start();
        Queue<Runnable> tasks = new ArrayDeque<>();
        UserThread.setExecutor(tasks::add);

        receive(signedSecurityAdvisory(new TradeSecurityAdvisory(List.of("other.onion:9999"), List.of()), NOW - 2));
        receive(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1));
        assertEquals(List.of(), changes);
        runAll(tasks);

        assertEquals(List.of(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1)), changes);

        receive(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW));
        assertEquals(1, changes.size());
        runAll(tasks);

        assertEquals(List.of(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 1), securityAdvisory(TRADE_SECURITY_ADVISORY, NOW)), changes);
    }

    private static void runAll(Queue<Runnable> tasks) {
        while (!tasks.isEmpty()) {
            tasks.remove().run();
        }
    }

    // Any node can add security advisories, so sorting must not read them for each comparison. A read security advisory takes much more memory
    // than its bytes, so it is not kept after the sorting but read again.
    @Test
    void readsEachSecurityAdvisoryOfABatchOnceForSortingAndKeepsNone() throws Exception {
        List<SignedSecurityAdvisory> signedSecurityAdvisories = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            // Distinct dates in a shuffled order
            long date = NOW - 100 + i * 7 % 16;
            SignedSecurityAdvisory signedSecurityAdvisory = spy(signedSecurityAdvisory(new TradeSecurityAdvisory(List.of(i + ".onion:9999"), List.of()), date));
            signedSecurityAdvisories.add(signedSecurityAdvisory);
            add(signedSecurityAdvisory);
        }

        start();

        for (SignedSecurityAdvisory signedSecurityAdvisory : signedSecurityAdvisories) {
            // For sorting, to apply it and to find its signer
            verify(signedSecurityAdvisory, atLeast(2)).getSecurityAdvisory();
            verify(signedSecurityAdvisory, atMost(3)).getSecurityAdvisory();
        }
    }

    // Also a copy with the signature of the original, so the original still arrives
    @Test
    void ignoresASecurityAdvisoryWhichIsNotTheCanonicalEncodingOfItsValues() {
        start();
        SignedSecurityAdvisory signedSecurityAdvisory = signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2);
        protobuf.SecurityAdvisory proto = securityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2).toProtoMessage();
        byte[] withFieldOutsideTheSchema = proto.toBuilder()
                .setTradeSecurityAdvisory(proto.getTradeSecurityAdvisory().toBuilder().setUnknownFields(UNKNOWN_FIELD))
                .build()
                .toByteArray();

        receive(signBytes(withFieldOutsideTheSchema, signerKey(SecurityAdvisoryType.TRADE)));
        receive(new SignedSecurityAdvisory(withFieldOutsideTheSchema, signedSecurityAdvisory.getSignature()));

        assertTrue(changes.isEmpty());
        assertTrue(securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.TRADE).isEmpty());

        receive(signedSecurityAdvisory);
        assertEquals(List.of(securityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2)), changes);
    }

    // The nodes of a later version can know the schema version. This one keeps its security advisory.
    @Test
    void keepsItsSecurityAdvisoryWhenASecurityAdvisoryOfAnUnknownSchemaVersionArrives() {
        start();
        receive(signedSecurityAdvisory(SOFTWARE_SECURITY_ADVISORY, NOW - 2));
        byte[] laterVersion = securityAdvisory(software("9.9.9"), NOW - 1).toProtoMessage().toBuilder()
                .setSchemaVersion(2)
                .build()
                .toByteArray();

        receive(signBytes(laterVersion, 2, signerKey(SecurityAdvisoryType.SOFTWARE)));

        assertEquals(List.of(securityAdvisory(SOFTWARE_SECURITY_ADVISORY, NOW - 2)), changes);
        assertEquals(Optional.of(securityAdvisory(SOFTWARE_SECURITY_ADVISORY, NOW - 2)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.SOFTWARE));
    }

    // A newer security advisory replaces the current one with all its entries
    @Test
    void refusesToPublishIfTheSecurityAdvisoryOfItsTypeChangedSinceTheSignerStarted() {
        start();
        receive(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW - 2));
        Optional<String> base = securityAdvisoryService.getSecurityAdvisoryId(SecurityAdvisoryType.TRADE);
        receive(signedSecurityAdvisory(new TradeSecurityAdvisory(List.of("other.onion:9999"), List.of()), NOW - 1));

        assertThrows(IllegalArgumentException.class,
                () -> securityAdvisoryService.publish(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW), base));
        assertThrows(IllegalArgumentException.class,
                () -> securityAdvisoryService.publish(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW), Optional.empty()));
        verify(p2PService, never()).addProtectedStorageEntry(any());

        securityAdvisoryService.publish(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW), securityAdvisoryService.getSecurityAdvisoryId(SecurityAdvisoryType.TRADE));
        securityAdvisoryService.publish(signedSecurityAdvisory(NODE_SECURITY_ADVISORY, NOW), Optional.empty());
        verify(p2PService, times(2)).addProtectedStorageEntry(any());
    }

    @Test
    void tellsTheSignerIfTheNodeIsNotConnectedYet() {
        when(p2PService.addProtectedStorageEntry(any())).thenThrow(new NetworkNotReadyException());

        assertThrows(IllegalArgumentException.class, () -> publish(signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW)));
    }

    // The node sends a security advisory once, and only to the peers which know security advisories. Peers of an earlier version and peers
    // which have not told their capabilities yet get none.
    @Test
    void tellsTheSignerIfNoPeerWouldGetTheSecurityAdvisory() {
        when(p2PService.isBootstrapped()).thenReturn(true);
        Connection peerOfEarlierVersion = connection(new Capabilities(Capability.BSQ_SWAP_OFFER));
        Connection peerWithoutKnownCapabilities = connection(new Capabilities());
        NetworkNode networkNode = mock(NetworkNode.class);
        when(p2PService.getNetworkNode()).thenReturn(networkNode);
        when(networkNode.getConfirmedConnections())
                .thenReturn(Set.of(peerOfEarlierVersion, peerWithoutKnownCapabilities));
        SignedSecurityAdvisory signedSecurityAdvisory = signedSecurityAdvisory(TRADE_SECURITY_ADVISORY, NOW);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> publish(signedSecurityAdvisory));
        assertTrue(exception.getMessage().startsWith("No connected peer supports Security Advisories"), exception.getMessage());
        verify(p2PService, never()).addProtectedStorageEntry(any());

        Connection peer = connection(new Capabilities(Capability.BSQ_SWAP_OFFER, Capability.SIGNED_SECURITY_ADVISORY));
        when(networkNode.getConfirmedConnections()).thenReturn(Set.of(peerOfEarlierVersion, peer));
        publish(signedSecurityAdvisory);
        verify(p2PService).addProtectedStorageEntry(any());
    }

    private static Connection connection(Capabilities capabilities) {
        Connection connection = mock(Connection.class);
        when(connection.getCapabilities()).thenReturn(capabilities);
        return connection;
    }

    // One oversized persisted entry must not cause the whole security advisory store to be discarded on startup
    @Test
    void dropsOversizedStoredSecurityAdvisoryWithoutLosingValidSiblings() {
        SignedSecurityAdvisory software = signedSecurityAdvisory(SOFTWARE_SECURITY_ADVISORY, NOW - 2);
        SignedSecurityAdvisory node = signedSecurityAdvisory(NODE_SECURITY_ADVISORY, NOW - 1);
        protobuf.SignedSecurityAdvisory oversizedSecurityAdvisory = protobuf.SignedSecurityAdvisory.newBuilder()
                .setSecurityAdvisoryBytes(ByteString.copyFrom(new byte[SignedSecurityAdvisory.MAX_SECURITY_ADVISORY_SIZE + 1]))
                .setSignature(ByteString.copyFrom(new byte[]{1}))
                .build();
        protobuf.SignedSecurityAdvisory oversizedSignature = protobuf.SignedSecurityAdvisory.newBuilder()
                .setSecurityAdvisoryBytes(ByteString.copyFrom(software.getSecurityAdvisoryBytes()))
                .setSignature(ByteString.copyFrom(new byte[SignedSecurityAdvisory.MAX_SIGNATURE_SIZE + 1]))
                .build();
        protobuf.PersistableEnvelope envelope = protobuf.PersistableEnvelope.newBuilder()
                .setSecurityAdvisoryStore(protobuf.SecurityAdvisoryStore.newBuilder()
                        .addSignedSecurityAdvisories(software.toProtoMessage())
                        .addSignedSecurityAdvisories(oversizedSecurityAdvisory)
                        .addSignedSecurityAdvisories(oversizedSignature)
                        .addSignedSecurityAdvisories(node.toProtoMessage()))
                .build();

        CorePersistenceProtoResolver resolver = new CorePersistenceProtoResolver(null, null);
        SecurityAdvisoryStore decoded = (SecurityAdvisoryStore) resolver.fromProto(envelope);

        assertEquals(List.of(software, node), decoded.getSignedSecurityAdvisories());
        SecurityAdvisoryStore restored = restart(SIGNERS, decoded.getSignedSecurityAdvisories());
        assertEquals(Optional.of(securityAdvisory(SOFTWARE_SECURITY_ADVISORY, NOW - 2)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.SOFTWARE));
        assertEquals(Optional.of(securityAdvisory(NODE_SECURITY_ADVISORY, NOW - 1)), securityAdvisoryService.getSecurityAdvisory(SecurityAdvisoryType.NODE));
        assertEquals(2, restored.getSignedSecurityAdvisories().size());
    }

    private void publish(SignedSecurityAdvisory signedSecurityAdvisory) {
        try {
            securityAdvisoryService.publish(signedSecurityAdvisory, securityAdvisoryService.getSecurityAdvisoryId(signedSecurityAdvisory.getSecurityAdvisory().getType()));
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalStateException(e);
        }
    }

    private static SoftwareSecurityAdvisory software(String disableTradeBelowVersion) {
        return new SoftwareSecurityAdvisory(disableTradeBelowVersion, "", false, false, false, false, false);
    }

    private SecurityAdvisoryService createService(SecurityAdvisorySigners signers) {
        persistenceManager = mock(PersistenceManager.class);
        KeyRing keyRing = mock(KeyRing.class);
        when(keyRing.getSignatureKeyPair()).thenReturn(MY_KEY_PAIR);
        return new SecurityAdvisoryService(p2PService, keyRing, signers, persistenceManager,
                Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC));
    }

    private void start() {
        securityAdvisoryService.addListener(changes::addAll);
        securityAdvisoryService.onAllServicesInitialized();
    }

    private SecurityAdvisoryStore restart(SecurityAdvisorySigners signers, List<SignedSecurityAdvisory> persisted) {
        securityAdvisoryService = createService(signers);
        SecurityAdvisoryStore persistedStore = new SecurityAdvisoryStore();
        persistedStore.setAll(persisted);
        doAnswer(invocation -> {
            invocation.getArgument(0, Consumer.class).accept(persistedStore);
            return null;
        }).when(persistenceManager).readPersisted(any(Consumer.class), any());
        securityAdvisoryService.readPersisted(() -> {
        });
        return getSecurityAdvisoryStore();
    }

    private SecurityAdvisoryStore getSecurityAdvisoryStore() {
        ArgumentCaptor<SecurityAdvisoryStore> captor = ArgumentCaptor.forClass(SecurityAdvisoryStore.class);
        verify(persistenceManager, atLeastOnce()).initialize(captor.capture(), any());
        return captor.getValue();
    }

    private void receive(SignedSecurityAdvisory signedSecurityAdvisory) {
        getNetworkListener().onAdded(List.of(toEntry(signedSecurityAdvisory)));
    }

    private HashMapChangedListener getNetworkListener() {
        ArgumentCaptor<HashMapChangedListener> captor = ArgumentCaptor.forClass(HashMapChangedListener.class);
        verify(p2PService, atLeastOnce()).addHashSetChangedListener(captor.capture());
        return captor.getValue();
    }

    private void add(SignedSecurityAdvisory signedSecurityAdvisory) {
        add(new SecurityAdvisoryPayload(signedSecurityAdvisory, Sig.generateKeyPair().getPublic()));
    }

    private void add(SecurityAdvisoryPayload payload) {
        dataMap.put(new P2PDataStorage.ByteArray(new byte[]{(byte) dataMap.size()}), toEntry(payload));
    }

    private static ProtectedStorageEntry toEntry(SignedSecurityAdvisory signedSecurityAdvisory) {
        return toEntry(new SecurityAdvisoryPayload(signedSecurityAdvisory, Sig.generateKeyPair().getPublic()));
    }

    private static ProtectedStorageEntry toEntry(SecurityAdvisoryPayload payload) {
        ProtectedStorageEntry entry = mock(ProtectedStorageEntry.class);
        when(entry.getProtectedStoragePayload()).thenReturn(payload);
        return entry;
    }
}
