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
import bisq.core.offer.availability.messages.OfferAvailabilityResponse;
import bisq.core.testutil.ManualTimer;

import bisq.network.p2p.DecryptedDirectMessageListener;
import bisq.network.p2p.DecryptedMessageWithPubKey;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.network.NetworkNode;

import bisq.common.FrameRateTimer;
import bisq.common.UserThread;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.Sig;
import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.handlers.ResultHandler;

import java.security.PublicKey;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// A check ends with the answer of the maker or with its timeout. The protocol then stops listening for answers by
// itself, without relying on a cancel of the offer.
class OfferAvailabilityProtocolCleanupTest {
    private final NodeAddress makerAddress = new NodeAddress("maker.onion:9999");
    private final PublicKey makerSignatureKey = Sig.generateKeyPair().getPublic();
    private final ResultHandler resultHandler = mock(ResultHandler.class);
    private final ErrorMessageHandler errorMessageHandler = mock(ErrorMessageHandler.class);
    private P2PService p2PService;
    private OfferAvailabilityModel model;
    private OfferAvailabilityProtocol protocol;
    private DecryptedDirectMessageListener listener;

    @BeforeEach
    void setUp() {
        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn("offerId");
        when(offer.getPubKeyRing()).thenReturn(new PubKeyRing(makerSignatureKey, Sig.generateKeyPair().getPublic()));
        NetworkNode networkNode = mock(NetworkNode.class);
        when(networkNode.getNodeAddress()).thenReturn(new NodeAddress("taker.onion:9999"));
        p2PService = mock(P2PService.class);
        when(p2PService.getNetworkNode()).thenReturn(networkNode);
        model = mock(OfferAvailabilityModel.class);
        when(model.getOffer()).thenReturn(offer);
        when(model.getP2PService()).thenReturn(p2PService);
        when(model.getPeerNodeAddress()).thenReturn(makerAddress);
        when(model.getDelayedPayoutTxReceiverService()).thenReturn(mock(DelayedPayoutTxReceiverService.class));

        protocol = new OfferAvailabilityProtocol(model, resultHandler, errorMessageHandler);
        protocol.sendOfferAvailabilityRequest();
        ArgumentCaptor<DecryptedDirectMessageListener> captor =
                ArgumentCaptor.forClass(DecryptedDirectMessageListener.class);
        verify(p2PService).addDecryptedDirectMessageListener(captor.capture());
        listener = captor.getValue();
        // The check waits for the answer of the maker
        verify(p2PService, never()).removeDecryptedDirectMessageListener(listener);
    }

    @AfterEach
    void tearDown() {
        protocol.cancel();
        ManualTimer.clear();
        UserThread.setTimerClass(FrameRateTimer.class);
    }

    @Test
    void anAnswerThatTheOfferIsAvailableEndsTheCheck() {
        OfferAvailabilityResponse response = new OfferAvailabilityResponse("offerId", AvailabilityResult.AVAILABLE,
                null, new NodeAddress("mediator.onion:9999"), null);
        when(model.getMessage()).thenReturn(response);

        listener.onDirectMessage(new DecryptedMessageWithPubKey(response, makerSignatureKey), makerAddress);
        ManualTimer.firePendingTimers();

        verify(resultHandler).handleResult();
        verify(errorMessageHandler, never()).handleErrorMessage(anyString());
        verify(p2PService).removeDecryptedDirectMessageListener(listener);
    }

    @Test
    void theTimeoutEndsTheListening() {
        ManualTimer.firePendingTimers();

        verify(errorMessageHandler).handleErrorMessage(anyString());
        verify(resultHandler, never()).handleResult();
        verify(p2PService).removeDecryptedDirectMessageListener(listener);
    }
}
