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

import com.google.protobuf.ByteString;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import static bisq.network.p2p.network.OnionAddressAuthentication.Result.CLOCK_SKEW;
import static bisq.network.p2p.network.OnionAddressAuthentication.Result.INVALID;
import static bisq.network.p2p.network.OnionAddressAuthentication.Result.VERIFIED;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OnionAddressAuthenticationTest {
    private static final Instant NOW = Instant.parse("2027-03-01T00:00:00Z");
    private final OnionServiceKey senderKey = OnionServiceKeyStorage.generate(new SecureRandom());
    private final OnionServiceKey receiverKey = OnionServiceKeyStorage.generate(new SecureRandom());
    private final NodeAddress sender = new NodeAddress(senderKey.getOnionAddress(), 9999);
    private final NodeAddress receiver = new NodeAddress(receiverKey.getOnionAddress(), 9998);

    private OnionAddressAuthentication node(NodeAddress address, Instant instant) {
        return new OnionAddressAuthentication(address, address.equals(sender) ? senderKey : receiverKey,
                Clock.fixed(instant, ZoneOffset.UTC));
    }

    @Test
    void bindsBothAddressesAndNetworkToTheWireSignature() {
        var dialer = node(sender, NOW);
        var listener = node(receiver, NOW);
        var proof = dialer.sign(receiver);
        String nonce = Base64.getEncoder().encodeToString(proof.getNonce().toByteArray());
        String text = "bisq1-onion-address-proof-v1|" + Version.getP2PMessageVersion() + "|" +
                sender.getFullAddress() + "|" + receiver.getFullAddress() + "|" + NOW.toEpochMilli() + "|" + nonce;
        assertTrue(OnionSignature.verify(sender, text.getBytes(StandardCharsets.UTF_8), proof.getSignature().toByteArray()));
        assertEquals(INVALID, dialer.verify(sender, proof));
        assertEquals(INVALID, listener.verify(receiver, proof));
        assertEquals(INVALID, listener.verify(sender, proof.toBuilder().setTimestamp(proof.getTimestamp() + 1).build()));
        assertEquals(INVALID, listener.verify(sender, proof.toBuilder().clearNonce().build()));
        assertEquals(VERIFIED, listener.verify(sender, proof));
        assertEquals(VERIFIED, listener.verify(sender, dialer.sign(receiver)));
    }

    @Test
    void acceptsFreshProofOnceAcrossConcurrentSocketsAndStartsWithAnEmptyCacheOnRestart() {
        var proof = node(sender, NOW).sign(receiver);
        var listener = node(receiver, NOW);
        long accepted = IntStream.range(0, 16).parallel().filter(i -> listener.verify(sender, proof) == VERIFIED).count();
        assertEquals(1, accepted);
        assertEquals(VERIFIED, node(receiver, NOW).verify(sender, proof));
    }

    @Test
    void freshnessIncludesBothBoundaryMilliseconds() {
        var dialer = node(sender, NOW);
        long tolerance = Duration.ofHours(4).toMillis();
        for (long delta : new long[] {-tolerance - 1, -tolerance, tolerance, tolerance + 1}) {
            var listener = node(receiver, NOW.plusMillis(delta));
            assertEquals(Math.abs(delta) <= tolerance ? VERIFIED : CLOCK_SKEW, listener.verify(sender, dialer.sign(receiver)));
        }
        var listener = node(receiver, NOW);
        for (long extreme : new long[] {Long.MIN_VALUE, Long.MAX_VALUE}) {
            var proof = node(sender, Instant.ofEpochMilli(extreme)).sign(receiver);
            assertEquals(CLOCK_SKEW, listener.verify(sender, proof));
        }
    }

    @Test
    void activationUsesTheReceiversUtcClock() {
        Instant activation = Instant.parse("2027-03-01T00:00:00Z");
        assertFalse(node(receiver, activation.minusMillis(1)).isRequired());
        assertTrue(node(receiver, activation).isRequired());
    }

    @Test
    void duplicateStaysInvalidAfterClockRollbackAndAfterAValidSkewedClaim() {
        long now = NOW.toEpochMilli();
        long earlier = now - Duration.ofHours(5).toMillis();
        AtomicLong currentTime = new AtomicLong(now);
        Clock clock = mock(Clock.class);
        when(clock.millis()).thenAnswer(invocation -> currentTime.get());
        var listener = new OnionAddressAuthentication(receiver, receiverKey, clock);
        var dialer = node(sender, NOW);
        var first = dialer.sign(receiver);
        assertEquals(VERIFIED, listener.verify(sender, first));
        currentTime.set(earlier);
        // Cached replays are rejected even when the current clock would classify the signature as skewed.
        assertEquals(INVALID, listener.verify(sender, first));
        var second = dialer.sign(receiver);
        assertEquals(CLOCK_SKEW, listener.verify(sender, second));
        currentTime.set(now);
        assertEquals(INVALID, listener.verify(sender, second));

        var unsignedDateChange = dialer.sign(receiver).toBuilder().setTimestamp(earlier).build();
        assertEquals(INVALID, listener.verify(sender, unsignedDateChange));
    }

    @Test
    void fullCacheAllowsANewProofAndEvictsTheOldest() {
        var store = new OnionProofReplayStore(2);
        var first = ByteString.copyFromUtf8("first");
        var second = ByteString.copyFromUtf8("second");
        var third = ByteString.copyFromUtf8("third");
        assertTrue(store.consume(first));
        assertTrue(store.consume(second));
        assertFalse(store.consume(first));
        assertTrue(store.consume(third));
        assertFalse(store.consume(second));
        assertTrue(store.consume(first));
    }
}
