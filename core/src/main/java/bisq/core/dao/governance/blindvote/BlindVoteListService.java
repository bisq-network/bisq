/*
 * This file is part of bisq.
 *
 * bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.core.dao.governance.blindvote;

import bisq.core.dao.DaoSetupService;
import bisq.core.dao.governance.blindvote.storage.BlindVotePayload;
import bisq.core.dao.governance.blindvote.storage.BlindVoteStorageService;
import bisq.core.dao.state.DaoStateListener;
import bisq.core.dao.state.DaoStateService;

import bisq.network.p2p.P2PService;
import bisq.network.p2p.storage.payload.PersistableNetworkPayload;
import bisq.network.p2p.storage.persistence.AppendOnlyDataStoreListener;
import bisq.network.p2p.storage.persistence.AppendOnlyDataStoreService;

import javax.inject.Inject;

import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import java.util.List;
import java.util.stream.Collectors;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

/**
 * Maintains the DAO view of blind votes admitted to the append-only store.
 */
@Slf4j
public class BlindVoteListService implements AppendOnlyDataStoreListener, DaoStateListener, DaoSetupService {
    private final DaoStateService daoStateService;
    private final P2PService p2PService;
    private final BlindVoteStorageService blindVoteStorageService;
    private final BlindVoteValidator blindVoteValidator;
    @Getter
    private final ObservableList<BlindVotePayload> blindVotePayloads = FXCollections.observableArrayList();


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    public BlindVoteListService(DaoStateService daoStateService,
                                P2PService p2PService,
                                BlindVoteStorageService blindVoteStorageService,
                                AppendOnlyDataStoreService appendOnlyDataStoreService,
                                BlindVoteValidator blindVoteValidator) {
        this.daoStateService = daoStateService;
        this.p2PService = p2PService;
        this.blindVoteStorageService = blindVoteStorageService;
        this.blindVoteValidator = blindVoteValidator;

        appendOnlyDataStoreService.addService(blindVoteStorageService);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // DaoSetupService
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public void addListeners() {
        daoStateService.addDaoStateListener(this);
        p2PService.getP2PDataStorage().addAppendOnlyDataStoreListener(this);
    }

    @Override
    public void start() {
        blindVoteStorageService.getMap().values().forEach(this::onAdded);
    }


    @Override
    public void onParseBlockChainComplete() {
        for (BlindVotePayload payload : blindVoteStorageService.drainPendingBroadcasts()) {
            p2PService.getP2PDataStorage().addPersistableNetworkPayloadFromBroadcast(payload, null);
        }
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // AppendOnlyDataStoreListener
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public void onAdded(PersistableNetworkPayload payload) {
        if (payload instanceof BlindVotePayload blindVotePayload && !blindVotePayloads.contains(blindVotePayload)) {
            BlindVote blindVote = blindVotePayload.getBlindVote();
            if (blindVoteValidator.areDataFieldsValid(blindVote)) {
                blindVotePayloads.add(blindVotePayload);
            } else {
                log.warn("We received an invalid blindVotePayload. blindVoteTxId={}", blindVote.getTxId());
            }
        }
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // API
    ///////////////////////////////////////////////////////////////////////////////////////////

    public List<BlindVote> getBlindVotesInPhaseAndCycle() {
        return blindVotePayloads.stream()
                .filter(blindVotePayload -> blindVoteValidator.isTxInPhaseAndCycle(blindVotePayload.getBlindVote()))
                .map(BlindVotePayload::getBlindVote)
                .collect(Collectors.toList());
    }

    public List<BlindVote> getConfirmedBlindVotes() {
        return blindVotePayloads.stream()
                .filter(blindVotePayload -> blindVoteValidator.areDataFieldsValidAndTxConfirmed(blindVotePayload.getBlindVote()))
                .map(BlindVotePayload::getBlindVote)
                .collect(Collectors.toList());
    }
}
