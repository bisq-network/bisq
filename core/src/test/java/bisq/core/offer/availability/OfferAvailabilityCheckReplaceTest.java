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
package bisq.core.offer.availability;

import bisq.core.dao.burningman.DelayedPayoutTxReceiverService;
import bisq.core.offer.Offer;
import bisq.core.offer.bisq_v1.OfferPayload;

import bisq.network.p2p.DecryptedDirectMessageListener;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.network.NetworkNode;

import bisq.common.crypto.PubKeyRing;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OfferAvailabilityCheckReplaceTest {
    private P2PService p2PService;
    private Offer offer;
    private OfferAvailabilityModel model;

    @BeforeEach
    void setUp() {
        OfferPayload payload = mock(OfferPayload.class);
        when(payload.getId()).thenReturn("offerId");
        when(payload.getPubKeyRing()).thenReturn(mock(PubKeyRing.class));
        offer = new Offer(payload);
        p2PService = mock(P2PService.class);
        when(p2PService.getNetworkNode()).thenReturn(mock(NetworkNode.class));
        model = mock(OfferAvailabilityModel.class);
        when(model.getOffer()).thenReturn(offer);
        when(model.getP2PService()).thenReturn(p2PService);
        when(model.getPubKeyRing()).thenReturn(mock(PubKeyRing.class));
        when(model.getPeerNodeAddress()).thenReturn(new NodeAddress("maker.onion:9999"));
        when(model.getDelayedPayoutTxReceiverService()).thenReturn(mock(DelayedPayoutTxReceiverService.class));
    }

    // Stops the timeout of the request
    @AfterEach
    void tearDown() {
        offer.cancelAvailabilityRequest();
    }

    // A check which another check replaces gets no answer any more. Its listener and its timeout must not stay.
    @Test
    void aNewCheckEndsTheCheckOnItsWay() {
        offer.checkOfferAvailability(model, () -> {
        }, errorMessage -> {
        });
        ArgumentCaptor<DecryptedDirectMessageListener> listeners =
                ArgumentCaptor.forClass(DecryptedDirectMessageListener.class);
        verify(p2PService).addDecryptedDirectMessageListener(listeners.capture());
        DecryptedDirectMessageListener firstListener = listeners.getValue();
        // The first check is still waiting for the maker
        verify(p2PService, never()).removeDecryptedDirectMessageListener(firstListener);

        offer.checkOfferAvailability(model, () -> {
        }, errorMessage -> {
        });

        verify(p2PService, times(2)).addDecryptedDirectMessageListener(listeners.capture());
        List<DecryptedDirectMessageListener> added = listeners.getAllValues();
        DecryptedDirectMessageListener secondListener = added.get(added.size() - 1);
        verify(p2PService).removeDecryptedDirectMessageListener(firstListener);
        verify(p2PService, never()).removeDecryptedDirectMessageListener(secondListener);
        assertEquals(Offer.State.UNKNOWN, offer.getState());
    }
}
