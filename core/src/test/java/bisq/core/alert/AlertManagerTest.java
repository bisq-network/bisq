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

package bisq.core.alert;

import bisq.core.crypto.LowRSigningKey;
import bisq.core.testutil.ManualTimer;
import bisq.core.user.User;

import bisq.network.p2p.P2PService;
import bisq.network.p2p.storage.HashMapChangedListener;
import bisq.network.p2p.storage.P2PDataStorage;
import bisq.network.p2p.storage.payload.ProtectedStorageEntry;

import bisq.common.UserThread;
import bisq.common.app.DevEnv;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.Sig;
import bisq.common.encoding.canonical.CanonicalEncoder;
import bisq.common.util.ExtraDataMapValidator;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;

import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.Utils;

import java.security.KeyPair;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import java.nio.charset.StandardCharsets;

import java.math.BigInteger;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.annotation.Nullable;

import static org.bitcoinj.core.Utils.HEX;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class AlertManagerTest {
    private static final ECKey ALERT_KEY =
            ECKey.fromPrivate(new BigInteger(1, HEX.decode(DevEnv.getDEV_PRIVILEGE_PRIV_KEY())));
    private static final KeyPair OWNER_KEY_PAIR = Sig.generateKeyPair();
    // The key is part of the signed format of the specification, so the tests spell it out
    private static final String SIGNED_DATE_KEY = "alertDate";
    private static final long DAY = TimeUnit.DAYS.toMillis(1);

    private MutableClock clock;
    private P2PService p2PService;
    private AlertManager alertManager;
    private HashMapChangedListener hashMapChangedListener;

    @BeforeEach
    void setUp() {
        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        clock = new MutableClock();
        p2PService = mock(P2PService.class);
        when(p2PService.getDataMap()).thenReturn(Map.of());

        alertManager = new AlertManager(p2PService, mock(KeyRing.class), mock(User.class), clock, false, true);

        ArgumentCaptor<HashMapChangedListener> listenerArgumentCaptor =
                ArgumentCaptor.forClass(HashMapChangedListener.class);
        verify(p2PService).addHashSetChangedListener(listenerArgumentCaptor.capture());
        hashMapChangedListener = listenerArgumentCaptor.getValue();
    }

    @AfterEach
    void tearDown() {
        UserThread.resetForTests();
        ManualTimer.clear();
    }

    @Test
    void onRemovedPrunesTrackedAlerts() {
        Alert alert = signedAlert("alert");
        ProtectedStorageEntry protectedStorageEntry = protectedStorageEntry(alert, 1);

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry));
        assertTrue(alertManager.hasAnyAlert());
        assertSame(alert, alertManager.alertMessageProperty().get());

        hashMapChangedListener.onRemoved(List.of(protectedStorageEntry));

        assertFalse(alertManager.hasAnyAlert());
        assertNull(alertManager.alertMessageProperty().get());
    }

    @Test
    void removeAllAlertsUsesSnapshotWhenRemoveCallbacksPruneTrackedAlerts() {
        Alert firstAlert = signedAlert("first alert");
        Alert secondAlert = signedAlert("second alert");
        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(firstAlert, 1), protectedStorageEntry(secondAlert, 2)));
        doAnswer(invocation -> {
            Alert alert = invocation.getArgument(0);
            hashMapChangedListener.onRemoved(List.of(protectedStorageEntry(alert)));
            return true;
        }).when(p2PService).removeData(any(Alert.class));

        assertTrue(alertManager.removeAllAlerts(DevEnv.getDEV_PRIVILEGE_PRIV_KEY()));

        assertFalse(alertManager.hasAnyAlert());
        verify(p2PService, times(2)).removeData(any(Alert.class));
    }

    @Test
    void onAllServicesInitializedHydratesExistingAlertsFromP2PMap() {
        Alert alert = signedAlert("persisted alert");
        ProtectedStorageEntry protectedStorageEntry = protectedStorageEntry(alert, 1);
        when(p2PService.getDataMap()).thenReturn(Map.of(
                new P2PDataStorage.ByteArray(new byte[]{1}),
                protectedStorageEntry
        ));

        alertManager.onAllServicesInitialized();

        assertTrue(alertManager.hasAnyAlert());
        assertSame(alert, alertManager.alertMessageProperty().get());
    }

    @Test
    void newerSignedDateWinsEvenWhenTheOlderStatementSortsLast() {
        Alert newerAlert = alert("newer alert", clock.millis() - DAY);
        Alert olderAlert = alert("older alert", clock.millis() - 2 * DAY);
        assertTrue(AlertSignature.getMessage(olderAlert).compareTo(AlertSignature.getMessage(newerAlert)) > 0);

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(newerAlert, 2)));
        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(olderAlert, 1)));

        assertSame(newerAlert, alertManager.alertMessageProperty().get());
    }

    @Test
    void onAllServicesInitializedSetsNewestAlertFromUnsortedP2PMap() {
        Alert newerAlert = alert("newer persisted alert", clock.millis() - DAY);
        Alert olderAlert = alert("older persisted alert", clock.millis() - 2 * DAY);
        Map<P2PDataStorage.ByteArray, ProtectedStorageEntry> dataMap = new LinkedHashMap<>();
        dataMap.put(new P2PDataStorage.ByteArray(new byte[]{1}), protectedStorageEntry(newerAlert, 2));
        dataMap.put(new P2PDataStorage.ByteArray(new byte[]{2}), protectedStorageEntry(olderAlert, 1));
        when(p2PService.getDataMap()).thenReturn(dataMap);

        alertManager.onAllServicesInitialized();

        assertSame(newerAlert, alertManager.alertMessageProperty().get());
    }

    @Test
    void removingNewestAlertSetsNextNewestAlert() {
        Alert olderAlert = alert("older alert", clock.millis() - 2 * DAY);
        Alert newerAlert = alert("newer alert", clock.millis() - DAY);
        ProtectedStorageEntry olderEntry = protectedStorageEntry(olderAlert, 1);
        ProtectedStorageEntry newerEntry = protectedStorageEntry(newerAlert, 2);
        hashMapChangedListener.onAdded(List.of(olderEntry, newerEntry));

        hashMapChangedListener.onRemoved(List.of(newerEntry));

        assertSame(olderAlert, alertManager.alertMessageProperty().get());
    }

    @Test
    void removingSeveralAlertsOnlyShowsTheSurvivingAlert() {
        long now = clock.millis();
        Alert surviving = alert("surviving notice", now - 2 * DAY);
        ProtectedStorageEntry older = protectedStorageEntry(alert("older notice", now - DAY));
        ProtectedStorageEntry newest = protectedStorageEntry(alert("newest notice", now));
        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(surviving), older, newest));
        List<Alert> shown = new ArrayList<>();
        alertManager.alertMessageProperty().addListener((observable, previous, alert) -> shown.add(alert));

        hashMapChangedListener.onRemoved(List.of(newest, older));

        assertEquals(List.of(surviving), shown);
    }

    @Test
    void acceptingAnAlertDoesNotMutateItsExtraDataMap() {
        Alert alert = signedAlert("alert");
        Map<String, String> extraDataMap = Map.copyOf(alert.getExtraDataMap());

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(alert, 1)));

        assertEquals(extraDataMap, alert.getExtraDataMap());
    }

    @Test
    void unsignedAlertToStringIsNullSafe() {
        Alert unsignedAlert = new Alert("message", false, false, "");

        assertDoesNotThrow(unsignedAlert::toString);
    }

    @Test
    void malformedAlertDoesNotBreakListener() {
        Alert malformedAlert = new Alert(null, false, false, "");
        ProtectedStorageEntry protectedStorageEntry = protectedStorageEntry(malformedAlert);

        assertDoesNotThrow(() -> hashMapChangedListener.onAdded(List.of(protectedStorageEntry)));
        assertFalse(alertManager.hasAnyAlert());
    }

    // An update alert with an invalid version is ignored, so it can never reach the version comparison at startup
    @ParameterizedTest
    @ValueSource(strings = {"", "1.10", "1.10.10.1", "1.x.10", "a.b.c", "1..10", "v1.10.10", "1.10.10-rc1",
            "+1.10.10", "1.10.-1", "1.10.10.", "99999999999.1.1"})
    void updateAlertWithInvalidVersionIsIgnored(String version) {
        Alert updateAlert = signedAlert("update", true, false, version);

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(updateAlert, 1)));

        assertFalse(alertManager.hasAnyAlert());
        assertNull(alertManager.alertMessageProperty().get());
    }

    @Test
    void preReleaseAlertWithInvalidVersionIsIgnored() {
        Alert preReleaseAlert = signedAlert("pre-release", false, true, "");

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(preReleaseAlert, 1)));

        assertFalse(alertManager.hasAnyAlert());
    }

    @Test
    void updateAlertWithInvalidVersionFromBootstrapDataIsIgnoredAtStartup() {
        Map<P2PDataStorage.ByteArray, ProtectedStorageEntry> dataMap = new LinkedHashMap<>();
        dataMap.put(new P2PDataStorage.ByteArray(new byte[]{1}),
                protectedStorageEntry(signedAlert("update", true, false, ""), 1));
        when(p2PService.getDataMap()).thenReturn(dataMap);

        alertManager.onAllServicesInitialized();

        assertFalse(alertManager.hasAnyAlert());
        assertNull(alertManager.alertMessageProperty().get());
    }

    @Test
    void newerUpdateAlertWithInvalidVersionDoesNotReplaceTheCurrentAlert() {
        Alert currentAlert = signedAlert("current", true, false, "1.10.10");
        Alert invalidAlert = signedAlert("newer", true, false, "1.10");
        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(currentAlert, 1)));

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(invalidAlert, 2)));

        assertSame(currentAlert, alertManager.alertMessageProperty().get());
    }

    // Positive control: a valid version is accepted, and a normal alert needs no version
    @Test
    void updateAlertWithValidVersionAndNormalAlertWithoutVersionAreAccepted() {
        Alert updateAlert = signedAlert("update", true, false, "1.10.10");
        clock.advance(1);
        Alert normalAlert = signedAlert("notice", false, false, "");

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(updateAlert, 1)));
        assertSame(updateAlert, alertManager.alertMessageProperty().get());

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(normalAlert, 2)));
        assertSame(normalAlert, alertManager.alertMessageProperty().get());
    }

    // Positive control: an alert published by the real publishing path is accepted after a network round trip
    @Test
    void publishedAlertIsAcceptedAfterNetworkRoundTrip() throws InvalidProtocolBufferException {
        Alert received = roundTrip(signedAlert("update", true, false, "1.10.10"));

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(received, 1)));

        assertSame(received, alertManager.alertMessageProperty().get());
    }

    private static Stream<Arguments> changedFields() {
        return Stream.of(
                changedField("message", builder -> builder.setMessage("other")),
                changedField("version", builder -> builder.setVersion("99.0.0")),
                changedField("update flag removed", builder -> builder.setIsUpdateInfo(false)),
                changedField("pre-release flag added", builder -> builder.setIsPreReleaseInfo(true)),
                changedField("extra data added", builder -> builder.putExtraData("key", "value")),
                changedField("owner key", builder -> builder.setOwnerPubKeyBytes(
                        ByteString.copyFrom(Sig.getPublicKeyBytes(Sig.generateKeyPair().getPublic())))),
                changedField("message signature re-encoded",
                        builder -> builder.setSignatureAsBase64(reEncoded(builder.getSignatureAsBase64()))),
                changedField("alert signature removed",
                        builder -> builder.removeExtraData(AlertSignature.EXTRA_DATA_KEY)),
                changedField("signed date one millisecond earlier", builder -> builder.putExtraData(SIGNED_DATE_KEY,
                        Long.toString(Long.parseLong(builder.getExtraDataOrThrow(SIGNED_DATE_KEY)) - 1))));
    }

    private static Arguments changedField(String name, UnaryOperator<protobuf.Alert.Builder> change) {
        return Arguments.of(Named.of(name, change));
    }

    // A modified client can change any field of a published alert
    @ParameterizedTest
    @MethodSource("changedFields")
    void publishedAlertWithAChangedFieldIsIgnored(UnaryOperator<protobuf.Alert.Builder> change)
            throws InvalidProtocolBufferException {
        Alert changed = changed(signedAlert("update", true, false, "1.10.10"), change);

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(changed, 1)));

        assertFalse(alertManager.hasAnyAlert());
    }

    @Test
    void normalAlertChangedIntoAnUpdateAlertIsIgnored() throws InvalidProtocolBufferException {
        Alert changed = changed(signedAlert("notice"), builder -> builder.setIsUpdateInfo(true).setVersion("99.0.0"));

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(changed, 1)));

        assertFalse(alertManager.hasAnyAlert());
    }

    @Test
    void alertSignatureOfAnotherAlertIsIgnored() throws InvalidProtocolBufferException {
        Alert otherAlert = signedAlert("update", true, false, "99.0.0");
        Alert changed = changed(signedAlert("update", true, false, "1.10.10"),
                builder -> builder.setVersion("99.0.0")
                        .putExtraData(AlertSignature.EXTRA_DATA_KEY, otherAlert.getAlertSignature()));

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(changed, 1)));

        assertFalse(alertManager.hasAnyAlert());
    }

    @Test
    void alertSignatureByAnotherKeyIsIgnored() throws InvalidProtocolBufferException {
        Alert changed = changed(signedAlert("update", true, false, "1.10.10"), builder -> builder.setVersion("99.0.0"));
        String signatureByAnotherKey = AlertSignature.sign(changed, new ECKey());
        Alert signedByAnotherKey = changed(changed,
                builder -> builder.putExtraData(AlertSignature.EXTRA_DATA_KEY, signatureByAnotherKey));

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(signedByAnotherKey, 1)));

        assertFalse(alertManager.hasAnyAlert());
    }

    @Test
    void changedCopyDoesNotReplaceTheCurrentAlert() throws InvalidProtocolBufferException {
        Alert published = roundTrip(signedAlert("update", true, false, "1.10.10"));
        Alert changed = changed(published, builder -> builder.setVersion("99.0.0"));
        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(published, 1)));

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(changed, 2)));

        assertSame(published, alertManager.alertMessageProperty().get());
    }

    // An alert published by an earlier version carries only the message signature
    @Test
    void alertWithOnlyTheMessageSignatureIsIgnored() {
        Alert alert = new Alert("notice", false, false, "");
        ECKey alertKey = ECKey.fromPrivate(new BigInteger(1, HEX.decode(DevEnv.getDEV_PRIVILEGE_PRIV_KEY())));
        String alertMessageAsHex = Utils.HEX.encode(alert.getMessage().getBytes(StandardCharsets.UTF_8));
        alert.setSigAndPubKey(LowRSigningKey.from(alertKey).signMessage(alertMessageAsHex),
                Sig.generateKeyPair().getPublic());

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(alert, 1)));

        assertFalse(alertManager.hasAnyAlert());
    }

    // Nodes of earlier versions verify the message signature and keep the extra data
    @Test
    void publishedAlertPassesTheMessageSignatureCheckOfEarlierVersions() throws InvalidProtocolBufferException {
        Alert received = roundTrip(signedAlert("update", true, false, "1.10.10"));

        String alertMessageAsHex = Utils.HEX.encode(received.getMessage().getBytes(StandardCharsets.UTF_8));
        assertDoesNotThrow(() -> ECKey.fromPublicOnly(HEX.decode(DevEnv.getDEV_PRIVILEGE_PUB_KEY()))
                .verifyMessage(alertMessageAsHex, received.getSignatureAsBase64()));
        assertEquals(received.getExtraDataMap(),
                ExtraDataMapValidator.getValidatedExtraDataMap(received.getExtraDataMap()));
        assertEquals(Map.of(AlertSignature.EXTRA_DATA_KEY, received.getAlertSignature(),
                        SIGNED_DATE_KEY, Long.toString(clock.millis())),
                received.getExtraDataMap());
        // Nodes before the canonical encoding hash the protobuf bytes, also of an extra data map with two entries
        assertArrayEquals(received.toProtoMessage().toByteArray(), received.encodeCanonical(CanonicalEncoder.DEFAULT));
    }

    @Test
    void developersAlertCarriesTheAlertSignature() {
        User user = mock(User.class);
        Alert alert = new Alert("notice", false, false, "");

        assertTrue(publisher(user).addAlertMessageIfKeyIsValid(alert, DevEnv.getDEV_PRIVILEGE_PRIV_KEY()));

        verify(user).setDevelopersAlert(alert);
        assertTrue(AlertSignature.verify(alert, DevEnv.getDEV_PRIVILEGE_PUB_KEY()));
    }

    @Test
    void developersAlertCarriesTheDateOfPublishing() {
        Alert alert = new Alert("notice", false, false, "");

        assertTrue(publisher(mock(User.class)).addAlertMessageIfKeyIsValid(alert, DevEnv.getDEV_PRIVILEGE_PRIV_KEY()));

        assertEquals(OptionalLong.of(clock.millis()), alert.getSignedDate());
        assertEquals(Long.toString(clock.millis()), alert.getExtraDataMap().get(SIGNED_DATE_KEY));
        assertTrue(AlertSignature.verify(alert, DevEnv.getDEV_PRIVILEGE_PUB_KEY()));
    }

    // Publishing alert B removed alert A. A peer that recorded A sends it again, with the creation date of the
    // storage entry set to now, which no signature covers.
    @Test
    void replacedAlertSentAgainWithANewEntryDateDoesNotReplaceTheNewestAlert() {
        long now = clock.millis();
        Alert replacedAlert = updateAlert("1.10.13", now - 12 * DAY);
        Alert newestAlert = updateAlert("1.10.14", now - 11 * DAY);
        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(newestAlert, now - 11 * DAY)));

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(replacedAlert, now)));

        assertSame(newestAlert, alertManager.alertMessageProperty().get());
    }

    @Test
    void startupShowsTheNewestAlertAlsoIfAReplacedAlertHasANewerEntryDate() {
        long now = clock.millis();
        Alert replacedAlert = updateAlert("1.10.13", now - 12 * DAY);
        Alert newestAlert = updateAlert("1.10.14", now - 11 * DAY);
        Map<P2PDataStorage.ByteArray, ProtectedStorageEntry> dataMap = new LinkedHashMap<>();
        dataMap.put(new P2PDataStorage.ByteArray(new byte[]{1}), protectedStorageEntry(newestAlert, now - 11 * DAY));
        dataMap.put(new P2PDataStorage.ByteArray(new byte[]{2}), protectedStorageEntry(replacedAlert, now));
        when(p2PService.getDataMap()).thenReturn(dataMap);

        alertManager.onAllServicesInitialized();

        assertSame(newestAlert, alertManager.alertMessageProperty().get());
    }

    // The lifetime of an alert counts from its signed date, not from the creation date of the storage entry
    @Test
    void alertIsShownUntilNinetyDaysAfterItsSignedDate() {
        Alert alert = alert("last day", clock.millis() - Alert.TTL);

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(alert, clock.millis())));

        assertSame(alert, alertManager.alertMessageProperty().get());
    }

    // An alert expired in the P2P network. A peer sends it again with a new entry date, which the P2P network accepts,
    // as the sequence number of the expired entry is the same.
    @Test
    void alertSentAgainAfterItsLifetimeIsIgnored() {
        Alert expiredAlert = alert("expired", clock.millis() - Alert.TTL - 1);

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(expiredAlert, clock.millis())));

        assertFalse(alertManager.hasAnyAlert());
        assertNull(alertManager.alertMessageProperty().get());
    }

    // A peer can keep an alert in the P2P network after its lifetime by sending it again with a new entry date
    @Test
    void removingTheShownAlertDoesNotShowAnAlertWhoseLifetimeEnded() {
        Alert olderAlert = alert("older alert", clock.millis() - 80 * DAY);
        Alert newerAlert = alert("newer alert", clock.millis() - 70 * DAY);
        ProtectedStorageEntry newerEntry = protectedStorageEntry(newerAlert, clock.millis() - 70 * DAY);
        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(olderAlert, clock.millis()), newerEntry));
        clock.advance(15 * DAY);

        hashMapChangedListener.onRemoved(List.of(newerEntry));

        assertNull(alertManager.alertMessageProperty().get());
    }

    // A peer sends the alert again shortly before the end of its signed lifetime with a new entry date, so the P2P
    // store keeps it for another 90 days
    @Test
    void alertAcceptedShortlyBeforeTheEndOfItsLifetimeIsNotShownAfterThatEnd() {
        long hour = TimeUnit.HOURS.toMillis(1);
        Alert alert = alert("notice", clock.millis() - Alert.TTL + hour);
        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(alert, clock.millis())));
        assertSame(alert, alertManager.alertMessageProperty().get());

        clock.advance(hour + 1);
        ManualTimer.firePendingTimers();

        assertNull(alertManager.alertMessageProperty().get());
        assertEquals(Duration.ofMillis(hour + 1), ManualTimer.latest().getDelay());
    }

    // A timer can fire before the clock of the node reaches the end of the lifetime
    @Test
    void endOfLifetimeTimerWhichFiresEarlyKeepsTheAlertAndWaitsAgain() {
        long hour = TimeUnit.HOURS.toMillis(1);
        Alert alert = alert("notice", clock.millis() - Alert.TTL + hour);
        List<Alert> shown = new ArrayList<>();
        alertManager.alertMessageProperty().addListener((observable, previous, current) -> shown.add(current));
        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(alert, clock.millis())));
        ManualTimer endOfLifetime = ManualTimer.latest();

        clock.advance(hour);
        endOfLifetime.fire();

        assertSame(alert, alertManager.alertMessageProperty().get());
        assertEquals(List.of(alert), shown);
        assertEquals(Duration.ofMillis(1), ManualTimer.latest().getDelay());
    }

    // Time passes while the node accepts the alert and its listeners run. The delay of the timer is still positive, which
    // the JavaFX timer of the desktop requires.
    @Test
    void alertAcceptedInTheLastMillisecondOfItsLifetimeEndsAfterAPositiveDelay() {
        ProtectedStorageEntry entry = protectedStorageEntry(alert("last millisecond", clock.millis() - Alert.TTL));
        clock.advanceOnEachRead(2);

        hashMapChangedListener.onAdded(List.of(entry));

        assertSame(entry.getProtectedStoragePayload(), alertManager.alertMessageProperty().get());
        assertTrue(ManualTimer.latest().getDelay().isPositive(), ManualTimer.latest().getDelay().toString());
        ManualTimer.firePendingTimers();
        assertNull(alertManager.alertMessageProperty().get());
    }

    private static Stream<Arguments> alertsWithTheSameSignedDate() {
        return Stream.of(
                Arguments.of(Named.of("in the order of the signed statements", false)),
                Arguments.of(Named.of("in the reverse order", true)));
    }

    // Only the holder of the alert key can sign two alerts with the same date, but the shown alert must not depend on
    // the order in which a node receives them
    @ParameterizedTest
    @MethodSource("alertsWithTheSameSignedDate")
    void alertsWithTheSameSignedDateAreOrderedByTheirSignedStatement(boolean reversed) {
        long signedDate = clock.millis() - DAY;
        List<Alert> alerts = alertsInOrderOfTheirSignedStatement(signedDate);

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(alerts.get(reversed ? 1 : 0))));
        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(alerts.get(reversed ? 0 : 1))));

        assertSame(alerts.get(1), alertManager.alertMessageProperty().get());
    }

    @ParameterizedTest
    @MethodSource("alertsWithTheSameSignedDate")
    void removingTheShownAlertChoosesAmongAlertsWithTheSameSignedDateByTheirSignedStatement(boolean reversed) {
        long signedDate = clock.millis() - 2 * DAY;
        List<Alert> alerts = alertsInOrderOfTheirSignedStatement(signedDate);
        ProtectedStorageEntry newerEntry = protectedStorageEntry(alert("newer", clock.millis() - DAY));
        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(alerts.get(reversed ? 1 : 0)),
                protectedStorageEntry(alerts.get(reversed ? 0 : 1)),
                newerEntry));

        hashMapChangedListener.onRemoved(List.of(newerEntry));

        assertSame(alerts.get(1), alertManager.alertMessageProperty().get());
    }

    private static List<Alert> alertsInOrderOfTheirSignedStatement(long signedDate) {
        Alert first = alert("first", signedDate);
        Alert second = alert("second", signedDate);
        return AlertSignature.getMessage(first).compareTo(AlertSignature.getMessage(second)) < 0 ?
                List.of(first, second) :
                List.of(second, first);
    }

    // The clocks of the publishing node and of the receiving node may differ by 2 hours, as for filters
    @Test
    void alertDatedUpToTwoHoursAheadIsAccepted() {
        Alert alert = alert("notice", clock.millis() + TimeUnit.HOURS.toMillis(2));

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(alert, clock.millis())));

        assertSame(alert, alertManager.alertMessageProperty().get());
    }

    @Test
    void alertDatedMoreThanTwoHoursAheadIsIgnored() {
        Alert alert = alert("notice", clock.millis() + TimeUnit.HOURS.toMillis(2) + 1);

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(alert, clock.millis())));

        assertFalse(alertManager.hasAnyAlert());
        assertNull(alertManager.alertMessageProperty().get());
    }

    @Test
    void currentDateWithNineteenDigitsIsAccepted() {
        String paddedDate = "000000" + clock.millis();
        Alert alert = alertWithSignedDate("notice", false, "", paddedDate);

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(alert)));

        assertSame(alert, alertManager.alertMessageProperty().get());
    }

    @Test
    void maximumSignedDateRoundTripsAndKeepsItsFullLifetime() throws InvalidProtocolBufferException {
        clock.advance(Long.MAX_VALUE - clock.millis());
        Alert alert = roundTrip(signedAlert("notice"));

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(alert)));

        assertEquals(OptionalLong.of(Long.MAX_VALUE), alert.getSignedDate());
        assertSame(alert, alertManager.alertMessageProperty().get());
        assertEquals(Duration.ofMillis(Alert.TTL + 1), ManualTimer.latest().getDelay());
    }

    @Test
    void maximumSignedDateIsTooFarAheadOfAClockBeforeTheEpoch() {
        clock.advance(-1 - clock.millis());
        Alert alert = alert("notice", Long.MAX_VALUE);

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(alert)));

        assertFalse(alertManager.hasAnyAlert());
        assertNull(alertManager.alertMessageProperty().get());
    }

    private static Stream<Arguments> invalidSignedDates() {
        return Stream.of(
                invalidSignedDate("missing", date -> null),
                invalidSignedDate("empty", date -> ""),
                invalidSignedDate("plus sign", date -> "+" + date),
                invalidSignedDate("leading space", date -> " " + date),
                invalidSignedDate("trailing space", date -> date + " "),
                invalidSignedDate("fraction", date -> date + ".0"),
                invalidSignedDate("hexadecimal", date -> Long.toHexString(Long.parseLong(date))),
                invalidSignedDate("20 digits", date -> "0000000" + date),
                invalidSignedDate("greater than Long.MAX_VALUE", date -> "9223372036854775808"),
                invalidSignedDate("digits of another script", AlertManagerTest::arabicIndicDigits));
    }

    private static Arguments invalidSignedDate(String name, UnaryOperator<String> signedDate) {
        return Arguments.of(Named.of(name, signedDate));
    }

    @ParameterizedTest
    @MethodSource("invalidSignedDates")
    void alertWithoutAValidSignedDateIsIgnored(UnaryOperator<String> signedDate) {
        Alert alert = alertWithSignedDate("notice", false, "", signedDate.apply(Long.toString(clock.millis())));

        hashMapChangedListener.onAdded(List.of(protectedStorageEntry(alert, clock.millis())));

        assertFalse(alertManager.hasAnyAlert());
        assertNull(alertManager.alertMessageProperty().get());
    }

    private Alert signedAlert(String message) {
        return signedAlert(message, false, false, "");
    }

    // Signs the alert with the publishing path of AlertManager, as the developers do with the alert key
    private Alert signedAlert(String message, boolean isUpdateInfo, boolean isPreReleaseInfo, String version) {
        Alert alert = new Alert(message, isUpdateInfo, isPreReleaseInfo, version);
        assertTrue(publisher(mock(User.class)).addAlertMessageIfKeyIsValid(alert, DevEnv.getDEV_PRIVILEGE_PRIV_KEY()));
        return alert;
    }

    private AlertManager publisher(User user) {
        KeyRing keyRing = mock(KeyRing.class);
        when(keyRing.getSignatureKeyPair()).thenReturn(Sig.generateKeyPair());
        return new AlertManager(mock(P2PService.class), keyRing, user, clock, false, true);
    }

    private static Alert alert(String message, long signedDate) {
        return alertWithSignedDate(message, false, "", Long.toString(signedDate));
    }

    private static Alert updateAlert(String version, long signedDate) {
        return alertWithSignedDate("Bisq v" + version + " is available.", true, version, Long.toString(signedDate));
    }

    // Signs the alert in the order of the publishing path of AlertManager, with the given value of the signed date,
    // or without a signed date if it is null
    private static Alert alertWithSignedDate(String message,
                                             boolean isUpdateInfo,
                                             String version,
                                             @Nullable String signedDate) {
        TreeMap<String, String> extraDataMap = new TreeMap<>();
        if (signedDate != null) {
            extraDataMap.put(SIGNED_DATE_KEY, signedDate);
        }
        Alert alert = new Alert(message, isUpdateInfo, false, version, extraDataMap);
        String alertMessageAsHex = Utils.HEX.encode(message.getBytes(StandardCharsets.UTF_8));
        alert.setSigAndPubKey(LowRSigningKey.from(ALERT_KEY).signMessage(alertMessageAsHex), OWNER_KEY_PAIR.getPublic());
        alert.setAlertSignature(AlertSignature.sign(alert, ALERT_KEY));
        return alert;
    }

    // Long.parseLong also accepts the decimal digits of other scripts
    private static String arabicIndicDigits(String digits) {
        return digits.chars()
                .map(digit -> digit - '0' + '\u0660')
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                .toString();
    }

    private static Alert roundTrip(Alert alert) throws InvalidProtocolBufferException {
        byte[] bytes = alert.toProtoMessage().toByteArray();
        return Alert.fromProto(protobuf.StoragePayload.parseFrom(bytes).getAlert());
    }

    // The header byte of a Bitcoin message signature also encodes the key format; the other variant still verifies
    private static String reEncoded(String signatureAsBase64) {
        byte[] signature = Base64.getDecoder().decode(signatureAsBase64);
        signature[0] = (byte) (signature[0] >= 31 ? signature[0] - 4 : signature[0] + 4);
        return Base64.getEncoder().encodeToString(signature);
    }

    private static Alert changed(Alert alert, UnaryOperator<protobuf.Alert.Builder> change)
            throws InvalidProtocolBufferException {
        protobuf.Alert.Builder builder = alert.toProtoMessage().getAlert().toBuilder();
        byte[] bytes = protobuf.StoragePayload.newBuilder().setAlert(change.apply(builder)).build().toByteArray();
        return Alert.fromProto(protobuf.StoragePayload.parseFrom(bytes).getAlert());
    }

    private ProtectedStorageEntry protectedStorageEntry(Alert alert) {
        return protectedStorageEntry(alert, 0);
    }

    private ProtectedStorageEntry protectedStorageEntry(Alert alert, long creationTimeStamp) {
        ProtectedStorageEntry protectedStorageEntry = mock(ProtectedStorageEntry.class);
        when(protectedStorageEntry.getProtectedStoragePayload()).thenReturn(alert);
        when(protectedStorageEntry.getCreationTimeStamp()).thenReturn(creationTimeStamp);
        return protectedStorageEntry;
    }

    private static final class MutableClock extends Clock {
        private long millis = 1_800_000_000_000L;
        private long millisPerRead;

        void advance(long millis) {
            this.millis += millis;
        }

        // Lets time pass between the reads of the clock
        void advanceOnEachRead(long millisPerRead) {
            this.millisPerRead = millisPerRead;
        }

        @Override
        public long millis() {
            long result = millis;
            millis += millisPerRead;
            return result;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
