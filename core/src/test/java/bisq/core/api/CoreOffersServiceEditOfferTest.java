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

package bisq.core.api;

import bisq.core.offer.Offer;
import bisq.core.offer.OfferBookService;
import bisq.core.offer.OfferFilterService;
import bisq.core.offer.OfferMaker;
import bisq.core.offer.OfferUtil;
import bisq.core.offer.OpenOffer;
import bisq.core.offer.OpenOfferManager;
import bisq.core.offer.bisq_v1.CreateOfferService;
import bisq.core.offer.bsq_swap.OpenBsqSwapOfferService;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.user.User;

import bisq.common.crypto.Encryption;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.Sig;
import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.handlers.ResultHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static bisq.core.offer.OpenOffer.State.AVAILABLE;
import static bisq.core.offer.OpenOffer.State.DEACTIVATED;
import static bisq.proto.grpc.EditOfferRequest.EditType.ACTIVATION_STATE_ONLY;
import static bisq.proto.grpc.EditOfferRequest.EditType.FIXED_PRICE_AND_ACTIVATION_STATE;
import static bisq.proto.grpc.EditOfferRequest.EditType.FIXED_PRICE_ONLY;
import static com.natpryce.makeiteasy.MakeItEasy.make;
import static com.natpryce.makeiteasy.MakeItEasy.with;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// An edit through the API which enables a deactivated offer is an activation, so it is refused like one. See
// docs/specifications/offer/new-trade-stops.md.
class CoreOffersServiceEditOfferTest {
    private static final PubKeyRing MY_PUB_KEY_RING = new PubKeyRing(Sig.generateKeyPair().getPublic(),
            Encryption.generateKeyPair().getPublic());
    private static final int KEEP_STATE = -1;
    private static final int DISABLE = 0;
    private static final int ENABLE = 1;

    private final OpenOfferManager openOfferManager = mock(OpenOfferManager.class);
    private final List<String> steps = new ArrayList<>();
    private CoreOffersService coreOffersService;
    private Offer editedOffer;

    @BeforeEach
    void setUp() {
        KeyRing keyRing = mock(KeyRing.class);
        when(keyRing.getPubKeyRing()).thenReturn(MY_PUB_KEY_RING);
        editedOffer = make(OfferMaker.btcUsdOffer.but(with(OfferMaker.pubKeyRing, MY_PUB_KEY_RING),
                with(OfferMaker.price, 200000L)));
        OfferUtil offerUtil = mock(OfferUtil.class);
        when(offerUtil.getMergedOfferPayload(any(), any())).thenReturn(editedOffer.getOfferPayload().orElseThrow());
        coreOffersService = new CoreOffersService(new CoreContext(),
                keyRing,
                mock(CoreWalletsService.class),
                mock(CreateOfferService.class),
                mock(OfferBookService.class),
                mock(OfferFilterService.class),
                openOfferManager,
                mock(OpenBsqSwapOfferService.class),
                offerUtil,
                mock(PriceFeedService.class),
                mock(User.class));
    }

    @Test
    void enablingADeactivatedOfferActivatesItAfterTheEdit() {
        openOffer(DEACTIVATED);
        doAnswer(invocation -> {
            steps.add("activate " + price(invocation.getArgument(0)));
            invocation.<ResultHandler>getArgument(1).handleResult();
            return null;
        }).when(openOfferManager).activateOpenOffer(any(), any(), any());

        edit(ENABLE, true);

        assertEquals(List.of("publish 200000 DEACTIVATED", "activate 200000", "result"), steps);
    }

    // For example during a stop of new trades, or while a clone of the offer is available
    @Test
    void aRefusedActivationIsAnErrorAndLeavesTheEditedOfferDeactivated() {
        openOffer(DEACTIVATED);
        doAnswer(invocation -> {
            invocation.<ErrorMessageHandler>getArgument(2).handleErrorMessage("refused");
            return null;
        }).when(openOfferManager).activateOpenOffer(any(), any(), any());

        edit(ENABLE, true);

        assertEquals(List.of("publish 200000 DEACTIVATED", "error refused"), steps);
    }

    @Test
    void anOtherEditActivatesNothing() {
        openOffer(DEACTIVATED);
        edit(KEEP_STATE, false);
        openOffer(DEACTIVATED);
        edit(DISABLE, true);
        openOffer(AVAILABLE);
        edit(KEEP_STATE, false);
        openOffer(AVAILABLE);
        edit(ENABLE, true);
        openOffer(AVAILABLE);
        edit(DISABLE, true);

        assertEquals(List.of("publish 200000 DEACTIVATED", "result",
                "publish 200000 DEACTIVATED", "result",
                "publish 200000 AVAILABLE", "result",
                "publish 200000 AVAILABLE", "result",
                "publish 200000 DEACTIVATED", "result"), steps);
    }

    @Test
    void aRequestWhichOnlyEnablesTheOfferActivatesIt() {
        openOffer(DEACTIVATED);
        doAnswer(invocation -> {
            steps.add("activate");
            return null;
        }).when(openOfferManager).activateOpenOffer(any(), any(), any());

        coreOffersService.editOffer(editedOffer.getId(), "", false, 0, "", ENABLE, ACTIVATION_STATE_ONLY,
                () -> steps.add("result"), errorMessage -> steps.add("error " + errorMessage));

        assertEquals(List.of("publish 200000 DEACTIVATED", "activate"), steps);
    }

    private void edit(int enable, boolean editsState) {
        coreOffersService.editOffer(editedOffer.getId(), "20", false, 0, "", enable,
                editsState ? FIXED_PRICE_AND_ACTIVATION_STATE : FIXED_PRICE_ONLY,
                () -> steps.add("result"), errorMessage -> steps.add("error " + errorMessage));
    }

    // The manager replaces the open offer by a new one for the edited offer
    private void openOffer(OpenOffer.State state) {
        OpenOffer openOffer = new OpenOffer(make(OfferMaker.btcUsdOffer.but(
                with(OfferMaker.pubKeyRing, MY_PUB_KEY_RING))));
        openOffer.setState(state);
        when(openOfferManager.getOpenOfferById(openOffer.getId())).thenReturn(Optional.of(openOffer));
        doAnswer(invocation -> {
            invocation.<ResultHandler>getArgument(1).handleResult();
            return null;
        }).when(openOfferManager).editOpenOfferStart(any(), any(), any());
        doAnswer(invocation -> {
            OpenOffer editedOpenOffer = new OpenOffer(invocation.getArgument(0));
            OpenOffer.State newState = invocation.getArgument(2);
            editedOpenOffer.setState(newState);
            when(openOfferManager.getOpenOfferById(openOffer.getId())).thenReturn(Optional.of(editedOpenOffer));
            steps.add("publish " + price(editedOpenOffer) + " " + newState);
            invocation.<ResultHandler>getArgument(3).handleResult();
            return null;
        }).when(openOfferManager).editOpenOfferPublish(any(), anyLong(), any(), any(), any());
    }

    private static long price(OpenOffer openOffer) {
        return openOffer.getOffer().getOfferPayloadBase().getPrice();
    }
}
