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

package bisq.core.account.sign;

import bisq.core.support.dispute.arbitration.arbitrator.ArbitratorManager;

import bisq.network.p2p.storage.P2PDataStorage;
import bisq.network.p2p.storage.payload.PersistableNetworkPayload;
import bisq.network.p2p.storage.persistence.AppendOnlyDataStoreService.PayloadSource;
import bisq.network.p2p.storage.persistence.MapStoreService;

import bisq.common.config.Config;
import bisq.common.persistence.PersistenceManager;

import javax.inject.Inject;
import javax.inject.Named;

import java.io.File;

import java.util.Map;

import lombok.extern.slf4j.Slf4j;

@Slf4j
public class SignedWitnessStorageService extends MapStoreService<SignedWitnessStore, PersistableNetworkPayload> {
    private static final String FILE_NAME = "SignedWitnessStore";
    @SuppressWarnings("deprecation")
    private final ArbitratorManager arbitratorManager;


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    public SignedWitnessStorageService(@Named(Config.STORAGE_DIR) File storageDir,
                                       PersistenceManager<SignedWitnessStore> persistenceManager,
                                       @SuppressWarnings("deprecation") ArbitratorManager arbitratorManager) {
        super(storageDir, persistenceManager);
        this.arbitratorManager = arbitratorManager;
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // API
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    protected void initializePersistenceManager() {
        persistenceManager.initialize(store, PersistenceManager.Source.NETWORK);
    }

    @Override
    public String getFileName() {
        return FILE_NAME;
    }

    @Override
    public Map<P2PDataStorage.ByteArray, PersistableNetworkPayload> getMap() {
        return store.getMap();
    }

    @Override
    public boolean canHandle(PersistableNetworkPayload payload) {
        return payload instanceof SignedWitness;
    }

    @Override
    protected boolean canAddFrom(PersistableNetworkPayload payload, PayloadSource source) {
        return isValidForStorage(payload);
    }

    private boolean isValidForStorage(PersistableNetworkPayload payload) {
        if (!(payload instanceof SignedWitness witness) || !witness.verifyHashSize()) {
            return false;
        }
        return !witness.isSignedByArbitrator() || ArbitratorWitnessVerifier.verifyForStorage(witness, arbitratorManager);
    }

    @Override
    protected void readFromResources(String postFix, Runnable completeHandler) {
        super.readFromResources(postFix, () -> {
            removeInvalidWitnesses();
            completeHandler.run();
        });
    }

    @Override
    protected void readFromResourcesSync(String postFix) {
        super.readFromResourcesSync(postFix);
        removeInvalidWitnesses();
    }

    private void removeInvalidWitnesses() {
        int sizeBefore = getMap().size();
        getMap().values().removeIf(payload -> !isValidForStorage(payload));
        int removed = sizeBefore - getMap().size();
        if (removed > 0) {
            log.warn("Removed {} invalid signed witnesses from the store", removed);
            requestPersistence();
        }
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Protected
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    protected SignedWitnessStore createStore() {
        return new SignedWitnessStore();
    }
}
