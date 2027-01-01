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

import bisq.network.p2p.BootstrapListener;
import bisq.network.p2p.NetworkNotReadyException;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.storage.HashMapChangedListener;
import bisq.network.p2p.storage.payload.ProtectedStorageEntry;

import bisq.common.UserThread;
import bisq.common.config.Config;
import bisq.common.crypto.Hash;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.Sig;
import bisq.common.persistence.PersistenceManager;
import bisq.common.proto.persistable.PersistedDataHost;
import bisq.common.util.Hex;

import com.google.protobuf.InvalidProtocolBufferException;

import javax.inject.Inject;
import javax.inject.Singleton;

import java.time.Clock;
import java.time.Instant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import lombok.extern.slf4j.Slf4j;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * Receives, checks, stores and publishes security advisories. The node holds the newest valid security advisory of each type. Only a newer
 * security advisory of the same type ends it: a security advisory which leaves the P2P network stays, as any node which holds it could
 * remove its own copy, and an older security advisory cannot come back.
 */
@Slf4j
@Singleton
public class SecurityAdvisoryService implements PersistedDataHost {
    // The clocks of the signers and of this node may differ
    private static final long MAX_DATE_DRIFT = TimeUnit.HOURS.toMillis(2);
    private static final String NOT_CONNECTED = "Wait for Bisq to connect to the P2P network and try again.";

    public interface Listener {
        void onSecurityAdvisoriesChanged(List<SecurityAdvisory> securityAdvisories);
    }

    /**
     * A security advisory which this node has published and which is older than the one that the node holds.
     *
     * @param id     tells its entry of the P2P data apart from the others, also from one with the same content and another
     *               signature
     * @param signer the key which has signed it, empty if the release no longer lists that key
     */
    public record OlderSecurityAdvisory(String id, long date, Optional<SecurityAdvisorySigner> signer) {
    }

    private final P2PService p2PService;
    private final KeyRing keyRing;
    private final SecurityAdvisorySigners securityAdvisorySigners;
    private final PersistenceManager<SecurityAdvisoryStore> persistenceManager;
    private final Clock clock;
    private final SecurityAdvisoryStore securityAdvisoryStore = new SecurityAdvisoryStore();
    private final Map<SecurityAdvisoryType, HeldSecurityAdvisory> heldSecurityAdvisoryByType = new EnumMap<>(SecurityAdvisoryType.class);
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final List<ProtectedStorageEntry> arrivedEntries = new ArrayList<>();
    private boolean started;

    @Inject
    public SecurityAdvisoryService(P2PService p2PService,
                         KeyRing keyRing,
                         SecurityAdvisorySigners securityAdvisorySigners,
                         PersistenceManager<SecurityAdvisoryStore> persistenceManager,
                         Clock clock) {
        this.p2PService = p2PService;
        this.keyRing = keyRing;
        this.securityAdvisorySigners = securityAdvisorySigners;
        this.persistenceManager = persistenceManager;
        this.clock = clock;

        persistenceManager.initialize(securityAdvisoryStore, PersistenceManager.Source.PRIVATE);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // PersistedDataHost
    ///////////////////////////////////////////////////////////////////////////////////////////

    // The signers can have changed with a new version. The age does not matter, as a security advisory applies until a newer one
    // replaces it.
    @Override
    public void readPersisted(Runnable completeHandler) {
        persistenceManager.readPersisted(persisted -> {
                    persisted.getSignedSecurityAdvisories().forEach(this::restore);
                    updateStore();
                    securityAdvisoryStore.getChoices().setAll(persisted.getChoices());
                    completeHandler.run();
                },
                completeHandler);
    }

    private void restore(SignedSecurityAdvisory signedSecurityAdvisory) {
        try {
            SecurityAdvisory securityAdvisory = readSecurityAdvisory(signedSecurityAdvisory);
            SecurityAdvisorySigner signer = verify(signedSecurityAdvisory, securityAdvisory);
            if (isNewerThanHeldSecurityAdvisory(signedSecurityAdvisory, securityAdvisory)) {
                heldSecurityAdvisoryByType.put(securityAdvisory.getType(), new HeldSecurityAdvisory(signedSecurityAdvisory, securityAdvisory, signer));
            }
        } catch (IllegalArgumentException e) {
            log.warn("Discarding a stored Security Advisory: {}", e.getMessage());
        }
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // API
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void onAllServicesInitialized() {
        onEntriesAdded(p2PService.getDataMap().values());
        p2PService.addHashSetChangedListener(new HashMapChangedListener() {
            @Override
            public void onAdded(Collection<ProtectedStorageEntry> protectedStorageEntries) {
                onEntriesArrived(protectedStorageEntries);
            }

            // Any node can remove its own copy of a security advisory, so the security advisory stays
            @Override
            public void onRemoved(Collection<ProtectedStorageEntry> protectedStorageEntries) {
            }
        });
        // A GetDataResponse adds its entries and immediately signals bootstrap completion within the same user-thread
        // task. Flush any arrived security advisories before later BootstrapListeners resume trades or publish offers.
        if (!p2PService.isBootstrapped()) {
            p2PService.addP2PServiceListener(new BootstrapListener() {
                @Override
                public void onDataReceived() {
                    applyArrivedEntries();
                }
            });
        }
        started = true;
    }

    /**
     * @return false while the node holds only the security advisories of its earlier runs, as it has not applied the data which
     * its peers send at the start. A security advisory of a type can have replaced the held one since.
     */
    public boolean hasInitialData() {
        return started && p2PService.isInitialDataReceived();
    }

    public Optional<SecurityAdvisory> getSecurityAdvisory(SecurityAdvisoryType type) {
        return getHeldSecurityAdvisory(type).map(HeldSecurityAdvisory::securityAdvisory);
    }

    /**
     * @return the key which has signed the security advisory of the type
     */
    public Optional<SecurityAdvisorySigner> getSigner(SecurityAdvisoryType type) {
        return getHeldSecurityAdvisory(type).map(HeldSecurityAdvisory::signer);
    }

    // Unlike the date, it tells apart security advisories with the same date
    public Optional<String> getSecurityAdvisoryId(SecurityAdvisoryType type) {
        return getHeldSecurityAdvisory(type).map(heldSecurityAdvisory -> getId(heldSecurityAdvisory.signedSecurityAdvisory()));
    }

    private static String getId(SignedSecurityAdvisory signedSecurityAdvisory) {
        return Hex.encode(Hash.getSha256Hash(signedSecurityAdvisory.getSecurityAdvisoryBytes()));
    }

    // The P2P data can contain the same security advisory with several signatures, each as an entry of its own
    private static String getEntryId(SignedSecurityAdvisory signedSecurityAdvisory) {
        return Hex.encode(Hash.getSha256Hash(signedSecurityAdvisory.encodeCanonical()));
    }

    public void addListener(Listener listener) {
        listeners.add(listener);
    }

    SecurityAdvisoryChoices getChoices() {
        return securityAdvisoryStore.getChoices();
    }

    void requestPersistence() {
        persistenceManager.requestPersistence();
    }

    // Nodes ignore a security advisory which is not newer than the one they hold, also if the clock of its signer was ahead
    public SecurityAdvisory newSecurityAdvisory(SecurityAdvisoryContent content) {
        applyArrivedEntries();
        long heldSecurityAdvisoryDate = getSecurityAdvisory(content.getType()).map(SecurityAdvisory::getDate).orElse(0L);
        return new SecurityAdvisory(Config.baseCurrencyNetwork().name(), Math.max(clock.millis(), heldSecurityAdvisoryDate + 1), content);
    }

    /**
     * @param baseSecurityAdvisoryId the ID of the security advisory of the type which the signer started from, empty if there was none
     * @return how many older security advisories of the type, which this node had published and which the same key has
     * signed, it has removed from its P2P data. It has sent their removal once to its peers and does not learn whether a
     * peer has received it.
     * @throws IllegalArgumentException with a message for the signer if other nodes would not accept the security advisory, if
     *                                  the security advisory of the type has changed since, or if the node cannot publish yet
     */
    public int publish(SignedSecurityAdvisory signedSecurityAdvisory, Optional<String> baseSecurityAdvisoryId) {
        applyArrivedEntries();
        SecurityAdvisory securityAdvisory = readSecurityAdvisory(signedSecurityAdvisory);
        // The security advisory replaces the current one with all its entries, so its signer must have seen the current one
        checkArgument(getSecurityAdvisoryId(securityAdvisory.getType()).equals(baseSecurityAdvisoryId),
                "A new advisory of this type arrived. Review the changes and publish again.");
        SecurityAdvisorySigner signer = verify(signedSecurityAdvisory, securityAdvisory);
        verifyDate(securityAdvisory);
        verifyIsNotOutdated(signedSecurityAdvisory, securityAdvisory);

        SecurityAdvisoryPayload payload = new SecurityAdvisoryPayload(signedSecurityAdvisory, keyRing.getSignatureKeyPair().getPublic());
        checkHasPeerWhichGets(payload);
        try {
            checkArgument(p2PService.addProtectedStorageEntry(payload), "Bisq could not publish the advisory.");
        } catch (NetworkNotReadyException e) {
            throw new IllegalArgumentException(NOT_CONNECTED);
        }
        // A version which does not list the key of the new security advisory refuses it and still needs the older one of a
        // key which it lists. The node does not know the lists of the other versions, so it removes only those of the same key.
        return remove(getMyOlderPayloads(signedSecurityAdvisory, securityAdvisory).stream()
                .filter(older -> securityAdvisorySigners.findSigner(older.getSignedSecurityAdvisory())
                        .filter(signerOfOlder -> signerOfOlder.getId().equals(signer.getId()))
                        .isPresent())
                .toList());
    }

    /**
     * @return the security advisories of the type which this node has published, which its P2P data still contain and
     * which are older than the one that the node holds, the newest one first. The publication of the held one has not
     * removed them if another key has signed them, if another node has published it, or if they have arrived after it.
     * Empty while the P2P data do not contain the held one: the nodes which start later then get the newest one which is
     * left.
     */
    public List<OlderSecurityAdvisory> getMyOlderSecurityAdvisories(SecurityAdvisoryType type) {
        return getMyOlderPayloads(type).stream()
                .map(SecurityAdvisoryPayload::getSignedSecurityAdvisory)
                .map(signedSecurityAdvisory -> new OlderSecurityAdvisory(getEntryId(signedSecurityAdvisory),
                        readSecurityAdvisory(signedSecurityAdvisory).getDate(),
                        securityAdvisorySigners.findSigner(signedSecurityAdvisory)))
                .sorted(Comparator.comparingLong(OlderSecurityAdvisory::date).reversed())
                .toList();
    }

    /**
     * Removes the security advisories of {@link #getMyOlderSecurityAdvisories} from the P2P data of the node and sends their
     * removal once to its peers. The node does not learn whether a peer has received it. The security advisory which the
     * node holds stays: a removal ends no security advisory, and the nodes which start later would miss it.
     *
     * @param baseSecurityAdvisoryId  the ID of the security advisory of the type which the signer has seen, empty if there
     *                                was none
     * @param olderSecurityAdvisories the older ones which the signer has seen
     * @return how many of them the node has removed from its P2P data
     * @throws IllegalArgumentException with a message for the signer if the security advisory of the type or the older
     *                                  ones have changed since, or if the node cannot remove them yet
     */
    public int removeMyOlderSecurityAdvisories(SecurityAdvisoryType type,
                                               Optional<String> baseSecurityAdvisoryId,
                                               List<OlderSecurityAdvisory> olderSecurityAdvisories) {
        applyArrivedEntries();
        List<SecurityAdvisoryPayload> payloads = getMyOlderPayloads(type);
        Set<String> ids = payloads.stream().map(payload -> getEntryId(payload.getSignedSecurityAdvisory())).collect(Collectors.toSet());
        Set<String> seenIds = olderSecurityAdvisories.stream().map(OlderSecurityAdvisory::id).collect(Collectors.toSet());
        // The signer removes what the window lists, so nothing else may have become removable since
        checkArgument(getSecurityAdvisoryId(type).equals(baseSecurityAdvisoryId) && ids.equals(seenIds),
                "The advisories of this type have changed. Check the older advisories again.");
        // The node forgets an entry which it removes, so it could not repeat a removal which has reached no peer
        payloads.stream().findFirst().ifPresent(this::checkHasPeerWhichGets);
        try {
            return remove(payloads);
        } catch (NetworkNotReadyException e) {
            throw new IllegalArgumentException(NOT_CONNECTED);
        }
    }

    // The P2P network refuses a node which is not connected yet
    private void checkHasPeerWhichGets(SecurityAdvisoryPayload payload) {
        checkArgument(!p2PService.isBootstrapped() || hasPeerWhichGets(payload),
                "No connected peer supports Security Advisories. " +
                        "Try again later.");
    }

    // The node sends a security advisory and its removal once, and only to the peers which know security advisories
    private boolean hasPeerWhichGets(SecurityAdvisoryPayload payload) {
        return p2PService.getNetworkNode().getConfirmedConnections().stream()
                .anyMatch(connection -> connection.getCapabilities().containsAll(payload.getRequiredCapabilities()));
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Private
    ///////////////////////////////////////////////////////////////////////////////////////////

    private record HeldSecurityAdvisory(SignedSecurityAdvisory signedSecurityAdvisory, SecurityAdvisory securityAdvisory, SecurityAdvisorySigner signer) {
    }

    private Optional<HeldSecurityAdvisory> getHeldSecurityAdvisory(SecurityAdvisoryType type) {
        return Optional.ofNullable(heldSecurityAdvisoryByType.get(type));
    }

    // A data response adds its entries one by one within one task of the user thread. The node applies the security advisories which
    // arrive within one task together after it.
    private void onEntriesArrived(Collection<ProtectedStorageEntry> entries) {
        boolean applyScheduled = !arrivedEntries.isEmpty();
        entries.stream()
                .filter(entry -> entry.getProtectedStoragePayload() instanceof SecurityAdvisoryPayload)
                .forEach(arrivedEntries::add);
        if (!applyScheduled && !arrivedEntries.isEmpty()) {
            UserThread.execute(this::applyArrivedEntries);
        }
    }

    void applyArrivedEntries() {
        if (arrivedEntries.isEmpty()) {
            return;
        }
        List<ProtectedStorageEntry> entriesToApply = List.copyOf(arrivedEntries);
        arrivedEntries.clear();
        onEntriesAdded(entriesToApply);
    }

    // Newest first, so that the listeners do not get a security advisory which a newer one of the same batch replaces at once.
    // All valid newer security advisories of a batch are held before listeners run, so policy consumers see the combined batch
    // rather than an intermediate state between types. Any node can add security advisories without a valid signature, so each
    // security advisory and its bytes are read once for the sorting. Only the date and the bytes are kept, as the entries of a
    // read security advisory take much more memory.
    private void onEntriesAdded(Collection<ProtectedStorageEntry> entries) {
        List<SecurityAdvisory> changedSecurityAdvisories = new ArrayList<>();
        entries.stream()
                .map(ProtectedStorageEntry::getProtectedStoragePayload)
                .filter(SecurityAdvisoryPayload.class::isInstance)
                .map(payload -> ((SecurityAdvisoryPayload) payload).getSignedSecurityAdvisory())
                .flatMap(signedSecurityAdvisory -> readReceivedSecurityAdvisory(signedSecurityAdvisory).stream())
                .sorted(Comparator.comparingLong(ReceivedSecurityAdvisory::date)
                        .thenComparing(ReceivedSecurityAdvisory::securityAdvisoryBytes, Arrays::compareUnsigned)
                        .reversed())
                .forEach(receivedSecurityAdvisory -> {
                    // As the P2P storage does per listener. It would not deliver the other security advisories again.
                    try {
                        onSecurityAdvisoryReceived(receivedSecurityAdvisory.signedSecurityAdvisory()).ifPresent(changedSecurityAdvisories::add);
                    } catch (RuntimeException e) {
                        log.error("Could not apply a Security Advisory", e);
                    }
                });
        if (changedSecurityAdvisories.isEmpty()) {
            return;
        }
        updateStore();
        persistenceManager.requestPersistence();
        List<SecurityAdvisory> batch = List.copyOf(changedSecurityAdvisories);
        listeners.forEach(listener -> {
            try {
                listener.onSecurityAdvisoriesChanged(batch);
            } catch (RuntimeException e) {
                log.error("Could not apply Security Advisories", e);
            }
        });
    }

    private record ReceivedSecurityAdvisory(SignedSecurityAdvisory signedSecurityAdvisory, long date, byte[] securityAdvisoryBytes) {
    }

    private static Optional<ReceivedSecurityAdvisory> readReceivedSecurityAdvisory(SignedSecurityAdvisory signedSecurityAdvisory) {
        try {
            return Optional.of(new ReceivedSecurityAdvisory(signedSecurityAdvisory,
                    readSecurityAdvisory(signedSecurityAdvisory).getDate(),
                    signedSecurityAdvisory.getSecurityAdvisoryBytes()));
        } catch (IllegalArgumentException e) {
            log.warn("Ignoring a Security Advisory from the network: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<SecurityAdvisory> onSecurityAdvisoryReceived(SignedSecurityAdvisory signedSecurityAdvisory) {
        SecurityAdvisory securityAdvisory = readSecurityAdvisory(signedSecurityAdvisory);
        if (!isNewerThanHeldSecurityAdvisory(signedSecurityAdvisory, securityAdvisory)) {
            return Optional.empty();
        }
        SecurityAdvisorySigner signer;
        try {
            verifyDate(securityAdvisory);
            signer = verify(signedSecurityAdvisory, securityAdvisory);
        } catch (IllegalArgumentException e) {
            log.warn("Ignoring a Security Advisory from the network: {}", e.getMessage());
            return Optional.empty();
        }

        log.info("Received a {} Security Advisory issued on {} and signed with key {}",
                securityAdvisory.getType(), Instant.ofEpochMilli(securityAdvisory.getDate()), signer.getId());
        heldSecurityAdvisoryByType.put(securityAdvisory.getType(), new HeldSecurityAdvisory(signedSecurityAdvisory, securityAdvisory, signer));
        return Optional.of(securityAdvisory);
    }

    private void updateStore() {
        securityAdvisoryStore.setAll(Arrays.stream(SecurityAdvisoryType.values())
                .flatMap(type -> getHeldSecurityAdvisory(type).stream())
                .map(HeldSecurityAdvisory::signedSecurityAdvisory)
                .toList());
    }

    private static SecurityAdvisory readSecurityAdvisory(SignedSecurityAdvisory signedSecurityAdvisory) {
        try {
            return signedSecurityAdvisory.getSecurityAdvisory();
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalArgumentException("Bisq could not read the Security Advisory.", e);
        }
    }

    private SecurityAdvisorySigner verify(SignedSecurityAdvisory signedSecurityAdvisory, SecurityAdvisory securityAdvisory) {
        checkArgument(securityAdvisory.getNetwork().equals(Config.baseCurrencyNetwork().name()),
                "This advisory is for a different network.");
        checkArgument(securityAdvisory.isValid(), "This advisory contains invalid entries.");
        return securityAdvisorySigners.findSigner(signedSecurityAdvisory).orElseThrow(() -> new IllegalArgumentException(
                "The signature is invalid or the key is not authorized for this type of advisory."));
    }

    private void verifyDate(SecurityAdvisory securityAdvisory) {
        long age = clock.millis() - securityAdvisory.getDate();
        checkArgument(age >= -MAX_DATE_DRIFT && age <= SecurityAdvisoryPayload.TTL, "The advisory date is invalid.");
    }

    // Other nodes would ignore it. A node can publish the current security advisory again.
    private void verifyIsNotOutdated(SignedSecurityAdvisory signedSecurityAdvisory, SecurityAdvisory securityAdvisory) {
        HeldSecurityAdvisory heldSecurityAdvisory = heldSecurityAdvisoryByType.get(securityAdvisory.getType());
        checkArgument(isNewerThanHeldSecurityAdvisory(signedSecurityAdvisory, securityAdvisory) ||
                        Arrays.equals(signedSecurityAdvisory.getSecurityAdvisoryBytes(), heldSecurityAdvisory.signedSecurityAdvisory().getSecurityAdvisoryBytes()),
                "A newer advisory of this type already exists. Create a new advisory.");
    }

    // The bytes decide between two security advisories with the same date, so that all nodes choose the same one
    private boolean isNewerThanHeldSecurityAdvisory(SignedSecurityAdvisory signedSecurityAdvisory, SecurityAdvisory securityAdvisory) {
        HeldSecurityAdvisory heldSecurityAdvisory = heldSecurityAdvisoryByType.get(securityAdvisory.getType());
        if (heldSecurityAdvisory == null) {
            return true;
        }
        return isNewer(signedSecurityAdvisory, securityAdvisory, heldSecurityAdvisory.signedSecurityAdvisory(), heldSecurityAdvisory.securityAdvisory());
    }

    private static boolean isNewer(SignedSecurityAdvisory candidate,
                                   SecurityAdvisory candidateSecurityAdvisory,
                                   SignedSecurityAdvisory existing,
                                   SecurityAdvisory existingSecurityAdvisory) {
        if (candidateSecurityAdvisory.getDate() != existingSecurityAdvisory.getDate()) {
            return candidateSecurityAdvisory.getDate() > existingSecurityAdvisory.getDate();
        }
        return Arrays.compareUnsigned(candidate.getSecurityAdvisoryBytes(), existing.getSecurityAdvisoryBytes()) > 0;
    }

    // The held security advisory replaces the older ones only for the nodes which can still get it, so the P2P data must
    // contain it
    private List<SecurityAdvisoryPayload> getMyOlderPayloads(SecurityAdvisoryType type) {
        return getHeldSecurityAdvisory(type)
                .filter(held -> getPayloads().anyMatch(payload -> payload.getSignedSecurityAdvisory().equals(held.signedSecurityAdvisory())))
                .map(held -> getMyOlderPayloads(held.signedSecurityAdvisory(), held.securityAdvisory()))
                .orElse(List.of());
    }

    private Stream<SecurityAdvisoryPayload> getPayloads() {
        return p2PService.getDataMap().values().stream()
                .map(ProtectedStorageEntry::getProtectedStoragePayload)
                .filter(SecurityAdvisoryPayload.class::isInstance)
                .map(SecurityAdvisoryPayload.class::cast);
    }

    // The P2P network lets only the node which has added an entry remove it, whichever key has signed the security advisory, so
    // the entries of this node are the ones with its key. New nodes need only the newest security advisory which they can read.
    // Those of an earlier version cannot read a later schema version, so the security advisories of an earlier one stay, for
    // example the one which stops these nodes.
    private List<SecurityAdvisoryPayload> getMyOlderPayloads(SignedSecurityAdvisory newer, SecurityAdvisory newerSecurityAdvisory) {
        byte[] myPubKeyBytes = Sig.getPublicKeyBytes(keyRing.getSignatureKeyPair().getPublic());
        return getPayloads()
                .filter(payload -> Arrays.equals(payload.getOwnerPubKeyBytes(), myPubKeyBytes))
                .filter(payload -> {
                    try {
                        SecurityAdvisory securityAdvisory = payload.getSignedSecurityAdvisory().getSecurityAdvisory();
                        return securityAdvisory.getType() == newerSecurityAdvisory.getType() &&
                                securityAdvisory.getSchemaVersion() >= newerSecurityAdvisory.getSchemaVersion() &&
                                isNewer(newer, newerSecurityAdvisory, payload.getSignedSecurityAdvisory(), securityAdvisory);
                    } catch (InvalidProtocolBufferException | IllegalArgumentException e) {
                        return false;
                    }
                })
                .toList();
    }

    private int remove(List<SecurityAdvisoryPayload> payloads) {
        int numRemoved = 0;
        for (SecurityAdvisoryPayload payload : payloads) {
            if (p2PService.removeData(payload)) {
                numRemoved++;
            }
        }
        return numRemoved;
    }
}
