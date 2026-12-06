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

import bisq.network.p2p.NodeAddress;
import bisq.network.tor.onionservice.OnionServiceKey;

import bisq.common.app.Version;
import bisq.common.util.DateUtil;

import com.google.common.util.concurrent.RateLimiter;
import com.google.protobuf.ByteString;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

import lombok.extern.slf4j.Slf4j;

@Slf4j
final class OnionAddressAuthentication {
    static final Instant ACTIVATION = Instant.parse("2027-01-07T00:00:00Z");
    static final long TOLERANCE_MS = Duration.ofHours(4).toMillis();
    static final int NONCE_BYTES = 16;

    private static final RateLimiter CLOCK_SKEW_WARNINGS = RateLimiter.create(1.0 / 60);

    enum Result {
        VERIFIED, CLOCK_SKEW, INVALID
    }

    private final NodeAddress local;
    private final OnionSignature signer;
    private final OnionProofReplayStore replayStore = new OnionProofReplayStore(65_536);
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    OnionAddressAuthentication(NodeAddress local, OnionServiceKey key) {
        this(local, key, Clock.systemUTC());
    }

    OnionAddressAuthentication(NodeAddress local, OnionServiceKey key, Clock clock) {
        if (!key.getOnionAddress().equals(local.getHostName())) {
            throw new IllegalArgumentException("Local address must belong to the onion signing key");
        }
        this.local = local;
        signer = new OnionSignature(key);
        this.clock = clock;
    }

    boolean isRequired() {
        return !clock.instant().isBefore(ACTIVATION);
    }

    protobuf.OnionAddressProof sign(NodeAddress recipient) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        long timestamp = clock.millis();
        byte[] signature = signer.sign(payload(local, recipient, timestamp, nonce));
        return protobuf.OnionAddressProof.newBuilder()
                .setTimestamp(timestamp)
                .setNonce(ByteString.copyFrom(nonce))
                .setSignature(ByteString.copyFrom(signature))
                .build();
    }

    Result verify(NodeAddress sender, protobuf.OnionAddressProof proof) {
        long timestamp = proof.getTimestamp();
        if (sender.getHostName().length() != 62 || proof.getNonce().size() != NONCE_BYTES ||
                proof.getSignature().size() != 64) {
            return Result.INVALID;
        }

        byte[] payload = payload(sender, local, timestamp, proof.getNonce().toByteArray());
        if (!OnionSignature.verify(sender, payload, proof.getSignature().toByteArray()) ||
                !replayStore.consume(proof.getNonce())) {
            return Result.INVALID;
        }

        long now = clock.millis();
        if (!DateUtil.isWithinTolerance(timestamp, now, TOLERANCE_MS)) {
            if (CLOCK_SKEW_WARNINGS.tryAcquire()) {
                log.warn("Signed onion address proof from {} is outside the four-hour tolerance. " +
                        "Signed at {}, local time {}. Check the system clock.", sender,
                        Instant.ofEpochMilli(timestamp), Instant.ofEpochMilli(now));
            }
            return Result.CLOCK_SKEW;
        }
        return Result.VERIFIED;
    }

    private static byte[] payload(NodeAddress sender, NodeAddress recipient, long timestamp, byte[] nonce) {
        String text = "bisq1-onion-address-proof-v1|" + Version.getP2PMessageVersion() + "|" +
                sender.getFullAddress() + "|" + recipient.getFullAddress() + "|" + timestamp + "|" +
                Base64.getEncoder().encodeToString(nonce);
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
