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

import bisq.network.p2p.storage.persistence.AppendOnlyDataStoreService;
import bisq.network.p2p.storage.persistence.AppendOnlyDataStoreService.PayloadSource;

import bisq.common.crypto.Sig;
import bisq.common.persistence.PersistenceManager;
import bisq.common.util.Utilities;

import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.Utils;

import com.google.protobuf.ByteString;

import java.security.KeyPair;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static bisq.core.account.sign.SignedWitness.VerificationMethod.ARBITRATOR;
import static bisq.core.account.sign.SignedWitness.VerificationMethod.TRADE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SignedWitnessStorageServiceTest {
    @TempDir
    Path storageDir;

    @SuppressWarnings("unchecked")
    private final PersistenceManager<SignedWitnessStore> persistenceManager = mock(PersistenceManager.class);
    @SuppressWarnings("deprecation")
    private final ArbitratorManager arbitrators = mock(ArbitratorManager.class);
    private final byte[] accountHash = Utils.sha256hash160(new byte[]{1});
    private final KeyPair owner = Sig.generateKeyPair();
    private final ECKey legacySigner = new ECKey();
    private SignedWitnessStorageService service;

    @BeforeEach
    void setUp() {
        when(arbitrators.isLegacyArbitratorPublicKey(Utilities.encodeToHex(legacySigner.getPubKey()))).thenReturn(true);
        service = new SignedWitnessStorageService(storageDir.toFile(), persistenceManager, arbitrators);
    }

    @ParameterizedTest
    @EnumSource(PayloadSource.class)
    void verifiesArbitratorWitnessesBeforeInsertion(PayloadSource source) {
        AppendOnlyDataStoreService stores = new AppendOnlyDataStoreService();
        stores.addService(service);
        stores.readFromResourcesSync("_TEST");

        long cutoff = ArbitratorWitnessVerifier.MAINNET_ARBITRATOR_WITNESS_DATE_LIMIT;
        SignedWitness historical = arbitratorWitness(legacySigner, cutoff - 1);
        protobuf.SignedWitness proto = historical.toProtoSignedWitness();
        SignedWitness malformedKey = SignedWitness.fromProto(proto.toBuilder()
                .setSignerPubKey(ByteString.copyFrom(new byte[33])).build());
        SignedWitness mismatchedSignature = SignedWitness.fromProto(proto.toBuilder()
                .setAccountAgeWitnessHash(ByteString.copyFrom(new byte[20])).build());
        byte[] shortHash = new byte[19];
        SignedWitness signedShortHash = new SignedWitness(ARBITRATOR, shortHash,
                legacySigner.signMessage(Utilities.encodeToHex(shortHash)).getBytes(StandardCharsets.UTF_8),
                legacySigner.getPubKey(), historical.getWitnessOwnerPubKey(), cutoff - 1, 1000);
        SignedWitness malformedSignature = SignedWitness.fromProto(proto.toBuilder().clearSignature().build());
        SignedWitness late = SignedWitness.fromProto(proto.toBuilder().setDate(cutoff).build());
        ECKey otherSigner = new ECKey();
        SignedWitness recent = arbitratorWitness(otherSigner, cutoff);

        assertFalse(stores.put(malformedKey.getHashAsByteArray(), malformedKey, source));
        assertFalse(stores.put(signedShortHash.getHashAsByteArray(), signedShortHash, source));
        assertFalse(stores.put(mismatchedSignature.getHashAsByteArray(), mismatchedSignature, source));
        assertFalse(stores.put(malformedSignature.getHashAsByteArray(), malformedSignature, source));
        assertFalse(stores.put(late.getHashAsByteArray(), late, source));
        assertFalse(stores.put(recent.getHashAsByteArray(), recent, source));
        assertTrue(service.getMap().isEmpty());
        verify(persistenceManager, never()).requestPersistence();

        // A historic mainnet record survives a dev configuration. Only the configured dev key can sign a recent one.
        when(arbitrators.isPublicKeyInList(Utilities.encodeToHex(otherSigner.getPubKey()))).thenReturn(true);
        assertTrue(stores.put(historical.getHashAsByteArray(), historical, source));
        assertTrue(stores.put(recent.getHashAsByteArray(), recent, source));
    }

    // Without dev privilege keys the legacy keys are the accepted arbitrator keys, and the date limit still applies
    @ParameterizedTest
    @EnumSource(PayloadSource.class)
    void appliesTheDateLimitToALegacyKeyInTheAcceptedList(PayloadSource source) {
        when(arbitrators.isPublicKeyInList(Utilities.encodeToHex(legacySigner.getPubKey()))).thenReturn(true);
        AppendOnlyDataStoreService stores = new AppendOnlyDataStoreService();
        stores.addService(service);
        stores.readFromResourcesSync("_TEST");

        long cutoff = ArbitratorWitnessVerifier.MAINNET_ARBITRATOR_WITNESS_DATE_LIMIT;
        SignedWitness late = arbitratorWitness(legacySigner, cutoff);
        SignedWitness historical = arbitratorWitness(legacySigner, cutoff - 1);

        assertFalse(stores.put(late.getHashAsByteArray(), late, source));
        assertTrue(service.getMap().isEmpty());
        assertTrue(stores.put(historical.getHashAsByteArray(), historical, source));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @SuppressWarnings("unchecked")
    void readingTheStoreRemovesMalformedWitnesses(boolean synchronous) throws Exception {
        byte[] key = Sig.getPublicKeyBytes(owner.getPublic());
        SignedWitness valid = new SignedWitness(TRADE, accountHash, Sig.sign(owner.getPrivate(), accountHash), key,
                key, 1, 1000);
        SignedWitness emptyOwner = new SignedWitness(TRADE, accountHash, Sig.sign(owner.getPrivate(), accountHash),
                key, new byte[0], 1, 1000);
        SignedWitness historical = arbitratorWitness(legacySigner, 1);
        SignedWitness invalid = SignedWitness.fromProto(historical.toProtoSignedWitness().toBuilder()
                .setSignerPubKey(ByteString.copyFrom(new byte[33])).build());
        SignedWitnessStore persisted = SignedWitnessStore.fromProto(protobuf.SignedWitnessStore.newBuilder()
                .addItems(valid.toProtoSignedWitness())
                .addItems(emptyOwner.toProtoSignedWitness())
                .addItems(historical.toProtoSignedWitness())
                .addItems(invalid.toProtoSignedWitness()).build());

        if (synchronous) {
            when(persistenceManager.getPersisted(service.getFileName())).thenReturn(persisted);
            service.readFromResourcesSync("_TEST");
        } else {
            doAnswer(invocation -> {
                ((Consumer<SignedWitnessStore>) invocation.getArgument(1)).accept(persisted);
                return null;
            }).when(persistenceManager).readPersisted(anyString(), any(), any());
            AtomicBoolean completed = new AtomicBoolean();
            service.readFromResources("_TEST", () -> {
                assertFalse(service.getMap().containsKey(invalid.getHashAsByteArray()));
                completed.set(true);
            });
            assertTrue(completed.get());
        }

        assertEquals(2, service.getMap().size());
        assertTrue(service.getMap().containsKey(valid.getHashAsByteArray()));
        assertTrue(service.getMap().containsKey(historical.getHashAsByteArray()));
        assertFalse(service.getMap().containsKey(emptyOwner.getHashAsByteArray()));
        assertFalse(service.getMap().containsKey(invalid.getHashAsByteArray()));
        verify(persistenceManager).requestPersistence();
    }

    private SignedWitness arbitratorWitness(ECKey key, long date) {
        byte[] signature = key.signMessage(Utilities.encodeToHex(accountHash)).getBytes(StandardCharsets.UTF_8);
        return new SignedWitness(ARBITRATOR, accountHash, signature, key.getPubKey(),
                Sig.getPublicKeyBytes(owner.getPublic()), date, 1000);
    }
}
