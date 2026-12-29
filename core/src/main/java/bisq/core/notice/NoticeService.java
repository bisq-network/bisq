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

import bisq.network.p2p.BootstrapListener;
import bisq.network.p2p.NetworkNotReadyException;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.storage.HashMapChangedListener;
import bisq.network.p2p.storage.payload.ProtectedStorageEntry;

import bisq.common.UserThread;
import bisq.common.config.Config;
import bisq.common.crypto.Hash;
import bisq.common.crypto.KeyRing;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import lombok.extern.slf4j.Slf4j;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * Receives, checks, stores and publishes notices. The node holds the newest valid notice of each type. Only a newer
 * notice of the same type ends it: a notice which leaves the P2P network stays, as any node which holds it could
 * remove its own copy, and an older notice cannot come back.
 */
@Slf4j
@Singleton
public class NoticeService implements PersistedDataHost {
    // The clocks of the signers and of this node may differ
    private static final long MAX_DATE_DRIFT = TimeUnit.HOURS.toMillis(2);

    public interface Listener {
        void onNoticesChanged(List<Notice> notices);
    }

    private final P2PService p2PService;
    private final KeyRing keyRing;
    private final NoticeSigners noticeSigners;
    private final PersistenceManager<NoticeStore> persistenceManager;
    private final Clock clock;
    private final NoticeStore noticeStore = new NoticeStore();
    private final Map<NoticeType, HeldNotice> heldNoticeByType = new EnumMap<>(NoticeType.class);
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final List<ProtectedStorageEntry> arrivedEntries = new ArrayList<>();

    @Inject
    public NoticeService(P2PService p2PService,
                         KeyRing keyRing,
                         NoticeSigners noticeSigners,
                         PersistenceManager<NoticeStore> persistenceManager,
                         Clock clock) {
        this.p2PService = p2PService;
        this.keyRing = keyRing;
        this.noticeSigners = noticeSigners;
        this.persistenceManager = persistenceManager;
        this.clock = clock;

        persistenceManager.initialize(noticeStore, PersistenceManager.Source.PRIVATE);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // PersistedDataHost
    ///////////////////////////////////////////////////////////////////////////////////////////

    // The signers can have changed with a new version. The age does not matter, as a notice applies until a newer one
    // replaces it.
    @Override
    public void readPersisted(Runnable completeHandler) {
        persistenceManager.readPersisted(persisted -> {
                    persisted.getSignedNotices().forEach(this::restore);
                    updateStore();
                    noticeStore.getChoices().setAll(persisted.getChoices());
                    completeHandler.run();
                },
                completeHandler);
    }

    private void restore(SignedNotice signedNotice) {
        try {
            Notice notice = readNotice(signedNotice);
            NoticeSigner signer = verify(signedNotice, notice);
            if (isNewerThanHeldNotice(signedNotice, notice)) {
                heldNoticeByType.put(notice.getType(), new HeldNotice(signedNotice, notice, signer));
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

            // Any node can remove its own copy of a notice, so the notice stays
            @Override
            public void onRemoved(Collection<ProtectedStorageEntry> protectedStorageEntries) {
            }
        });
        // A GetDataResponse adds its entries and immediately signals bootstrap completion within the same user-thread
        // task. Flush any arrived notices before later BootstrapListeners resume trades or publish offers.
        if (!p2PService.isBootstrapped()) {
            p2PService.addP2PServiceListener(new BootstrapListener() {
                @Override
                public void onDataReceived() {
                    applyArrivedEntries();
                }
            });
        }
    }

    public Optional<Notice> getNotice(NoticeType type) {
        return getHeldNotice(type).map(HeldNotice::notice);
    }

    /**
     * @return the key which has signed the notice of the type
     */
    public Optional<NoticeSigner> getSigner(NoticeType type) {
        return getHeldNotice(type).map(HeldNotice::signer);
    }

    // Unlike the date, it tells apart notices with the same date
    public Optional<String> getNoticeId(NoticeType type) {
        return getHeldNotice(type)
                .map(heldNotice -> Hex.encode(Hash.getSha256Hash(heldNotice.signedNotice().getNoticeBytes())));
    }

    public void addListener(Listener listener) {
        listeners.add(listener);
    }

    NoticeChoices getChoices() {
        return noticeStore.getChoices();
    }

    void requestPersistence() {
        persistenceManager.requestPersistence();
    }

    // Nodes ignore a notice which is not newer than the one they hold, also if the clock of its signer was ahead
    public Notice newNotice(NoticeContent content) {
        applyArrivedEntries();
        long heldNoticeDate = getNotice(content.getType()).map(Notice::getDate).orElse(0L);
        return new Notice(Config.baseCurrencyNetwork().name(), Math.max(clock.millis(), heldNoticeDate + 1), content);
    }

    /**
     * @param baseNoticeId the ID of the notice of the type which the signer started from, empty if there was none
     * @throws IllegalArgumentException with a message for the signer if other nodes would not accept the notice, if
     *                                  the notice of the type has changed since, or if the node cannot publish yet
     */
    public void publish(SignedNotice signedNotice, Optional<String> baseNoticeId) {
        applyArrivedEntries();
        Notice notice = readNotice(signedNotice);
        // The notice replaces the current one with all its entries, so its signer must have seen the current one
        checkArgument(getNoticeId(notice.getType()).equals(baseNoticeId),
                "A new advisory of this type arrived. Review the changes and publish again.");
        verify(signedNotice, notice);
        verifyDate(notice);
        verifyIsNotOutdated(signedNotice, notice);

        NoticePayload payload = new NoticePayload(signedNotice, keyRing.getSignatureKeyPair().getPublic());
        // A node which is not connected yet is refused below
        checkArgument(!p2PService.isBootstrapped() || hasPeerWhichGets(payload),
                "No connected peer supports Security Advisories. " +
                        "Try again later.");
        try {
            checkArgument(p2PService.addProtectedStorageEntry(payload), "Bisq could not publish the advisory.");
        } catch (NetworkNotReadyException e) {
            throw new IllegalArgumentException("Wait for Bisq to connect to the P2P network and try again.");
        }
        removeMyOlderNotices(payload, notice);
    }

    // The node sends a notice once, and only to the peers which know notices
    private boolean hasPeerWhichGets(NoticePayload payload) {
        return p2PService.getNetworkNode().getConfirmedConnections().stream()
                .anyMatch(connection -> connection.getCapabilities().containsAll(payload.getRequiredCapabilities()));
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Private
    ///////////////////////////////////////////////////////////////////////////////////////////

    private record HeldNotice(SignedNotice signedNotice, Notice notice, NoticeSigner signer) {
    }

    private Optional<HeldNotice> getHeldNotice(NoticeType type) {
        return Optional.ofNullable(heldNoticeByType.get(type));
    }

    // A data response adds its entries one by one within one task of the user thread. The node applies the notices which
    // arrive within one task together after it.
    private void onEntriesArrived(Collection<ProtectedStorageEntry> entries) {
        boolean applyScheduled = !arrivedEntries.isEmpty();
        entries.stream()
                .filter(entry -> entry.getProtectedStoragePayload() instanceof NoticePayload)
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

    // Newest first, so that the listeners do not get a notice which a newer one of the same batch replaces at once.
    // All valid newer notices of a batch are held before listeners run, so policy consumers see the combined batch
    // rather than an intermediate state between types. Any node can add notices without a valid signature, so each
    // notice and its bytes are read once for the sorting. Only the date and the bytes are kept, as the entries of a
    // read notice take much more memory.
    private void onEntriesAdded(Collection<ProtectedStorageEntry> entries) {
        List<Notice> changedNotices = new ArrayList<>();
        entries.stream()
                .map(ProtectedStorageEntry::getProtectedStoragePayload)
                .filter(NoticePayload.class::isInstance)
                .map(payload -> ((NoticePayload) payload).getSignedNotice())
                .flatMap(signedNotice -> readReceivedNotice(signedNotice).stream())
                .sorted(Comparator.comparingLong(ReceivedNotice::date)
                        .thenComparing(ReceivedNotice::noticeBytes, Arrays::compareUnsigned)
                        .reversed())
                .forEach(receivedNotice -> {
                    // As the P2P storage does per listener. It would not deliver the other notices again.
                    try {
                        onNoticeReceived(receivedNotice.signedNotice()).ifPresent(changedNotices::add);
                    } catch (RuntimeException e) {
                        log.error("Could not apply a Security Advisory", e);
                    }
                });
        if (changedNotices.isEmpty()) {
            return;
        }
        updateStore();
        persistenceManager.requestPersistence();
        List<Notice> batch = List.copyOf(changedNotices);
        listeners.forEach(listener -> {
            try {
                listener.onNoticesChanged(batch);
            } catch (RuntimeException e) {
                log.error("Could not apply Security Advisories", e);
            }
        });
    }

    private record ReceivedNotice(SignedNotice signedNotice, long date, byte[] noticeBytes) {
    }

    private static Optional<ReceivedNotice> readReceivedNotice(SignedNotice signedNotice) {
        try {
            return Optional.of(new ReceivedNotice(signedNotice,
                    readNotice(signedNotice).getDate(),
                    signedNotice.getNoticeBytes()));
        } catch (IllegalArgumentException e) {
            log.warn("Ignoring a Security Advisory from the network: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<Notice> onNoticeReceived(SignedNotice signedNotice) {
        Notice notice = readNotice(signedNotice);
        if (!isNewerThanHeldNotice(signedNotice, notice)) {
            return Optional.empty();
        }
        NoticeSigner signer;
        try {
            verifyDate(notice);
            signer = verify(signedNotice, notice);
        } catch (IllegalArgumentException e) {
            log.warn("Ignoring a Security Advisory from the network: {}", e.getMessage());
            return Optional.empty();
        }

        log.info("Received a {} Security Advisory issued on {} and signed with key {}",
                notice.getType(), Instant.ofEpochMilli(notice.getDate()), signer.getId());
        heldNoticeByType.put(notice.getType(), new HeldNotice(signedNotice, notice, signer));
        return Optional.of(notice);
    }

    private void updateStore() {
        noticeStore.setAll(Arrays.stream(NoticeType.values())
                .flatMap(type -> getHeldNotice(type).stream())
                .map(HeldNotice::signedNotice)
                .toList());
    }

    private static Notice readNotice(SignedNotice signedNotice) {
        try {
            return signedNotice.getNotice();
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalArgumentException("Bisq could not read the Security Advisory.", e);
        }
    }

    private NoticeSigner verify(SignedNotice signedNotice, Notice notice) {
        checkArgument(notice.getNetwork().equals(Config.baseCurrencyNetwork().name()),
                "This advisory is for a different network.");
        checkArgument(notice.isValid(), "This advisory contains invalid entries.");
        return noticeSigners.findSigner(signedNotice).orElseThrow(() -> new IllegalArgumentException(
                "The signature is invalid or the key is not authorized for this type of advisory."));
    }

    private void verifyDate(Notice notice) {
        long age = clock.millis() - notice.getDate();
        checkArgument(age >= -MAX_DATE_DRIFT && age <= NoticePayload.TTL, "The advisory date is invalid.");
    }

    // Other nodes would ignore it. A node can publish the current notice again.
    private void verifyIsNotOutdated(SignedNotice signedNotice, Notice notice) {
        HeldNotice heldNotice = heldNoticeByType.get(notice.getType());
        checkArgument(isNewerThanHeldNotice(signedNotice, notice) ||
                        Arrays.equals(signedNotice.getNoticeBytes(), heldNotice.signedNotice().getNoticeBytes()),
                "A newer advisory of this type already exists. Create a new advisory.");
    }

    // The bytes decide between two notices with the same date, so that all nodes choose the same one
    private boolean isNewerThanHeldNotice(SignedNotice signedNotice, Notice notice) {
        HeldNotice heldNotice = heldNoticeByType.get(notice.getType());
        if (heldNotice == null) {
            return true;
        }
        return isNewer(signedNotice, notice, heldNotice.signedNotice(), heldNotice.notice());
    }

    private static boolean isNewer(SignedNotice candidate,
                                   Notice candidateNotice,
                                   SignedNotice existing,
                                   Notice existingNotice) {
        if (candidateNotice.getDate() != existingNotice.getDate()) {
            return candidateNotice.getDate() > existingNotice.getDate();
        }
        return Arrays.compareUnsigned(candidate.getNoticeBytes(), existing.getNoticeBytes()) > 0;
    }

    // New nodes need only the newest notice which they can read. Those of an earlier version cannot read a later schema
    // version, so the notices of an earlier one stay, for example the one which stops these nodes.
    private void removeMyOlderNotices(NoticePayload newPayload, Notice newNotice) {
        p2PService.getDataMap().values().stream()
                .map(ProtectedStorageEntry::getProtectedStoragePayload)
                .filter(NoticePayload.class::isInstance)
                .map(NoticePayload.class::cast)
                .filter(payload -> Arrays.equals(payload.getOwnerPubKeyBytes(), newPayload.getOwnerPubKeyBytes()))
                .filter(payload -> {
                    try {
                        Notice notice = payload.getSignedNotice().getNotice();
                        return notice.getType() == newNotice.getType() &&
                                notice.getSchemaVersion() >= newNotice.getSchemaVersion() &&
                                isNewer(newPayload.getSignedNotice(), newNotice, payload.getSignedNotice(), notice);
                    } catch (InvalidProtocolBufferException | IllegalArgumentException e) {
                        return false;
                    }
                })
                .toList()
                .forEach(p2PService::removeData);
    }
}
