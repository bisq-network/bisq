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

import bisq.core.api.exception.CannotTakeOfferException;
import bisq.core.api.exception.NotFoundException;
import bisq.core.monetary.Price;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferBookService;
import bisq.core.offer.OfferDirection;
import bisq.core.offer.OfferFilterService;
import bisq.core.offer.OfferUtil;
import bisq.core.offer.OpenOffer;
import bisq.core.offer.OpenOfferManager;
import bisq.core.offer.bisq_v1.CreateOfferService;
import bisq.core.offer.bsq_swap.OpenBsqSwapOfferService;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.user.User;

import bisq.common.crypto.KeyRing;

import javafx.collections.FXCollections;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The API presents and takes only the offers which pass the admission rule of the offer book of the desktop, see
// docs/specifications/offer/offer-book-admission.md
class CoreOffersServiceOfferBookTest {
    private static final String OFFER_ID = "offerId";

    private CoreOffersService coreOffersService;
    private OfferBookService offerBookService;
    private OfferFilterService offerFilterService;
    private OpenOfferManager openOfferManager;
    private KeyRing keyRing;

    @BeforeEach
    void setUp() {
        offerBookService = mock(OfferBookService.class);
        offerFilterService = mock(OfferFilterService.class);
        openOfferManager = mock(OpenOfferManager.class);
        keyRing = mock(KeyRing.class);
        when(offerFilterService.canTakeOffer(any(), anyBoolean())).thenReturn(OfferFilterService.Result.VALID);
        coreOffersService = new CoreOffersService(new CoreContext(),
                keyRing,
                mock(CoreWalletsService.class),
                mock(CreateOfferService.class),
                offerBookService,
                offerFilterService,
                openOfferManager,
                mock(OpenBsqSwapOfferService.class),
                mock(OfferUtil.class),
                mock(PriceFeedService.class),
                mock(User.class));
    }

    @Test
    void offerListsHoldOnlyAdmittedOffers() {
        Offer admitted = fiatOffer(OFFER_ID, true);
        Offer notAdmitted = fiatOffer("notAdmitted", false);
        Offer admittedAltcoinOffer = altcoinOffer("altcoin", true);
        Offer notAdmittedAltcoinOffer = altcoinOffer("notAdmittedAltcoin", false);
        Offer admittedSwapOffer = swapOffer("swap", true);
        Offer notAdmittedSwapOffer = swapOffer("notAdmittedSwap", false);
        when(offerBookService.getOffers()).thenReturn(List.of(admitted, notAdmitted,
                admittedAltcoinOffer, notAdmittedAltcoinOffer,
                admittedSwapOffer, notAdmittedSwapOffer));

        assertEquals(List.of(admitted), coreOffersService.getOffers("BUY", "EUR"));
        assertEquals(List.of(admittedAltcoinOffer), coreOffersService.getOffers("BUY", "XMR"));
        assertEquals(List.of(admittedSwapOffer), coreOffersService.getBsqSwapOffers("BUY"));
    }

    @Test
    void anOfferWhichIsNotAdmittedIsNotFound() {
        Offer notAdmitted = fiatOffer(OFFER_ID, false);
        Offer notAdmittedSwapOffer = swapOffer("swap", false);
        when(offerBookService.getOffers()).thenReturn(List.of(notAdmitted, notAdmittedSwapOffer));

        NotFoundException exception = assertThrows(NotFoundException.class,
                () -> coreOffersService.getOffer(OFFER_ID));
        assertEquals("offer with id 'offerId' not found", exception.getMessage());
        assertEquals(Optional.empty(), coreOffersService.findAvailableOffer(OFFER_ID));
        assertThrows(NotFoundException.class, () -> coreOffersService.getBsqSwapOffer("swap"));
    }

    // An offer which the offer book does not hold cannot stand in for an admitted offer with the same ID, and it
    // cannot block it with a refusal either
    @Test
    void anOfferWhichIsNotAdmittedDoesNotHideAnAdmittedOfferWithTheSameId() {
        Offer notAdmitted = fiatOffer(OFFER_ID, false);
        when(offerFilterService.canTakeOffer(notAdmitted, false))
                .thenReturn(OfferFilterService.Result.IS_NODE_ADDRESS_BANNED);
        Offer admitted = fiatOffer(OFFER_ID, true);
        when(offerBookService.getOffers()).thenReturn(List.of(notAdmitted, admitted));

        assertSame(admitted, coreOffersService.getOffer(OFFER_ID));
    }

    @Test
    void anOfferWhichIsNotAdmittedDoesNotHideAnAdmittedSwapOfferWithTheSameId() {
        Offer notAdmittedOfAnotherType = fiatOffer(OFFER_ID, false);
        Offer notAdmitted = swapOffer(OFFER_ID, false);
        when(offerFilterService.canTakeOffer(notAdmitted, false))
                .thenReturn(OfferFilterService.Result.IS_NODE_ADDRESS_BANNED);
        Offer admitted = swapOffer(OFFER_ID, true);
        when(offerBookService.getOffers()).thenReturn(List.of(notAdmittedOfAnotherType, notAdmitted, admitted));

        assertSame(admitted, coreOffersService.getBsqSwapOffer(OFFER_ID));
    }

    // The user is told that the offer is their own, whether the offer book holds it or not
    @Test
    void myOwnOfferIsRefusedAsMyOwn() {
        Offer myOffer = fiatOffer(OFFER_ID, false);
        when(myOffer.isMyOffer(keyRing)).thenReturn(true);
        when(offerBookService.getOffers()).thenReturn(List.of(myOffer));

        assertThrows(CannotTakeOfferException.class, () -> coreOffersService.getOffer(OFFER_ID));
    }

    // The user manages their offers with getoffer, so the lookup of an offer of the user also returns an offer
    // which is deactivated and which the offer book does not hold
    @Test
    void theLookupOfAnOfferOfTheUserReturnsADeactivatedOffer() {
        Offer myOffer = fiatOffer(OFFER_ID, false);
        when(myOffer.isMyOffer(keyRing)).thenReturn(true);
        OpenOffer myOpenOffer = new OpenOffer(myOffer);
        myOpenOffer.setState(OpenOffer.State.DEACTIVATED);
        when(openOfferManager.getObservableList()).thenReturn(FXCollections.observableArrayList(myOpenOffer));

        assertSame(myOpenOffer, coreOffersService.findMyOpenOffer(OFFER_ID).orElseThrow());
    }

    private Offer fiatOffer(String id, boolean isAdmitted) {
        Offer offer = offer(id, isAdmitted);
        when(offer.getCounterCurrencyCode()).thenReturn("EUR");
        when(offer.getBaseCurrencyCode()).thenReturn("BTC");
        return offer;
    }

    private Offer altcoinOffer(String id, boolean isAdmitted) {
        Offer offer = offer(id, isAdmitted);
        when(offer.getCounterCurrencyCode()).thenReturn("BTC");
        when(offer.getBaseCurrencyCode()).thenReturn("XMR");
        return offer;
    }

    private Offer swapOffer(String id, boolean isAdmitted) {
        Offer offer = offer(id, isAdmitted);
        when(offer.getCounterCurrencyCode()).thenReturn("BTC");
        when(offer.getBaseCurrencyCode()).thenReturn("BSQ");
        when(offer.isBsqSwapOffer()).thenReturn(true);
        return offer;
    }

    private Offer offer(String id, boolean isAdmitted) {
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn(id);
        when(offer.getDirection()).thenReturn(OfferDirection.BUY);
        when(offer.getPrice()).thenReturn(Price.valueOf("EUR", 500_000_000));
        when(offerFilterService.isAdmittableToOfferBook(offer)).thenReturn(isAdmitted);
        return offer;
    }
}
