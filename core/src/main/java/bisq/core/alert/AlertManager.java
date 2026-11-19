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
import bisq.core.user.User;

import bisq.network.p2p.P2PService;
import bisq.network.p2p.storage.HashMapChangedListener;
import bisq.network.p2p.storage.payload.ProtectedStorageEntry;
import bisq.network.p2p.storage.payload.ProtectedStoragePayload;

import bisq.common.Timer;
import bisq.common.UserThread;
import bisq.common.app.DevEnv;
import bisq.common.config.Config;
import bisq.common.crypto.KeyRing;

import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.Utils;

import javax.inject.Inject;
import javax.inject.Named;


import javafx.beans.property.ObjectProperty;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.SimpleObjectProperty;

import java.time.Clock;

import java.nio.charset.StandardCharsets;

import java.math.BigInteger;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.Nullable;

import static org.bitcoinj.core.Utils.HEX;

public class AlertManager {
    private static final Logger log = LoggerFactory.getLogger(AlertManager.class);
    // The clocks of the publishing node and of the receiving node may differ, as for filters
    private static final long MAX_ALERT_DATE_DRIFT = TimeUnit.HOURS.toMillis(2);
    private static final Comparator<Map.Entry<Alert, Long>> BY_SIGNED_DATE_THEN_STATEMENT =
            Map.Entry.<Alert, Long>comparingByValue()
                    .thenComparing(entry -> AlertSignature.getMessage(entry.getKey()));

    private final P2PService p2PService;
    private final KeyRing keyRing;
    private final User user;
    private final Clock clock;
    private final ObjectProperty<Alert> alertMessageProperty = new SimpleObjectProperty<>();
    private final Map<Alert, Long> signedDatesByAlert = new HashMap<>();
    private final boolean ignoreDevMsg;
    @Nullable
    private Timer endOfLifetimeTimer;

    // Pub key for developer global alert message
    private final String pubKeyAsHex;
    private ECKey alertSigningKey;


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor, Initialization

    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    public AlertManager(P2PService p2PService,
                        KeyRing keyRing,
                        User user,
                        Clock clock,
                        @Named(Config.IGNORE_DEV_MSG) boolean ignoreDevMsg,
                        @Named(Config.USE_DEV_PRIVILEGE_KEYS) boolean useDevPrivilegeKeys) {
        this.p2PService = p2PService;
        this.keyRing = keyRing;
        this.user = user;
        this.clock = clock;

        if (!ignoreDevMsg) {
            p2PService.addHashSetChangedListener(new HashMapChangedListener() {
                @Override
                public void onAdded(Collection<ProtectedStorageEntry> protectedStorageEntries) {
                    protectedStorageEntries.forEach(protectedStorageEntry -> {
                        ProtectedStoragePayload protectedStoragePayload = protectedStorageEntry.getProtectedStoragePayload();
                        if (protectedStoragePayload instanceof Alert alert) {
                            onAlertAdded(protectedStorageEntry);
                        }
                    });
                }

                @Override
                public void onRemoved(Collection<ProtectedStorageEntry> protectedStorageEntries) {
                    onAlertsRemoved(protectedStorageEntries);
                }
            });
        }
        this.ignoreDevMsg = ignoreDevMsg;
        pubKeyAsHex = useDevPrivilegeKeys ?
                DevEnv.getDEV_PRIVILEGE_PUB_KEY() :
                "036d8a1dfcb406886037d2381da006358722823e1940acc2598c844bbc0fd1026f";
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // API

    ///////////////////////////////////////////////////////////////////////////////////////////

    public ReadOnlyObjectProperty<Alert> alertMessageProperty() {
        return alertMessageProperty;
    }

    public void onAllServicesInitialized() {
        if (ignoreDevMsg) {
            return;
        }


        p2PService.getDataMap().values().stream()
                .filter(entry -> entry.getProtectedStoragePayload() instanceof Alert)
                .forEach(this::onAlertAdded);
    }

    public boolean addAlertMessageIfKeyIsValid(Alert alert, String privKeyString) {
        // if there is a previous message we remove that first
        if (user.getDevelopersAlert() != null)
            removeDeveloperAlert(privKeyString);

        boolean isKeyValid = isKeyValid(privKeyString);
        if (isKeyValid) {
            signAndAddSignatureToAlertMessage(alert);
            user.setDevelopersAlert(alert);
            boolean result = p2PService.addProtectedStorageEntry(alert);
            if (result) {
                log.trace("Add alertMessage to network was successful. AlertMessage={}", alert);
            }

        }
        return isKeyValid;
    }

    public boolean hasDevelopersAlert() {
        return user.getDevelopersAlert() != null;
    }

    public boolean hasAnyAlert() {
        return !signedDatesByAlert.isEmpty() || hasDevelopersAlert();
    }

    public boolean removeDeveloperAlert(String privKeyString) {
        if (!isKeyValid(privKeyString)) {
            return false;
        }

        Alert developersAlert = user.getDevelopersAlert();
        if (developersAlert != null) {
            user.setDevelopersAlert(null);
            removeAlert(developersAlert);
            return true;
        }

        return false;
    }

    public boolean removeAllAlerts(String privKeyString) {
        if (!isKeyValid(privKeyString)) {
            return false;
        }

        Set<Alert> alertsToRemove = new HashSet<>(signedDatesByAlert.keySet());
        Alert developersAlert = user.getDevelopersAlert();
        if (developersAlert != null) {
            user.setDevelopersAlert(null);
            alertsToRemove.add(developersAlert);
        }
        alertsToRemove.forEach(this::removeAlert);
        return true;
    }

    private void removeAlert(Alert alert) {
        if (alert != null) {
            if (p2PService.removeData(alert)) {
                log.info("Remove alert from network was successful. Alert={}", alert);
            } else {
                log.warn("Removing alert failed. alert={}", alert);
            }
        }
    }

    // The checks apply to showing an alert. Compatibility with v1.10.11 and earlier: an alert that fails them stays in
    // the P2P store and is relayed, so that nodes of these releases, which check only the message signature, still
    // receive it. Once these releases are not supported, the P2P store can refuse such an alert.
    private void onAlertAdded(ProtectedStorageEntry protectedStorageEntry) {
        ProtectedStoragePayload protectedStoragePayload = protectedStorageEntry.getProtectedStoragePayload();
        if (protectedStoragePayload instanceof Alert alert) {
            if (verifySignature(alert)) {
                if (!alert.hasValidVersion()) {
                    log.warn("Ignoring a software update alert with an invalid version. alert={}", alert);
                    return;
                }
                // The peer that delivers the storage entry sets its creation date. So only the signed date decides
                // which alert is the newest and how long it is shown.
                OptionalLong signedDate = alert.getSignedDate();
                if (signedDate.isEmpty()) {
                    log.warn("Ignoring an alert without a valid signed date. alert={}", alert);
                    return;
                }
                long now = clock.millis();
                if (!isWithinSignedLifetime(signedDate.getAsLong(), now)) {
                    log.warn("Ignoring an alert outside of its signed lifetime. alert={}", alert);
                    return;
                }
                log.info("Alert added: {}", alert);
                signedDatesByAlert.put(alert, signedDate.getAsLong());
                setNewestAlertMessage(now);
            } else {
                log.warn("Signature verification failed at adding alert {}", alert);
            }
        }
    }

    private void onAlertsRemoved(Collection<ProtectedStorageEntry> entries) {
        for (ProtectedStorageEntry entry : entries) {
            if (entry.getProtectedStoragePayload() instanceof Alert alert) {
                if (verifySignature(alert)) {
                    log.info("Alert removed: {}", alert);
                    signedDatesByAlert.remove(alert);
                } else {
                    log.warn("Signature verification failed at removing alert {}", alert);
                }
            }
        }
        Alert shown = alertMessageProperty.get();
        if (shown != null && !signedDatesByAlert.containsKey(shown)) {
            setNewestAlertMessage(clock.millis());
        }
    }

    // The one place that chooses the shown alert, for an added alert, a removed alert and the end of a lifetime alike
    private void setNewestAlertMessage(long now) {
        signedDatesByAlert.entrySet().stream()
                .filter(entry -> isWithinSignedLifetime(entry.getValue(), now))
                .max(BY_SIGNED_DATE_THEN_STATEMENT)
                .ifPresentOrElse(
                        entry -> setAlertMessage(entry.getKey(), entry.getValue(), now),
                        () -> setAlertMessage(null, 0, now));
    }

    // The end of the lifetime is counted from the same time as the check that the alert is within it, so the delay is
    // at least 1 ms. The timer is set before the listeners of the property run.
    private void setAlertMessage(@Nullable Alert alert, long signedDate, long now) {
        if (endOfLifetimeTimer != null) {
            endOfLifetimeTimer.stop();
            endOfLifetimeTimer = null;
        }
        if (alert != null) {
            // A peer can send the alert again shortly before the end of its lifetime with a new entry date, which keeps
            // it in the P2P store for another TTL. So the shown alert is chosen again when its lifetime ends.
            long untilEndOfLifetime = Alert.TTL - (now - signedDate) + 1;
            endOfLifetimeTimer = UserThread.runAfter(() -> setNewestAlertMessage(clock.millis()), untilEndOfLifetime,
                    TimeUnit.MILLISECONDS);
        }
        alertMessageProperty.set(alert);
    }

    // From MAX_ALERT_DATE_DRIFT before the signed date until Alert.TTL after it. A storage entry expires after
    // Alert.TTL as well, but counted from its creation date.
    private static boolean isWithinSignedLifetime(long signedDate, long now) {
        return now >= signedDate - MAX_ALERT_DATE_DRIFT && now - signedDate <= Alert.TTL;
    }

    private boolean isKeyValid(String privKeyString) {
        try {
            alertSigningKey = ECKey.fromPrivate(new BigInteger(1, HEX.decode(privKeyString)));
            return pubKeyAsHex.equals(Utils.HEX.encode(alertSigningKey.getPubKey()));
        } catch (Throwable t) {
            return false;
        }
    }

    private void signAndAddSignatureToAlertMessage(Alert alert) {
        // Set before the alert signature, which covers it
        alert.setSignedDate(clock.millis());
        // Compatibility with v1.10.11 and earlier: these nodes accept an alert by the message signature only. Once they
        // are not supported, it can be left out, but Alert.fromProto and the canonical encoding of Alert must then
        // accept an alert without it.
        String alertMessageAsHex = Utils.HEX.encode(alert.getMessage().getBytes(StandardCharsets.UTF_8));
        String signatureAsBase64 = LowRSigningKey.from(alertSigningKey).signMessage(alertMessageAsHex);
        alert.setSigAndPubKey(signatureAsBase64, keyRing.getSignatureKeyPair().getPublic());
        alert.setAlertSignature(AlertSignature.sign(alert, alertSigningKey));
    }

    private boolean verifySignature(Alert alert) {
        return AlertSignature.verify(alert, pubKeyAsHex);
    }
}
