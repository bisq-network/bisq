/*
 * This file is part of Bisq.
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

package bisq.core.dao.monitoring.network;

import bisq.core.dao.monitoring.model.StateHash;
import bisq.core.dao.monitoring.network.messages.GetStateHashesRequest;
import bisq.core.dao.monitoring.network.messages.GetStateHashesResponse;
import bisq.core.dao.monitoring.network.messages.NewStateHashMessage;

import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.network.Connection;
import bisq.network.p2p.network.MessageListener;
import bisq.network.p2p.network.NetworkNode;
import bisq.network.p2p.network.OutboundConnection;
import bisq.network.p2p.peers.Broadcaster;
import bisq.network.p2p.peers.PeerManager;
import bisq.network.p2p.seed.SeedNodeRepository;

import bisq.common.UserThread;
import bisq.common.proto.network.NetworkEnvelope;

import javax.inject.Inject;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.common.util.concurrent.SettableFuture;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;

@Slf4j
public abstract class StateNetworkService<Msg extends NewStateHashMessage<StH>,
        Req extends GetStateHashesRequest,
        Res extends GetStateHashesResponse<StH>,
        Han extends RequestStateHashesHandler<Req, Res>,
        StH extends StateHash> implements MessageListener {

    public interface Listener<Msg extends NewStateHashMessage<StH>, Req extends GetStateHashesRequest, StH extends StateHash> {
        void onNewStateHashMessage(Msg newStateHashMessage, Connection connection);

        void onGetStateHashRequest(Connection connection, Req getStateHashRequest);

        void onPeersStateHashes(List<StH> stateHashes, Optional<NodeAddress> peersNodeAddress);
    }

    public interface ResponseListener {
        void onSuccess(int serializedSize);

        void onFault();
    }

    // The DAO state hashes of all blocks since the genesis block do not fit into one message (12 MB in 2026, with a
    // limit of 10 MB), and a peer drops a message above its limit. A response has at most this many (about 1.5 MB),
    // those of the highest heights, as the requester does not request the others. A hash covers the hash of the
    // previous block, so the recent hashes show an earlier conflict as well, and a requester that takes over the
    // hashes continues its hash chain from the last one.
    @VisibleForTesting
    static final int MAX_STATE_HASHES_PER_RESPONSE = 50_000;

    protected final NetworkNode networkNode;
    protected final PeerManager peerManager;
    private final Broadcaster broadcaster;
    private final SeedNodeRepository seedNodeRepository;

    @Getter
    private final Map<NodeAddress, Han> requestStateHashHandlerMap = new HashMap<>();
    private final List<Listener<Msg, Req, StH>> listeners = new CopyOnWriteArrayList<>();
    private boolean messageListenerAdded;
    private final List<ResponseListener> responseListeners = new CopyOnWriteArrayList<>();


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    public StateNetworkService(NetworkNode networkNode,
                               PeerManager peerManager,
                               Broadcaster broadcaster,
                               SeedNodeRepository seedNodeRepository) {
        this.networkNode = networkNode;
        this.peerManager = peerManager;
        this.broadcaster = broadcaster;
        this.seedNodeRepository = seedNodeRepository;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Abstract
    ///////////////////////////////////////////////////////////////////////////////////////////

    protected abstract Req castToGetStateHashRequest(NetworkEnvelope networkEnvelope);


    protected abstract boolean isGetStateHashesRequest(NetworkEnvelope networkEnvelope);


    protected abstract Msg castToNewStateHashMessage(NetworkEnvelope networkEnvelope);


    protected abstract boolean isNewStateHashMessage(NetworkEnvelope networkEnvelope);

    protected abstract Res getGetStateHashesResponse(int nonce, List<StH> stateHashes);

    protected abstract Msg getNewStateHashMessage(StH myStateHash);

    protected abstract Han getRequestStateHashesHandler(NodeAddress nodeAddress,
                                                        RequestStateHashesHandler.Listener<Res> listener);


    ///////////////////////////////////////////////////////////////////////////////////////////
    // MessageListener implementation
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public void onMessage(NetworkEnvelope networkEnvelope, Connection connection) {
        if (isNewStateHashMessage(networkEnvelope)) {
            if (!(connection instanceof OutboundConnection) && !connection.hasVerifiedOnionAddressProof()) {
                return;
            }
            Msg newStateHashMessage = castToNewStateHashMessage(networkEnvelope);
            // A peer can claim a seed node address on an inbound connection, so we trust seed node hashes only on
            // outbound connections. We check the seed node list of the monitors, as PeerManager drops banned addresses.
            if (!(connection instanceof OutboundConnection) &&
                    connection.getPeersNodeAddressOptional().map(seedNodeRepository::isSeedNode).orElse(false)) {
                log.debug("We ignore a {} from peer {} which claims a seed node address on an inbound connection",
                        newStateHashMessage.getClass().getSimpleName(),
                        connection.getPeersNodeAddressOptional());
                return;
            }
            log.debug("We received a {} from peer {} with stateHash={} ",
                    newStateHashMessage.getClass().getSimpleName(),
                    connection.getPeersNodeAddressOptional(),
                    newStateHashMessage.getStateHash());
            listeners.forEach(e -> e.onNewStateHashMessage(newStateHashMessage, connection));
        } else if (isGetStateHashesRequest(networkEnvelope)) {
            Req getStateHashRequest = castToGetStateHashRequest(networkEnvelope);
            log.debug("We received a {} from peer {} for height={} ",
                    getStateHashRequest.getClass().getSimpleName(),
                    connection.getPeersNodeAddressOptional(),
                    getStateHashRequest.getHeight());
            listeners.forEach(e -> e.onGetStateHashRequest(connection, getStateHashRequest));
        }
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // API
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void addListeners() {
        if (!messageListenerAdded) {
            networkNode.addMessageListener(this);
            messageListenerAdded = true;
        }
    }

    public void sendGetStateHashesResponse(Connection connection, int nonce, List<StH> stateHashes) {
        List<StH> stateHashesForResponse = stateHashes.size() > MAX_STATE_HASHES_PER_RESPONSE ?
                stateHashes.stream()
                        .sorted(Comparator.comparingInt(StateHash::getHeight))
                        .skip(stateHashes.size() - MAX_STATE_HASHES_PER_RESPONSE)
                        .collect(Collectors.toList()) :
                stateHashes;
        Res getStateHashesResponse = getGetStateHashesResponse(nonce, stateHashesForResponse);
        log.info("Send {} with {} of {} stateHashes to peer {}", getStateHashesResponse.getClass().getSimpleName(),
                stateHashesForResponse.size(), stateHashes.size(), connection.getPeersNodeAddressOptional());
        SettableFuture<Connection> future = networkNode.sendMessage(connection, getStateHashesResponse);
        Futures.addCallback(future, new FutureCallback<>() {
            @Override
            public void onSuccess(Connection connection) {
                UserThread.execute(() -> responseListeners.forEach(listeners -> listeners.onSuccess(getStateHashesResponse.toProtoMessage().getSerializedSize()))
                );
            }

            @Override
            public void onFailure(@NotNull Throwable throwable) {
                UserThread.execute(() -> responseListeners.forEach(StateNetworkService.ResponseListener::onFault)
                );
            }
        }, MoreExecutors.directExecutor());
    }

    public void requestHashesFromAllConnectedSeedNodes(int fromHeight) {
        networkNode.getConfirmedConnections().stream()
                .filter(connection -> !connection.isStopped() &&
                        (connection instanceof OutboundConnection || connection.hasVerifiedOnionAddressProof()))
                .flatMap(connection -> connection.getPeersNodeAddressOptional().stream())
                .filter(peerManager::isSeedNode)
                .distinct()
                .forEach(address -> requestHashesFromSeedNode(fromHeight, address));
    }

    public void broadcastMyStateHash(StH myStateHash) {
        broadcaster.broadcast(getNewStateHashMessage(myStateHash), networkNode.getNodeAddress());
    }

    public void requestHashes(int fromHeight, String peersAddress) {
        requestHashesFromSeedNode(fromHeight, new NodeAddress(peersAddress));
    }

    public void reset() {
        requestStateHashHandlerMap.clear();
    }

    public boolean isSeedNode(NodeAddress nodeAddress) {
        return peerManager.isSeedNode(nodeAddress);
    }

    public void addResponseListener(ResponseListener responseListener) {
        responseListeners.add(responseListener);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Listeners
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void addListener(Listener<Msg, Req, StH> listener) {
        listeners.add(listener);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Private
    ///////////////////////////////////////////////////////////////////////////////////////////

    private void requestHashesFromSeedNode(int fromHeight, NodeAddress nodeAddress) {
        RequestStateHashesHandler.Listener<Res> listener = new RequestStateHashesHandler.Listener<>() {
            @Override
            public void onComplete(Res getStateHashesResponse, Optional<NodeAddress> peersNodeAddress) {
                requestStateHashHandlerMap.remove(nodeAddress);
                List<StH> stateHashes = getStateHashesResponse.getStateHashes();
                listeners.forEach(e -> e.onPeersStateHashes(stateHashes, peersNodeAddress));
            }

            @Override
            public void onFault(String errorMessage, @Nullable Connection connection) {
                log.warn("requestDaoStateHashesHandler with outbound connection failed.\n\tnodeAddress={}\n\t" +
                        "ErrorMessage={}", nodeAddress, errorMessage);
                requestStateHashHandlerMap.remove(nodeAddress);
            }
        };
        Han requestStateHashesHandler = getRequestStateHashesHandler(nodeAddress, listener);
        requestStateHashHandlerMap.put(nodeAddress, requestStateHashesHandler);
        requestStateHashesHandler.requestStateHashes(fromHeight);
    }
}
