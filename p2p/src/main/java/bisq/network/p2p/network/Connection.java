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

package bisq.network.p2p.network;

import bisq.network.p2p.BundleOfEnvelopes;
import bisq.network.p2p.CloseConnectionMessage;
import bisq.network.p2p.ExtendedDataSizePermission;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.SendersNodeAddressAwareEnvelope;
import bisq.network.p2p.SupportedCapabilitiesMessage;
import bisq.network.p2p.peers.keepalive.messages.KeepAliveMessage;
import bisq.network.p2p.storage.P2PDataStorage;
import bisq.network.p2p.storage.messages.AddDataMessage;
import bisq.network.p2p.storage.messages.AddPersistableNetworkPayloadMessage;
import bisq.network.p2p.storage.messages.BroadcastMessage;
import bisq.network.p2p.storage.messages.RemoveDataMessage;
import bisq.network.p2p.storage.payload.CapabilityRequiringPayload;
import bisq.network.p2p.storage.payload.PersistableNetworkPayload;

import bisq.common.Proto;
import bisq.common.UserThread;
import bisq.common.app.Capabilities;
import bisq.common.app.HasCapabilities;
import bisq.common.app.Version;
import bisq.common.config.Config;
import bisq.common.proto.ProtobufferException;
import bisq.common.proto.network.NetworkEnvelope;
import bisq.common.proto.network.NetworkProtoResolver;
import bisq.common.util.SingleThreadExecutorUtils;
import bisq.common.util.Utilities;

import com.google.protobuf.InvalidProtocolBufferException;

import javax.inject.Inject;

import com.google.common.base.Throwables;
import com.google.common.util.concurrent.Uninterruptibles;

import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;

import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InvalidClassException;
import java.io.OptionalDataException;
import java.io.StreamCorruptedException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import java.lang.ref.WeakReference;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import org.jetbrains.annotations.Nullable;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;

/**
 * Connection is created by the server thread or by sendMessage from NetworkNode.
 * All handlers are called on User thread.
 */
@Slf4j
public class Connection implements HasCapabilities, Runnable, MessageListener {

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Static
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    @Nullable
    private static Config config;

    // Leaving some constants package-private for tests to know limits.
    private static final int PERMITTED_MESSAGE_SIZE = 200 * 1024;                       // 200 kb
    private static final int MAX_PERMITTED_MESSAGE_SIZE = 10 * 1024 * 1024;             // 10 MB (425 offers resulted in about 660 kb, mailbox msg will add more to it) offer has usually 2 kb, mailbox 3kb.
    //TODO decrease limits again after testing
    private static final int SOCKET_TIMEOUT = (int) TimeUnit.SECONDS.toMillis(240);
    private static final int SHUTDOWN_TIMEOUT = 100;

    public static int getPermittedMessageSize() {
        return PERMITTED_MESSAGE_SIZE;
    }

    public static int getMaxPermittedMessageSize() {
        return MAX_PERMITTED_MESSAGE_SIZE;
    }

    public static int getShutdownTimeout() {
        return SHUTDOWN_TIMEOUT;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Class fields
    ///////////////////////////////////////////////////////////////////////////////////////////

    private final Socket socket;
    private final ConnectionListener connectionListener;
    @Nullable
    private final BanFilter banFilter;
    @Nullable
    private final OnionAddressAuthentication onionAuthentication;
    private volatile boolean verifiedOnionAddressProof;
    @Getter
    private final String uid;
    private final ExecutorService executorService;
    @Getter
    private final Statistic statistic;
    @Getter
    private final ConnectionState connectionState;
    @Getter
    private final ConnectionStatistics connectionStatistics;

    // set in init
    private ProtoOutputStream protoOutputStream;
    // Set in init before the input handler starts, which reads them on its own thread. Actions before
    // ExecutorService.execute happen-before the task, so it sees them although they are not final.
    private InputStream protoInputStream;
    private NetworkEnvelopeReader networkEnvelopeReader;

    // mutable data, set from other threads but not changed internally.
    @Getter
    private volatile Optional<NodeAddress> peersNodeAddressOptional = Optional.empty();
    @Getter
    private volatile boolean stopped;

    @Getter
    private final ObjectProperty<NodeAddress> peersNodeAddressProperty = new SimpleObjectProperty<>();
    private final List<Long> messageTimeStamps = new ArrayList<>();
    private final CopyOnWriteArraySet<MessageListener> messageListeners = new CopyOnWriteArraySet<>();
    private volatile long lastSendTimeStamp = 0;
    // We use a weak reference here to ensure that no connection causes a memory leak in case it get closed without
    // the shutDown being called.
    private final CopyOnWriteArraySet<WeakReference<SupportedCapabilitiesListener>> capabilitiesListeners = new CopyOnWriteArraySet<>();

    // Set by the thread which reports the violation, for example the user thread, and read by the read thread
    @Getter
    private volatile RuleViolation ruleViolation;
    private final ConcurrentHashMap<RuleViolation, Integer> ruleViolations = new ConcurrentHashMap<>();
    // For the log of the elements of bundles which we drop without a rule violation
    private long lastInvalidBundleElementLogTimeStamp;

    private final Capabilities capabilities = new Capabilities();


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor
    ///////////////////////////////////////////////////////////////////////////////////////////

    Connection(Socket socket,
               MessageListener messageListener,
               ConnectionListener connectionListener,
               @Nullable NodeAddress peersNodeAddress,
               NetworkProtoResolver networkProtoResolver,
               @Nullable BanFilter banFilter) {
        this(socket, messageListener, connectionListener, peersNodeAddress, networkProtoResolver, banFilter, null);
    }

    Connection(Socket socket,
               MessageListener messageListener,
               ConnectionListener connectionListener,
               @Nullable NodeAddress peersNodeAddress,
               NetworkProtoResolver networkProtoResolver,
               @Nullable BanFilter banFilter,
               @Nullable OnionAddressAuthentication onionAuthentication) {
        this.onionAuthentication = onionAuthentication;
        this.socket = socket;
        this.connectionListener = connectionListener;
        this.banFilter = banFilter;

        this.uid = UUID.randomUUID().toString();
        this.executorService = SingleThreadExecutorUtils.getSingleThreadExecutor("Executor service for connection with uid " + uid);

        statistic = new Statistic();

        addMessageListener(messageListener);

        this.networkProtoResolver = networkProtoResolver;
        connectionState = new ConnectionState(this);
        connectionStatistics = new ConnectionStatistics(this, connectionState);
        init(peersNodeAddress);
    }

    private void init(@Nullable NodeAddress peersNodeAddress) {
        try {
            socket.setSoTimeout(SOCKET_TIMEOUT);
            // Need to access first the ObjectOutputStream otherwise the ObjectInputStream would block
            // See: https://stackoverflow.com/questions/5658089/java-creating-a-new-objectinputstream-blocks/5658109#5658109
            // When you construct an ObjectInputStream, in the constructor the class attempts to read a header that
            // the associated ObjectOutputStream on the other end of the connection has written.
            // It will not return until that header has been read.
            protoOutputStream = new ProtoOutputStream(socket.getOutputStream(), statistic,
                    peersNodeAddress != null && onionAuthentication != null ?
                            () -> onionAuthentication.sign(peersNodeAddress) : null);
            protoInputStream = socket.getInputStream();
            networkEnvelopeReader = new NetworkEnvelopeReader(protoInputStream, MAX_PERMITTED_MESSAGE_SIZE);
            // The dialed address is bound before the input handler starts, so that a sender address stated
            // by the peer cannot replace it.
            if (peersNodeAddress != null)
                setPeersNodeAddress(peersNodeAddress);

            // We create a thread for handling inputStream data. With execute, an error which run passes on reaches
            // the uncaught exception handler, while submit would keep it in a Future that nobody reads.
            executorService.execute(this);

            if (peersNodeAddress != null && banFilter != null && banFilter.isPeerBanned(peersNodeAddress)) {
                log.warn("We created an outbound connection with a banned peer");
                reportInvalidRequest(RuleViolation.PEER_BANNED);
            }
            UserThread.execute(() -> connectionListener.onConnection(this));
        } catch (Throwable e) {
            handleException(e);
        }
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // API
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public Capabilities getCapabilities() {
        return capabilities;
    }

    void sendMessage(NetworkEnvelope networkEnvelope) throws SocketException {
        long ts = System.currentTimeMillis();
        log.debug(">> Send networkEnvelope of type: {}", networkEnvelope.getClass().getSimpleName());

        if (stopped) {
            throw new ConnectionClosedException(this, null);
        }

        if (banFilter != null &&
                peersNodeAddressOptional.isPresent() &&
                banFilter.isPeerBanned(peersNodeAddressOptional.get())) {
            log.warn("We tried to send a message to a banned peer. message={}", networkEnvelope.getClass().getSimpleName());
            reportInvalidRequest(RuleViolation.PEER_BANNED);
            throw new SocketException("Cannot send to a banned peer");
        }

        if (!testCapability(networkEnvelope)) {
            log.debug("Capability for networkEnvelope is required but not supported");
            return;
        }
        int networkEnvelopeSize = networkEnvelope.toProtoNetworkEnvelope().getSerializedSize();
        try {
            // Throttle outbound network_messages
            long now = System.currentTimeMillis();
            long elapsed = now - lastSendTimeStamp;
            if (elapsed < getSendMsgThrottleTrigger()) {
                log.debug("We got 2 sendMessage requests in less than {} ms. We set the thread to sleep " +
                                "for {} ms to avoid flooding our peer. lastSendTimeStamp={}, now={}, elapsed={}, networkEnvelope={}",
                        getSendMsgThrottleTrigger(), getSendMsgThrottleSleep(), lastSendTimeStamp, now, elapsed,
                        networkEnvelope.getClass().getSimpleName());

                Thread.sleep(getSendMsgThrottleSleep());
            }

            lastSendTimeStamp = now;

            if (stopped) {
                throw new ConnectionClosedException(this, null);
            }
            protoOutputStream.writeEnvelope(networkEnvelope);
            UserThread.execute(() -> messageListeners.forEach(e -> e.onMessageSent(networkEnvelope, this)));
            UserThread.execute(() -> connectionStatistics.addSendMsgMetrics(System.currentTimeMillis() - ts, networkEnvelopeSize));
        } catch (ConnectionClosedException e) {
            throw e;
        } catch (Throwable t) {
            // Closes the connection if it is still open
            handleException(t);
            throw new ConnectionClosedException(this, t);
        }
    }

    public boolean testCapability(NetworkEnvelope networkEnvelope) {
        if (networkEnvelope instanceof BundleOfEnvelopes) {
            // We remove elements in the list which fail the capability test
            BundleOfEnvelopes bundleOfEnvelopes = (BundleOfEnvelopes) networkEnvelope;
            updateBundleOfEnvelopes(bundleOfEnvelopes);
            // If the bundle is empty we dont send the networkEnvelope
            return !bundleOfEnvelopes.getEnvelopes().isEmpty();
        }

        return extractCapabilityRequiringPayload(networkEnvelope)
                .map(this::testCapability)
                .orElse(true);
    }

    private boolean testCapability(CapabilityRequiringPayload capabilityRequiringPayload) {
        boolean result = capabilities.containsAll(capabilityRequiringPayload.getRequiredCapabilities());
        if (!result) {
            log.debug("We did not send {} because capabilities are not supported.",
                    capabilityRequiringPayload.getClass().getSimpleName());
        }
        return result;
    }

    private void updateBundleOfEnvelopes(BundleOfEnvelopes bundleOfEnvelopes) {
        List<NetworkEnvelope> toRemove = bundleOfEnvelopes.getEnvelopes().stream()
                .filter(networkEnvelope -> !testCapability(networkEnvelope))
                .collect(Collectors.toList());
        bundleOfEnvelopes.getEnvelopes().removeAll(toRemove);
    }

    private Optional<CapabilityRequiringPayload> extractCapabilityRequiringPayload(Proto proto) {
        Proto candidate = proto;
        // Lets check if our networkEnvelope is a wrapped data structure
        if (proto instanceof AddDataMessage) {
            candidate = (((AddDataMessage) proto).getProtectedStorageEntry()).getProtectedStoragePayload();
        } else if (proto instanceof RemoveDataMessage) {
            candidate = (((RemoveDataMessage) proto).getProtectedStorageEntry()).getProtectedStoragePayload();
        } else if (proto instanceof AddPersistableNetworkPayloadMessage) {
            candidate = (((AddPersistableNetworkPayloadMessage) proto).getPersistableNetworkPayload());
        }

        if (candidate instanceof CapabilityRequiringPayload) {
            return Optional.of((CapabilityRequiringPayload) candidate);
        }
        return Optional.empty();
    }

    public void addMessageListener(MessageListener messageListener) {
        boolean isNewEntry = messageListeners.add(messageListener);
        if (!isNewEntry)
            log.warn("Try to add a messageListener which was already added.");
    }

    public void removeMessageListener(MessageListener messageListener) {
        boolean contained = messageListeners.remove(messageListener);
        if (!contained)
            log.debug("Try to remove a messageListener which was never added.\n\t" +
                    "That might happen because of async behaviour of CopyOnWriteArraySet");
    }

    public void addWeakCapabilitiesListener(SupportedCapabilitiesListener listener) {
        capabilitiesListeners.add(new WeakReference<>(listener));
    }

    private boolean violatesThrottleLimit() {
        long now = System.currentTimeMillis();

        messageTimeStamps.add(now);

        // clean list
        while (messageTimeStamps.size() > getMsgThrottlePer10Sec())
            messageTimeStamps.remove(0);

        return violatesThrottleLimit(now, 1, getMsgThrottlePerSec()) ||
                violatesThrottleLimit(now, 10, getMsgThrottlePer10Sec());
    }

    private int getMsgThrottlePerSec() {
        return config != null ? config.msgThrottlePerSec : 200;
    }

    private int getMsgThrottlePer10Sec() {
        return config != null ? config.msgThrottlePer10Sec : 1000;
    }

    private int getSendMsgThrottleSleep() {
        return config != null ? config.sendMsgThrottleSleep : 50;
    }

    private int getSendMsgThrottleTrigger() {
        return config != null ? config.sendMsgThrottleTrigger : 20;
    }

    private boolean violatesThrottleLimit(long now, int seconds, int messageCountLimit) {
        if (messageTimeStamps.size() >= messageCountLimit) {

            // find the entry in the message timestamp history which determines whether we overshot the limit or not
            long compareValue = messageTimeStamps.get(messageTimeStamps.size() - messageCountLimit);

            // if duration < seconds sec we received too much network_messages
            if (now - compareValue < TimeUnit.SECONDS.toMillis(seconds)) {
                log.error("violatesThrottleLimit {}/{} second(s)", messageCountLimit, seconds);

                return true;
            }
        }

        return false;
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // MessageListener implementation
    ///////////////////////////////////////////////////////////////////////////////////////////

    // Only receive non - CloseConnectionMessage network_messages
    @Override
    public void onMessage(NetworkEnvelope networkEnvelope, Connection connection) {
        checkArgument(connection.equals(this));
        if (networkEnvelope instanceof BundleOfEnvelopes) {
            onBundleOfEnvelopes((BundleOfEnvelopes) networkEnvelope, connection);
        } else {
            UserThread.execute(() -> messageListeners.forEach(e -> e.onMessage(networkEnvelope, connection)));
        }
    }

    private void onBundleOfEnvelopes(BundleOfEnvelopes bundleOfEnvelopes, Connection connection) {
        // Each element which cannot be parsed violates the rule of a single message which cannot be parsed. If that
        // closes the connection, no element of the bundle is delivered.
        int numUnparsableEnvelopes = bundleOfEnvelopes.getNumUnparsableEnvelopes();
        if (numUnparsableEnvelopes > 0) {
            log.warn("We received {} elements of a BundleOfEnvelopes which cannot be parsed", numUnparsableEnvelopes);
            for (int i = 0; i < numUnparsableEnvelopes; i++) {
                if (reportInvalidRequest(RuleViolation.INVALID_DATA_TYPE)) {
                    return;
                }
            }
        }

        Map<P2PDataStorage.ByteArray, Set<NetworkEnvelope>> itemsByHash = new HashMap<>();
        Set<NetworkEnvelope> envelopesToProcess = new HashSet<>();
        List<NetworkEnvelope> networkEnvelopes = bundleOfEnvelopes.getEnvelopes();
        for (NetworkEnvelope networkEnvelope : networkEnvelopes) {
            // Only broadcast messages are bundled (Broadcaster). Another message type, or a bundle in the bundle, would
            // skip the handling which only a single message gets, for example the one of a CloseConnectionMessage or of
            // a sender address; no broadcast message has a sender address. No relay passes such an element on, so it
            // violates a rule. If the violation closes the connection, no element of the bundle is delivered.
            if (!(networkEnvelope instanceof BroadcastMessage) || networkEnvelope instanceof BundleOfEnvelopes) {
                log.warn("We received a {} in a BundleOfEnvelopes, which may only hold broadcast messages",
                        networkEnvelope.getClass().getSimpleName());
                if (reportInvalidRequest(RuleViolation.INVALID_DATA_TYPE)) {
                    return;
                }
                continue;
            }

            String reasonToDrop = getReasonToDropBundleElement(networkEnvelope);
            if (reasonToDrop != null) {
                logDroppedBundleElement(networkEnvelope, reasonToDrop);
                continue;
            }

            if (networkEnvelope instanceof AddPersistableNetworkPayloadMessage) {
                PersistableNetworkPayload persistableNetworkPayload = ((AddPersistableNetworkPayloadMessage) networkEnvelope).getPersistableNetworkPayload();
                byte[] hash = persistableNetworkPayload.getHash();
                String itemName = persistableNetworkPayload.getClass().getSimpleName();
                P2PDataStorage.ByteArray byteArray = new P2PDataStorage.ByteArray(hash);
                itemsByHash.putIfAbsent(byteArray, new HashSet<>());
                Set<NetworkEnvelope> envelopesByHash = itemsByHash.get(byteArray);
                if (!envelopesByHash.contains(networkEnvelope)) {
                    envelopesByHash.add(networkEnvelope);
                    envelopesToProcess.add(networkEnvelope);
                } else {
                    log.debug("We got duplicated items for {}. We ignore the duplicates. Hash: {}",
                            itemName, Utilities.encodeToHex(hash));
                }
            } else {
                envelopesToProcess.add(networkEnvelope);
            }
        }
        envelopesToProcess.forEach(envelope -> UserThread.execute(() ->
                messageListeners.forEach(listener -> listener.onMessage(envelope, connection))));
    }

    // An element of a bundle passes the checks of a single message: the hash size of its payload, the size limit of
    // its type and the network. A relay of an earlier version stores and relays elements without them: payloads of
    // any size, a SignedWitness which this version rejects as malformed, and some messages with the message version
    // which it received. We cannot tell the relay from the peer which created the element, so we drop it without a
    // rule violation. Returns null if the element passes the checks.
    @Nullable
    private static String getReasonToDropBundleElement(NetworkEnvelope element) {
        if (element instanceof AddPersistableNetworkPayloadMessage &&
                !((AddPersistableNetworkPayloadMessage) element).getPersistableNetworkPayload().verifyHashSize()) {
            return "wrong hash size or malformed payload";
        }

        // The serialized form of the element as we handle and relay it. Bytes which the parse drops, like unknown
        // fields, are counted in the size of the bundle.
        protobuf.NetworkEnvelope proto = element.toProtoNetworkEnvelope();
        int size = proto.getSerializedSize();
        if (exceedsPermittedSize(element, size)) {
            return "above the size limit of its type, size=" + size;
        }

        if (proto.getMessageVersion() != Version.getP2PMessageVersion()) {
            return "of another network, message version=" + proto.getMessageVersion();
        }

        return null;
    }

    // At most once per 10 seconds for each connection, as any peer can send such elements without a rule violation
    private void logDroppedBundleElement(NetworkEnvelope element, String reason) {
        long now = System.currentTimeMillis();
        if (now - lastInvalidBundleElementLogTimeStamp >= TimeUnit.SECONDS.toMillis(10)) {
            lastInvalidBundleElementLogTimeStamp = now;
            log.warn("We drop a {} of a BundleOfEnvelopes without a rule violation: {}. peer={}, uid={}",
                    element.getClass().getSimpleName(), reason,
                    peersNodeAddressOptional.map(NodeAddress::getFullAddress).orElse("unknown"), uid);
        }
    }

    private static boolean exceedsPermittedSize(NetworkEnvelope networkEnvelope, int size) {
        return networkEnvelope instanceof ExtendedDataSizePermission ?
                size > MAX_PERMITTED_MESSAGE_SIZE :
                size > PERMITTED_MESSAGE_SIZE;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Setters
    ///////////////////////////////////////////////////////////////////////////////////////////

    private void setPeersNodeAddress(NodeAddress peerNodeAddress) {
        checkNotNull(peerNodeAddress, "peerAddress must not be null");
        peersNodeAddressOptional = Optional.of(peerNodeAddress);

        if (this instanceof InboundConnection) {
            log.debug("\n\n############################################################\n" +
                    "We got the peers node address set.\n" +
                    "peersNodeAddress= " + peerNodeAddress.getFullAddress() +
                    "\nconnection.uid=" + getUid() +
                    "\n############################################################\n");
        }

        peersNodeAddressProperty.set(peerNodeAddress);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Getters
    ///////////////////////////////////////////////////////////////////////////////////////////

    /** The first sender claim carried a fresh proof made with the claimed onion service key. */
    public boolean hasVerifiedOnionAddressProof() {
        return verifiedOnionAddressProof;
    }

    public boolean hasPeersNodeAddress() {
        return peersNodeAddressOptional.isPresent();
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // ShutDown
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void shutDown(CloseConnectionReason closeConnectionReason) {
        shutDown(closeConnectionReason, null);
    }

    public void shutDown(CloseConnectionReason closeConnectionReason, @Nullable Runnable shutDownCompleteHandler) {
        log.debug("shutDown: peersNodeAddressOptional={}, closeConnectionReason={}",
                peersNodeAddressOptional, closeConnectionReason);

        connectionState.shutDown();

        if (!stopped) {
            String peersNodeAddress = peersNodeAddressOptional.map(NodeAddress::toString).orElse("null");
            log.debug("\n\n%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%\n" +
                    "ShutDown connection:"
                    + "\npeersNodeAddress=" + peersNodeAddress
                    + "\ncloseConnectionReason=" + closeConnectionReason
                    + "\nuid=" + uid
                    + "\n%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%\n");

            if (closeConnectionReason.sendCloseMessage) {
                new Thread(() -> {
                    try {
                        String reason = closeConnectionReason == CloseConnectionReason.RULE_VIOLATION ?
                                getRuleViolation().name() : closeConnectionReason.name();
                        sendMessage(new CloseConnectionMessage(reason));

                        stopped = true;

                        Uninterruptibles.sleepUninterruptibly(200, TimeUnit.MILLISECONDS);
                    } catch (Throwable t) {
                        if (Throwables.getRootCause(t) instanceof IOException) {
                            // The connection closed before or while the message was written, for example by the
                            // peer or a ban. The message is a courtesy, and the path that closed the connection
                            // logged its cause.
                            log.debug("Close message not sent: {}", t.toString());
                        } else {
                            log.error("Close message not sent", t);
                        }
                    } finally {
                        stopped = true;
                        UserThread.execute(() -> doShutDown(closeConnectionReason, shutDownCompleteHandler));
                    }
                }, "Connection:SendCloseConnectionMessage-" + this.uid).start();
            } else {
                stopped = true;
                doShutDown(closeConnectionReason, shutDownCompleteHandler);
            }
        } else {
            //TODO find out why we get called that
            log.debug("stopped was already at shutDown call");
            UserThread.execute(() -> doShutDown(closeConnectionReason, shutDownCompleteHandler));
        }
    }

    private void doShutDown(CloseConnectionReason closeConnectionReason, @Nullable Runnable shutDownCompleteHandler) {
        // Use UserThread.execute as it's not clear if that is called from a non-UserThread
        UserThread.execute(() -> connectionListener.onDisconnect(closeConnectionReason, this));
        try {
            protoOutputStream.onConnectionShutdown();
            socket.close();
        } catch (SocketException e) {
            log.trace("SocketException at shutdown might be expected {}", e.getMessage());
        } catch (IOException e) {
            log.error("Exception at shutdown. " + e.getMessage());
            e.printStackTrace();
        } finally {
            capabilitiesListeners.clear();

            try {
                protoInputStream.close();
            } catch (IOException e) {
                log.error(e.getMessage());
                e.printStackTrace();
            }

            Utilities.shutdownAndAwaitTermination(executorService, SHUTDOWN_TIMEOUT, TimeUnit.MILLISECONDS);

            log.debug("Connection shutdown complete {}", this);
            // Use UserThread.execute as it's not clear if that is called from a non-UserThread
            if (shutDownCompleteHandler != null)
                UserThread.execute(shutDownCompleteHandler);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Connection)) return false;

        Connection that = (Connection) o;

        return uid.equals(that.uid);

    }

    @Override
    public int hashCode() {
        return uid.hashCode();
    }

    @Override
    public String toString() {
        return "Connection{" +
                "peerAddress=" + peersNodeAddressOptional +
                ", connectionState=" + connectionState +
                ", connectionType=" + (this instanceof InboundConnection ? "InboundConnection" : "OutboundConnection") +
                ", uid='" + uid + '\'' +
                '}';
    }

    public String printDetails() {
        String portInfo;
        if (socket.getLocalPort() == 0)
            portInfo = "port=" + socket.getPort();
        else
            portInfo = "localPort=" + socket.getLocalPort() + "/port=" + socket.getPort();

        return "Connection{" +
                "peerAddress=" + peersNodeAddressOptional +
                ", connectionState=" + connectionState +
                ", portInfo=" + portInfo +
                ", uid='" + uid + '\'' +
                ", ruleViolation=" + ruleViolation +
                ", ruleViolations=" + ruleViolations +
                ", supportedCapabilities=" + capabilities +
                ", stopped=" + stopped +
                '}';
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // SharedSpace
    ///////////////////////////////////////////////////////////////////////////////////////////

    /**
     * Holds all shared data between Connection and InputHandler
     * Runs in same thread as Connection
     */


    public boolean reportInvalidRequest(RuleViolation ruleViolation) {
        log.info("We got reported the ruleViolation {} at connection with address{} and uid {}", ruleViolation, this.getPeersNodeAddressProperty(), this.getUid());
        int numRuleViolations;
        numRuleViolations = ruleViolations.getOrDefault(ruleViolation, 0);

        numRuleViolations++;
        ruleViolations.put(ruleViolation, numRuleViolations);

        if (numRuleViolations >= ruleViolation.maxTolerance) {
            log.warn("We close connection as we received too many corrupt requests. " +
                    "ruleViolations={} " +
                    "connection with address{} and uid {}", ruleViolations, peersNodeAddressProperty, uid);
            shutDownOnRuleViolation(ruleViolation);
            return true;
        } else {
            return false;
        }
    }

    private void shutDownOnRuleViolation(RuleViolation ruleViolation) {
        this.ruleViolation = ruleViolation;
        if (ruleViolation == RuleViolation.PEER_BANNED) {
            log.debug("We close connection due RuleViolation.PEER_BANNED. peersNodeAddress={}", getPeersNodeAddressOptional());
            shutDown(CloseConnectionReason.PEER_BANNED);
        } else if (ruleViolation == RuleViolation.INVALID_CLASS) {
            log.warn("We close connection due RuleViolation.INVALID_CLASS");
            shutDown(CloseConnectionReason.INVALID_CLASS_RECEIVED);
        } else {
            log.warn("We close connection due RuleViolation.RULE_VIOLATION");
            shutDown(CloseConnectionReason.RULE_VIOLATION);
        }
    }

    private void handleException(Throwable e) {
        CloseConnectionReason closeConnectionReason;

        // silent fail if we are shutdown
        if (stopped)
            return;

        if (e instanceof SocketException) {
            if (socket.isClosed())
                closeConnectionReason = CloseConnectionReason.SOCKET_CLOSED;
            else
                closeConnectionReason = CloseConnectionReason.RESET;

            log.info("SocketException (expected if connection lost). closeConnectionReason={}; connection={}", closeConnectionReason, this);
        } else if (e instanceof SocketTimeoutException || e instanceof TimeoutException) {
            closeConnectionReason = CloseConnectionReason.SOCKET_TIMEOUT;
            log.info("Shut down caused by exception {} on connection={}", e, this);
        } else if (e instanceof EOFException) {
            closeConnectionReason = CloseConnectionReason.TERMINATED;
            log.warn("Shut down caused by exception {} on connection={}", e, this);
        } else if (e instanceof OptionalDataException || e instanceof StreamCorruptedException) {
            closeConnectionReason = CloseConnectionReason.CORRUPTED_DATA;
            log.warn("Shut down caused by exception {} on connection={}", e, this);
        } else {
            // TODO sometimes we get StreamCorruptedException, OptionalDataException, IllegalStateException
            closeConnectionReason = CloseConnectionReason.UNKNOWN_EXCEPTION;
            log.warn("Unknown reason for exception at socket: {}\n\t" +
                            "peer={}\n\t" +
                            "Exception={}",
                    socket.toString(),
                    this.peersNodeAddressOptional,
                    e.toString());
        }
        shutDown(closeConnectionReason);
    }

    @Nullable
    private RuleViolation validatePeerAddress(NetworkEnvelope envelope, @Nullable protobuf.OnionAddressProof proof) {
        NodeAddress existing = peersNodeAddressOptional.orElse(null);
        NodeAddress sender = null;
        if (envelope instanceof SendersNodeAddressAwareEnvelope claim) {
            sender = claim.getSenderNodeAddress();
            // NodeAddress also caches its prefix hash. Only the host and port identify the peer.
            if (sender == null || (existing != null && (existing.getPort() != sender.getPort() ||
                    !existing.getHostName().equals(sender.getHostName())))) {
                return RuleViolation.SENDER_VERIFICATION_FAILED;
            }
            if (banFilter != null && banFilter.isPeerBanned(sender)) {
                return RuleViolation.PEER_BANNED;
            }
        }

        // A proof applies only to the first sender claim on this socket.
        boolean verified = false;
        if (proof != null) {
            if (onionAuthentication == null || existing != null || sender == null) {
                return RuleViolation.SENDER_VERIFICATION_FAILED;
            }
            OnionAddressAuthentication.Result result = onionAuthentication.verify(sender, proof);
            verified = result == OnionAddressAuthentication.Result.VERIFIED;
            if (!verified && result != OnionAddressAuthentication.Result.CLOCK_SKEW) {
                return RuleViolation.SENDER_VERIFICATION_FAILED;
            }
        }
        if (this instanceof InboundConnection && onionAuthentication != null &&
                (existing != null || sender != null) && !verifiedOnionAddressProof && !verified &&
                onionAuthentication.isRequired()) {
            return RuleViolation.SENDER_VERIFICATION_FAILED;
        }
        if (sender != null && existing == null) {
            verifiedOnionAddressProof = verified;
            setPeersNodeAddress(sender);
        }
        return null;
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // InputHandler
    ///////////////////////////////////////////////////////////////////////////////////////////

    // Runs in same thread as Connection, receives a message, performs several checks on it
    // (including throttling limits, validity and statistics)
    // and delivers it to the message listener given in the constructor.
    private final NetworkProtoResolver networkProtoResolver;

    private long lastReadTimeStamp;
    private boolean threadNameSet;

    @Override
    public void run() {
        try {
            Thread.currentThread().setName("InputHandler-" + Utilities.toTruncatedString(uid, 15));
            while (!stopped && !Thread.currentThread().isInterrupted()) {
                if (!threadNameSet && getPeersNodeAddressOptional().isPresent()) {
                    Thread.currentThread().setName("InputHandler-" + Utilities.toTruncatedString(getPeersNodeAddressOptional().get().getFullAddress(), 15));
                    threadNameSet = true;
                }
                try {
                    if (socket != null &&
                            socket.isClosed()) {
                        log.warn("Socket is null or closed socket={}", socket);
                        shutDown(CloseConnectionReason.SOCKET_CLOSED);
                        return;
                    }

                    // Blocking read from the inputStream
                    byte[] message;
                    try {
                        message = networkEnvelopeReader.receiveNextMessage();
                    } catch (InvalidProtocolBufferException e) {
                        // The length prefix is invalid or above the size limit. We did not read the message, so we
                        // cannot find the next one in the stream.
                        log.warn("We close the connection as the length prefix of a received message is invalid. {}. " +
                                "connection={}", e.getMessage(), this);
                        ruleViolations.merge(RuleViolation.MAX_MSG_SIZE_EXCEEDED, 1, Integer::sum);
                        shutDownOnRuleViolation(RuleViolation.MAX_MSG_SIZE_EXCEEDED);
                        return;
                    }
                    protobuf.NetworkEnvelope proto = message != null ? NetworkEnvelopeReader.parse(message) : null;

                    long ts = System.currentTimeMillis();

                    if (socket != null &&
                            socket.isClosed()) {
                        log.warn("Socket is null or closed socket={}", socket);
                        shutDown(CloseConnectionReason.SOCKET_CLOSED);
                        return;
                    }

                    if (proto == null) {
                        if (stopped) {
                            return;
                        }
                        if (protoInputStream.read() == -1) {
                            if (UserThread.isJvmShutdownInProgress()) {
                                log.debug("Connection input reached EOF during JVM shutdown");
                            } else {
                                log.warn("proto is null because protoInputStream.read()=-1 (EOF). That is expected if client got stopped without proper shutdown.");
                            }
                        } else {
                            log.warn("proto is null. protoInputStream.read()=" + protoInputStream.read());
                        }
                        shutDown(CloseConnectionReason.NO_PROTO_BUFFER_ENV);
                        return;
                    }

                    // The proof belongs to this socket only. Strip it before logging or decoding
                    // the application message, which may be stored or relayed.
                    protobuf.OnionAddressProof proof = null;
                    if (proto.hasOnionAddressProof()) {
                        proof = proto.getOnionAddressProof();
                        proto = proto.toBuilder().clearOnionAddressProof().build();
                    }

                    if (banFilter != null &&
                            peersNodeAddressOptional.isPresent() &&
                            banFilter.isPeerBanned(peersNodeAddressOptional.get())) {

                        log.warn("We got a message from a banned peer. proto={}", Utilities.toTruncatedString(proto));
                        reportInvalidRequest(RuleViolation.PEER_BANNED);
                        return;
                    }

                    // Throttle inbound network_messages
                    long now = System.currentTimeMillis();
                    long elapsed = now - lastReadTimeStamp;
                    if (elapsed < 10) {
                        log.debug("We got 2 network_messages received in less than 10 ms. We set the thread to sleep " +
                                        "for 20 ms to avoid getting flooded by our peer. lastReadTimeStamp={}, now={}, elapsed={}",
                                lastReadTimeStamp, now, elapsed);
                        Thread.sleep(20);
                    }

                    NetworkEnvelope networkEnvelope = networkProtoResolver.fromProto(proto);
                    lastReadTimeStamp = now;
                    log.debug("<< Received networkEnvelope of type: {}", networkEnvelope.getClass().getSimpleName());
                    // Protobuf can discard duplicate fields, so its serialized size can undercount received bytes.
                    int size = message.length;

                    // We want to track the size of each object even if it is invalid data
                    statistic.addReceivedBytes(size);

                    // We want to track the network_messages also before the checks, so do it early...
                    statistic.addReceivedMessage(networkEnvelope);

                    // First we check the size
                    boolean exceeds = exceedsPermittedSize(networkEnvelope, size);

                    // The tolerance of a rule violation only decides when we close the connection. We never deliver
                    // the message which violates the rule.
                    if (networkEnvelope instanceof AddPersistableNetworkPayloadMessage &&
                            !((AddPersistableNetworkPayloadMessage) networkEnvelope).getPersistableNetworkPayload().verifyHashSize()) {
                        log.warn("PersistableNetworkPayload.verifyHashSize failed: wrong hash size or malformed " +
                                "payload. hashSize={}; object={}",
                                ((AddPersistableNetworkPayloadMessage) networkEnvelope).getPersistableNetworkPayload().getHash().length,
                                Utilities.toTruncatedString(proto));
                        if (reportInvalidRequest(RuleViolation.MAX_MSG_SIZE_EXCEEDED))
                            return;
                        continue;
                    }

                    if (exceeds) {
                        log.warn("size > MAX_MSG_SIZE. size={}; object={}", size, Utilities.toTruncatedString(proto));

                        if (reportInvalidRequest(RuleViolation.MAX_MSG_SIZE_EXCEEDED))
                            return;
                        continue;
                    }

                    if (violatesThrottleLimit() && reportInvalidRequest(RuleViolation.THROTTLE_LIMIT_EXCEEDED))
                        return;

                    // Check P2P network ID
                    if (proto.getMessageVersion() != Version.getP2PMessageVersion()
                            && reportInvalidRequest(RuleViolation.WRONG_NETWORK_ID)) {
                        log.warn("RuleViolation.WRONG_NETWORK_ID. version of message={}, app version={}, " +
                                        "proto.toTruncatedString={}", proto.getMessageVersion(),
                                Version.getP2PMessageVersion(),
                                Utilities.toTruncatedString(proto.toString()));
                        return;
                    }

                    RuleViolation addressViolation = validatePeerAddress(networkEnvelope, proof);
                    if (addressViolation != null) {
                        reportInvalidRequest(addressViolation);
                        return;
                    }

                    boolean causedShutDown = maybeHandleSupportedCapabilitiesMessage(networkEnvelope);
                    if (causedShutDown) {
                        return;
                    }

                    if (networkEnvelope instanceof CloseConnectionMessage) {
                        // If we get a CloseConnectionMessage we shut down
                        log.debug("CloseConnectionMessage received. Reason={}\n\t" +
                                "connection={}", proto.getCloseConnectionMessage().getReason(), this);

                        if (CloseConnectionReason.PEER_BANNED.name().equals(proto.getCloseConnectionMessage().getReason())) {
                            log.warn("We got shut down because we are banned by the other peer. " +
                                    "(InputHandler.run CloseConnectionMessage). Peer: {}", getPeersNodeAddressOptional());
                        }
                        shutDown(CloseConnectionReason.CLOSE_REQUESTED_BY_PEER);
                        return;
                    } else if (!stopped) {
                        // We don't want to get the activity ts updated by ping/pong msg
                        if (!(networkEnvelope instanceof KeepAliveMessage))
                            statistic.updateLastActivityTimestamp();

                        if (!(networkEnvelope instanceof SendersNodeAddressAwareEnvelope) && peersNodeAddressOptional.isEmpty()) {
                            log.info("We got a {} from a peer with yet unknown address on connection with uid={}", networkEnvelope.getClass().getSimpleName(), uid);
                        }

                        onMessage(networkEnvelope, this);
                        // A rule violation of an element of a bundle can close the connection. Then we stop reading,
                        // as after a rule violation of a single message.
                        if (ruleViolation != null) {
                            return;
                        }
                        UserThread.execute(() -> connectionStatistics.addReceivedMsgMetrics(System.currentTimeMillis() - ts, size));
                    }
                } catch (InvalidClassException e) {
                    log.error(e.getMessage());
                    e.printStackTrace();
                    reportInvalidRequest(RuleViolation.INVALID_CLASS);
                } catch (ProtobufferException | NoClassDefFoundError | InvalidProtocolBufferException e) {
                    log.error(e.getMessage());
                    reportInvalidRequest(RuleViolation.INVALID_DATA_TYPE);
                } catch (OutOfMemoryError e) {
                    throw e;
                } catch (Throwable t) {
                    handleException(t);
                }
            }
        } catch (OutOfMemoryError e) {
            // After an OutOfMemoryError the application might not work as expected, so it is no fault of this
            // connection. The uncaught exception handler of the application decides, a headless node shuts down.
            throw e;
        } catch (Throwable t) {
            handleException(t);
        }
    }

    public boolean maybeHandleSupportedCapabilitiesMessage(NetworkEnvelope networkEnvelope) {
        if (!(networkEnvelope instanceof SupportedCapabilitiesMessage)) {
            return false;
        }

        Capabilities supportedCapabilities = ((SupportedCapabilitiesMessage) networkEnvelope).getSupportedCapabilities();
        if (supportedCapabilities == null || supportedCapabilities.isEmpty()) {
            return false;
        }

        if (this.capabilities.equals(supportedCapabilities)) {
            return false;
        }

        if (!Capabilities.hasMandatoryCapability(supportedCapabilities)) {
            log.info("We close a connection because of " +
                            "CloseConnectionReason.MANDATORY_CAPABILITIES_NOT_SUPPORTED " +
                            "to node {}. Capabilities of old node: {}, " +
                            "networkEnvelope class name={}",
                    getSenderNodeAddressAsString(networkEnvelope),
                    supportedCapabilities.prettyPrint(),
                    networkEnvelope.getClass().getSimpleName());
            shutDown(CloseConnectionReason.MANDATORY_CAPABILITIES_NOT_SUPPORTED);
            return true;
        }

        this.capabilities.set(supportedCapabilities);

        capabilitiesListeners.forEach(weakListener -> {
            SupportedCapabilitiesListener supportedCapabilitiesListener = weakListener.get();
            if (supportedCapabilitiesListener != null) {
                UserThread.execute(() -> supportedCapabilitiesListener.onChanged(supportedCapabilities));
            }
        });
        return false;
    }

    @Nullable
    private NodeAddress getSenderNodeAddress(NetworkEnvelope networkEnvelope) {
        return getPeersNodeAddressOptional().orElse(
                networkEnvelope instanceof SendersNodeAddressAwareEnvelope ?
                        ((SendersNodeAddressAwareEnvelope) networkEnvelope).getSenderNodeAddress() :
                        null);
    }

    private String getSenderNodeAddressAsString(NetworkEnvelope networkEnvelope) {
        NodeAddress nodeAddress = getSenderNodeAddress(networkEnvelope);
        return nodeAddress == null ? "null" : nodeAddress.getFullAddress();
    }
}
