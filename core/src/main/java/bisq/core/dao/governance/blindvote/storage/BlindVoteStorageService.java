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

import bisq.core.dao.governance.period.PeriodService;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.governance.Cycle;

import bisq.network.p2p.peers.getdata.GetDataRequestExclusions;
import bisq.network.p2p.storage.P2PDataStorage;
import bisq.network.p2p.storage.payload.PersistableNetworkPayload;
import bisq.network.p2p.storage.persistence.AppendOnlyDataStoreService.PayloadSource;
import bisq.network.p2p.storage.persistence.MapStoreService;

import bisq.common.config.Config;
import bisq.common.persistence.PersistenceManager;

import javax.inject.Inject;
import javax.inject.Named;

import java.io.File;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class BlindVoteStorageService extends MapStoreService<BlindVoteStore, PersistableNetworkPayload> {
    private static final String FILE_NAME = "BlindVoteStore";

    // Keep at most 1 MiB of publications that arrive while the node catches up.
    private static final int MAX_PENDING_BYTES = 1024 * 1024;
    private final Map<P2PDataStorage.ByteArray, BlindVotePayload> pendingBroadcasts = new LinkedHashMap<>();
    private int pendingBytes;

    private final DaoStateService daoStateService;
    private final PeriodService periodService;


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    public BlindVoteStorageService(@Named(Config.STORAGE_DIR) File storageDir,
                                   PersistenceManager<BlindVoteStore> persistenceManager,
                                   DaoStateService daoStateService,
                                   PeriodService periodService) {
        super(storageDir, persistenceManager);
        this.daoStateService = daoStateService;
        this.periodService = periodService;
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // API
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public String getFileName() {
        return FILE_NAME;
    }

    @Override
    protected void initializePersistenceManager() {
        persistenceManager.initialize(store, PersistenceManager.Source.NETWORK);
    }

    @Override
    public Map<P2PDataStorage.ByteArray, PersistableNetworkPayload> getMap() {
        return store.getMap();
    }

    public List<BlindVotePayload> drainPendingBroadcasts() {
        List<BlindVotePayload> pending = List.copyOf(pendingBroadcasts.values());
        pendingBroadcasts.clear();
        pendingBytes = 0;
        return pending;
    }

    @Override
    public boolean canHandle(PersistableNetworkPayload payload) {
        return payload instanceof BlindVotePayload;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Protected
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    protected boolean canAddFrom(PersistableNetworkPayload payload, PayloadSource source) {
        // Bootstrap must import missed votes before the DAO knows their cycle.
        if (!daoStateService.isParseBlockChainComplete()) {
            if (source == PayloadSource.BROADCAST)
                rememberBroadcast((BlindVotePayload) payload);
            return source == PayloadSource.DATA_RESPONSE;
        }

        int height = daoStateService.getChainHeight();
        String txId = ((BlindVotePayload) payload).getBlindVote().getTxId();
        if (periodService.isTxInPastCycle(txId, height))
            return source == PayloadSource.DATA_RESPONSE;

        return periodService.isBeforeVoteReveal(height);
    }

    @Override
    protected void excludeFromNextPage(PersistableNetworkPayload payload, GetDataRequestExclusions exclusions) {
        // Only the hash and its refusal window need to survive until the next page.
        int refusedAt = daoStateService.getChainHeight();
        int lastHeight = periodService.getCycle(refusedAt).map(Cycle::getHeightOfLastBlock).orElse(refusedAt);
        exclusions.excludeWhile(payload.getHash(), () -> {
            int height = daoStateService.getChainHeight();
            return daoStateService.isParseBlockChainComplete() && height >= refusedAt && height <= lastHeight;
        });
    }

    private void rememberBroadcast(BlindVotePayload payload) {
        P2PDataStorage.ByteArray hash = new P2PDataStorage.ByteArray(payload.getHash());
        if (pendingBytes < MAX_PENDING_BYTES && !pendingBroadcasts.containsKey(hash)) {
            // Charge a minimum per entry to bound the map and the work of draining small payloads.
            int size = Math.max(1024, payload.toProtoMessage().getSerializedSize());
            if (size <= MAX_PENDING_BYTES - pendingBytes) {
                pendingBroadcasts.put(hash, payload);
                pendingBytes += size;
            }
        }
    }

    @Override
    protected BlindVoteStore createStore() {
        return new BlindVoteStore();
    }
}
