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

package bisq.core.dao.governance.blindvote.storage;

import bisq.core.dao.governance.blindvote.BlindVote;
import bisq.core.dao.governance.blindvote.BlindVoteListService;
import bisq.core.dao.governance.blindvote.BlindVoteValidator;
import bisq.core.dao.governance.period.PeriodService;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.Tx;
import bisq.core.dao.state.model.governance.Cycle;
import bisq.core.dao.state.model.governance.DaoPhase;
import bisq.core.dao.state.model.governance.DaoPhase.Phase;

import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.network.Connection;
import bisq.network.p2p.network.NetworkNode;
import bisq.network.p2p.peers.Broadcaster;
import bisq.network.p2p.peers.getdata.GetDataRequestExclusions;
import bisq.network.p2p.peers.getdata.messages.GetDataRequest;
import bisq.network.p2p.peers.getdata.messages.GetDataResponse;
import bisq.network.p2p.storage.P2PDataStorage;
import bisq.network.p2p.storage.messages.AddPersistableNetworkPayloadMessage;
import bisq.network.p2p.storage.persistence.AppendOnlyDataStoreService;
import bisq.network.p2p.storage.persistence.ProtectedDataStoreService;
import bisq.network.p2p.storage.persistence.RemovedPayloadsService;
import bisq.network.p2p.storage.persistence.ResourceDataStoreService;

import bisq.common.app.Capabilities;
import bisq.common.app.Version;
import bisq.common.config.Config;
import bisq.common.persistence.PersistenceManager;

import com.google.common.collect.ImmutableList;

import java.io.File;

import java.time.Clock;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BlindVoteStorageServiceTest {
    private static final Cycle CYCLE = new Cycle(100, ImmutableList.of(
            new DaoPhase(Phase.PROPOSAL, 2), new DaoPhase(Phase.BREAK1, 1),
            new DaoPhase(Phase.BLIND_VOTE, 3), new DaoPhase(Phase.BREAK2, 2),
            new DaoPhase(Phase.VOTE_REVEAL, 3), new DaoPhase(Phase.BREAK3, 2),
            new DaoPhase(Phase.RESULT, 2)));
    private static final Cycle NEXT_CYCLE = new Cycle(CYCLE.getHeightOfLastBlock() + 1, CYCLE.getDaoPhaseList());
    private final BlindVotePayload payload = payload("a".repeat(64));
    private final DaoStateService dao = mock(DaoStateService.class);
    private final AppendOnlyDataStoreService stores = new AppendOnlyDataStoreService();
    private final Broadcaster broadcaster = mock(Broadcaster.class);
    private final NodeAddress peer = new NodeAddress("peer", 9999);
    private final Connection connection = mock(Connection.class);
    private PersistenceManager<BlindVoteStore> persistence;
    private BlindVoteStorageService storage;
    private BlindVoteListService votes;
    private P2PDataStorage p2p;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp(@TempDir File directory) {
        when(dao.isParseBlockChainComplete()).thenReturn(true);
        when(dao.getCycle(anyInt())).thenAnswer(call -> {
            int height = call.getArgument(0);
            return List.of(CYCLE, NEXT_CYCLE).stream().filter(cycle -> cycle.isInCycle(height)).findFirst();
        });
        when(connection.getPeersNodeAddressOptional()).thenReturn(Optional.of(peer));
        PeriodService periods = new PeriodService(dao);
        persistence = mock(PersistenceManager.class);
        storage = new BlindVoteStorageService(directory, persistence, dao, periods);
        p2p = new P2PDataStorage(mock(NetworkNode.class), broadcaster, stores,
                new ProtectedDataStoreService(), mock(ResourceDataStoreService.class),
                mock(PersistenceManager.class), mock(RemovedPayloadsService.class),
                Clock.systemUTC(), 100, P2PDataStorage.getDefaultMaxSize());
        P2PService service = mock(P2PService.class);
        when(service.getP2PDataStorage()).thenReturn(p2p);
        votes = new BlindVoteListService(dao, service, storage, stores, new BlindVoteValidator(dao, periods));
        stores.readFromResourcesSync("_TEST");
        votes.addListeners();
        votes.start();
    }

    @Test
    void closedCycleRefusesNewBlindVote() {
        for (Phase phase : List.of(Phase.VOTE_REVEAL, Phase.BREAK3, Phase.RESULT)) {
            for (int height : List.of(CYCLE.getFirstBlockOfPhase(phase), CYCLE.getLastBlockOfPhase(phase))) {
                when(dao.getChainHeight()).thenReturn(height);
                p2p.onMessage(new AddPersistableNetworkPayloadMessage(payload), connection);
                receiveDataResponse(payload);
                assertFalse(p2p.addPersistableNetworkPayload(payload, null, true), phase.name());
                assertTrue(storage.getMap().isEmpty(), phase.name());
                assertTrue(votes.getBlindVotePayloads().isEmpty(), phase.name());
            }
        }
        verify(persistence, never()).requestPersistence();
        verifyNoInteractions(broadcaster);
    }

    @Test
    void lastBlockBeforeRevealAcceptsUnconfirmedVoteAndRetainsItAcrossCutoff() {
        when(dao.getChainHeight()).thenReturn(CYCLE.getLastBlockOfPhase(Phase.BREAK2));
        p2p.onMessage(new AddPersistableNetworkPayloadMessage(payload), connection);
        when(dao.getChainHeight()).thenReturn(CYCLE.getFirstBlockOfPhase(Phase.VOTE_REVEAL));
        assertFalse(p2p.addPersistableNetworkPayload(payload("b".repeat(64)), null, false));
        assertEquals(List.of(payload), votes.getBlindVotePayloads());
        assertEquals(Set.of(payload), Set.copyOf(storage.getMap().values()));
    }

    @Test
    void bootstrapImportsRequestedHistoryAndRejectsLiveData() {
        when(dao.isParseBlockChainComplete()).thenReturn(false);
        when(dao.getChainHeight()).thenReturn(CYCLE.getFirstBlockOfPhase(Phase.BLIND_VOTE));
        p2p.onMessage(new AddPersistableNetworkPayloadMessage(payload), connection);
        assertTrue(storage.getMap().isEmpty());
        assertTrue(votes.getBlindVotePayloads().isEmpty());

        receiveDataResponse(payload);
        assertEquals(List.of(payload), votes.getBlindVotePayloads());
        verify(persistence).requestPersistence();
        verifyNoInteractions(broadcaster);
    }

    @Test
    void synchronizationRechecksBroadcastsOnceAtTheCurrentHeight() {
        when(dao.isParseBlockChainComplete()).thenReturn(false);
        when(dao.getChainHeight()).thenReturn(CYCLE.getFirstBlockOfPhase(Phase.BLIND_VOTE));
        p2p.onMessage(new AddPersistableNetworkPayloadMessage(payload), connection);
        p2p.onMessage(new AddPersistableNetworkPayloadMessage(payload), connection);
        assertTrue(storage.getMap().isEmpty());
        verifyNoInteractions(broadcaster);

        when(dao.isParseBlockChainComplete()).thenReturn(true);
        votes.onParseBlockChainComplete();
        votes.onParseBlockChainComplete();
        assertEquals(List.of(payload), votes.getBlindVotePayloads());
        verify(persistence).requestPersistence();
        verify(broadcaster).broadcast(argThat(message -> message instanceof AddPersistableNetworkPayloadMessage added &&
                added.getPersistableNetworkPayload().equals(payload)), isNull());
    }

    @Test
    void synchronizationAtRevealDiscardsPendingBroadcasts() {
        when(dao.isParseBlockChainComplete()).thenReturn(false);
        p2p.onMessage(new AddPersistableNetworkPayloadMessage(payload), connection);
        when(dao.isParseBlockChainComplete()).thenReturn(true);
        when(dao.getChainHeight()).thenReturn(CYCLE.getFirstBlockOfPhase(Phase.VOTE_REVEAL));
        votes.onParseBlockChainComplete();
        when(dao.getChainHeight()).thenReturn(NEXT_CYCLE.getHeightOfFirstBlock());
        votes.onParseBlockChainComplete();

        assertTrue(storage.getMap().isEmpty());
        assertTrue(votes.getBlindVotePayloads().isEmpty());
        verify(persistence, never()).requestPersistence();
        verifyNoInteractions(broadcaster);
    }

    @Test
    void requestedCopyOfPendingBroadcastIsDeliveredOnlyOnce() {
        when(dao.isParseBlockChainComplete()).thenReturn(false);
        p2p.onMessage(new AddPersistableNetworkPayloadMessage(payload), connection);
        receiveDataResponse(payload);
        when(dao.getChainHeight()).thenReturn(CYCLE.getFirstBlockOfPhase(Phase.BLIND_VOTE));
        when(dao.isParseBlockChainComplete()).thenReturn(true);
        votes.onParseBlockChainComplete();

        assertEquals(List.of(payload), votes.getBlindVotePayloads());
        verify(persistence).requestPersistence();
        verifyNoInteractions(broadcaster);
    }

    @Test
    void pendingBroadcastsStayWithinTheStartupBudget() {
        when(dao.isParseBlockChainComplete()).thenReturn(false);
        for (int i = 0; i < 12; i++) {
            String txId = String.format("%064x", i);
            BlindVotePayload next = new BlindVotePayload(new BlindVote(new byte[100_000], txId, 100_000, new byte[]{1}, 1));
            p2p.onMessage(new AddPersistableNetworkPayloadMessage(next), connection);
        }
        when(dao.getChainHeight()).thenReturn(CYCLE.getFirstBlockOfPhase(Phase.BLIND_VOTE));
        when(dao.isParseBlockChainComplete()).thenReturn(true);
        votes.onParseBlockChainComplete();

        assertEquals(10, storage.getMap().size());
        assertEquals(storage.getMap().size(), votes.getBlindVotePayloads().size());
    }

    @Test
    void newCycleReopensForNewVotesAndImportsHistoricalVotesOnlyOnRequest() {
        when(dao.getChainHeight()).thenReturn(NEXT_CYCLE.getHeightOfFirstBlock());
        Tx priorTx = mock(Tx.class);
        when(priorTx.getBlockHeight()).thenReturn(CYCLE.getFirstBlockOfPhase(Phase.BLIND_VOTE));
        when(dao.getTx(payload.getBlindVote().getTxId())).thenReturn(Optional.of(priorTx));

        p2p.onMessage(new AddPersistableNetworkPayloadMessage(payload), connection);
        assertTrue(storage.getMap().isEmpty());
        BlindVotePayload newVote = payload("b".repeat(64));
        assertTrue(p2p.addPersistableNetworkPayload(newVote, null, false));
        receiveDataResponse(payload);
        assertEquals(List.of(newVote, payload), votes.getBlindVotePayloads());
    }

    @Test
    void truncatedResponseAdvancesPastAClosedVoteAndExpiresTheExclusion() {
        Version.setBaseCryptoNetworkId(Config.baseCurrencyNetwork().ordinal());
        BlindVotePayload other = payload("b".repeat(64));
        BlindVoteStorageService remoteStore = mock(BlindVoteStorageService.class);
        when(remoteStore.getMap()).thenReturn(Map.of(
                new P2PDataStorage.ByteArray(payload.getHash()), payload,
                new P2PDataStorage.ByteArray(other.getHash()), other));
        AppendOnlyDataStoreService remoteStores = new AppendOnlyDataStoreService();
        remoteStores.addService(remoteStore);
        P2PDataStorage remote = new P2PDataStorage(mock(NetworkNode.class), mock(Broadcaster.class), remoteStores,
                new ProtectedDataStoreService(), mock(ResourceDataStoreService.class), mock(PersistenceManager.class),
                mock(RemovedPayloadsService.class), Clock.systemUTC(), 100, P2PDataStorage.getDefaultMaxSize());
        GetDataResponse first = page(remote, p2p.buildPreliminaryGetDataRequest(1));
        assertTrue(first.isWasTruncated());
        BlindVotePayload closed = (BlindVotePayload) first.getPersistableNetworkPayloadSet().iterator().next();
        BlindVotePayload historical = closed.equals(payload) ? other : payload;
        when(dao.getChainHeight()).thenReturn(NEXT_CYCLE.getFirstBlockOfPhase(Phase.RESULT));
        Tx priorTx = mock(Tx.class);
        when(priorTx.getBlockHeight()).thenReturn(CYCLE.getFirstBlockOfPhase(Phase.BLIND_VOTE));
        when(dao.getTx(historical.getBlindVote().getTxId())).thenReturn(Optional.of(priorTx));

        GetDataRequestExclusions exclusions = new GetDataRequestExclusions();
        p2p.processGetDataResponse(first, peer, true, exclusions);
        assertTrue(storage.getMap().isEmpty());
        GetDataRequest retry = p2p.buildGetUpdatedDataRequest(peer, 2);
        exclusions.applyTo(retry);
        GetDataResponse second = page(remote, retry);
        assertFalse(second.isWasTruncated());
        assertEquals(Set.of(historical), second.getPersistableNetworkPayloadSet());
        p2p.processGetDataResponse(second, peer, true, exclusions);
        assertEquals(List.of(historical), votes.getBlindVotePayloads());
        verifyNoInteractions(broadcaster);

        GetDataRequest fresh = p2p.buildPreliminaryGetDataRequest(3);
        assertFalse(fresh.getExcludedKeys().stream().anyMatch(hash -> Arrays.equals(hash, closed.getHash())));
        Cycle following = new Cycle(NEXT_CYCLE.getHeightOfLastBlock() + 1, CYCLE.getDaoPhaseList());
        when(dao.getChainHeight()).thenReturn(following.getHeightOfFirstBlock());
        when(dao.getCycle(following.getHeightOfFirstBlock())).thenReturn(Optional.of(following));
        exclusions.applyTo(fresh);
        assertEquals(Set.of(closed), page(remote, fresh).getPersistableNetworkPayloadSet());
    }

    private GetDataResponse page(P2PDataStorage remote, GetDataRequest request) {
        return remote.buildGetDataResponse(request, 1, new AtomicBoolean(), new AtomicBoolean(), new Capabilities());
    }

    @Test
    void unknownPhaseRefusesNewVotes() {
        when(dao.getChainHeight()).thenReturn(CYCLE.getHeightOfFirstBlock() - 1);
        assertFalse(p2p.addPersistableNetworkPayload(payload, null, false));
        assertTrue(storage.getMap().isEmpty());
    }

    @Test
    void startupReadsPreviouslyStoredVoteDuringResult() {
        when(dao.getChainHeight()).thenReturn(CYCLE.getFirstBlockOfPhase(Phase.RESULT));
        BlindVoteStore persisted = BlindVoteStore.fromProto(protobuf.BlindVoteStore.newBuilder()
                .addItems(payload.toProtoBlindVotePayload()).build());
        when(persistence.getPersisted(storage.getFileName())).thenReturn(persisted);
        stores.readFromResourcesSync("_TEST");
        votes.start();
        assertEquals(List.of(payload), votes.getBlindVotePayloads());
        verify(persistence, never()).requestPersistence();
    }

    private void receiveDataResponse(BlindVotePayload blindVotePayload) {
        p2p.processGetDataResponse(new GetDataResponse(Set.of(), Set.of(blindVotePayload), 1, false, false),
                peer, false);
    }

    private static BlindVotePayload payload(String txId) {
        return new BlindVotePayload(new BlindVote(new byte[]{1}, txId, 100_000, new byte[]{2}, 1));
    }
}
