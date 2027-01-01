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
import bisq.core.api.exception.FailedPreconditionException;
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

import bisq.common.crypto.Hash;
import bisq.common.crypto.KeyRing;
import bisq.common.util.Utilities;

import javafx.collections.FXCollections;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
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
    private int numPayloads;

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

    // A node does not publish its offers while it starts no new trades, for example while a security advisory waits for an
    // answer, so the offer book does not hold them then. The user still has to find and cancel them.
    @Test
    void theLookupsOfTheBsqSwapOffersOfTheUserReturnAnOfferWhichTheOfferBookDoesNotHold() {
        Offer mySwapOffer = swapOffer(OFFER_ID, false);
        when(mySwapOffer.isMyOffer(keyRing)).thenReturn(true);
        Offer myOtherOffer = fiatOffer("fiat", false);
        when(myOtherOffer.isMyOffer(keyRing)).thenReturn(true);
        when(openOfferManager.getObservableList())
                .thenReturn(FXCollections.observableArrayList(new OpenOffer(myOtherOffer), new OpenOffer(mySwapOffer)));
        when(offerBookService.getOffers()).thenReturn(List.of());

        assertSame(mySwapOffer, coreOffersService.getMyBsqSwapOffer(OFFER_ID));
        assertEquals(List.of(mySwapOffer), coreOffersService.getMyBsqSwapOffers("BUY"));
        assertEquals(List.of(), coreOffersService.getMyBsqSwapOffers("SELL"));
        assertThrows(NotFoundException.class, () -> coreOffersService.getMyBsqSwapOffer("fiat"));
    }

    // A take which has waited for the check of the maker fee transaction applies the rules of the lookup again to
    // the offer of its request. The offer book creates a new offer object for each lookup, so the offer of the
    // request is found by its payload.
    @Test
    void anOfferOfAnEarlierLookupWhichStillPassesCanStillBeTaken() {
        Offer offer = offerOfAnEarlierLookup();

        assertDoesNotThrow(() -> coreOffersService.verifyOfferCanStillBeTaken(offer));
    }

    // For example an offer which the maker has removed while the maker fee transaction was checked
    @Test
    void anOfferOfAnEarlierLookupWhichTheOfferBookDoesNotHoldAnyMoreIsNotFound() {
        Offer offer = fiatOffer(OFFER_ID, true);
        Offer otherOffer = fiatOffer("otherOfferId", true);
        when(offerBookService.getOffers()).thenReturn(List.of(otherOffer));

        NotFoundException exception = assertThrows(NotFoundException.class,
                () -> coreOffersService.verifyOfferCanStillBeTaken(offer));

        assertEquals("offer with id 'offerId' and payload hash '" + payloadHash(offer) + "' not found",
                exception.getMessage());
    }

    // A lookup does not find an offer which the offer book does not hold, so it gives no other reason for it either
    @Test
    void anOfferOfAnEarlierLookupWhichTheOfferBookDoesNotHoldAnyMoreIsNotFoundWhateverElseHolds() {
        Offer offer = fiatOffer(OFFER_ID, true);
        when(offerFilterService.canTakeOffer(offer, false))
                .thenReturn(OfferFilterService.Result.IS_CURRENCY_BANNED);

        assertThrows(NotFoundException.class, () -> coreOffersService.verifyOfferCanStillBeTaken(offer));
    }

    // For example an offer which the maker has edited. The take is not made for the terms of the new payload,
    // which the client has not seen.
    @Test
    void anOfferOfAnEarlierLookupWhoseIdHasAnotherPayloadNowIsNotFound() {
        Offer offer = fiatOffer(OFFER_ID, true);
        Offer editedOffer = fiatOffer(OFFER_ID, true);
        when(offerBookService.getOffers()).thenReturn(List.of(editedOffer));

        NotFoundException exception = assertThrows(NotFoundException.class,
                () -> coreOffersService.verifyOfferCanStillBeTaken(offer));

        assertEquals("offer with id 'offerId' and payload hash '" + payloadHash(offer) + "' not found",
                exception.getMessage());
    }

    // For example an offer whose maker was banned in the meantime, or whose amount is above the trade limit after
    // the DAO has lowered the limit. The answer is the one of a lookup.
    @Test
    void anOfferOfAnEarlierLookupWhichIsNotAdmittedAnyMoreIsNotFound() {
        Offer offer = offerOfAnEarlierLookup();
        when(offerFilterService.isAdmittableToOfferBook(offer)).thenReturn(false);

        NotFoundException exception = assertThrows(NotFoundException.class,
                () -> coreOffersService.verifyOfferCanStillBeTaken(offer));

        assertEquals("offer with id 'offerId' and payload hash '" + payloadHash(offer) + "' not found",
                exception.getMessage());
    }

    // For example a currency which was banned in the meantime
    @Test
    void anOfferOfAnEarlierLookupWhichTheUserCannotTakeAnyMoreIsRefusedWithTheReason() {
        Offer offer = offerOfAnEarlierLookup();
        when(offerFilterService.canTakeOffer(offer, false))
                .thenReturn(OfferFilterService.Result.IS_CURRENCY_BANNED);

        CannotTakeOfferException exception = assertThrows(CannotTakeOfferException.class,
                () -> coreOffersService.verifyOfferCanStillBeTaken(offer));

        assertEquals("You can't take this offer ('offerId') because of the following reason: IS_CURRENCY_BANNED.",
                exception.getMessage());
    }

    @Test
    void anOfferOfAnEarlierLookupWhichIsAnOfferOfTheUserIsRefusedAsTheirOwn() {
        Offer offer = offerOfAnEarlierLookup();
        when(offer.isMyOffer(keyRing)).thenReturn(true);

        assertThrows(CannotTakeOfferException.class, () -> coreOffersService.verifyOfferCanStillBeTaken(offer));
    }

    // The maker chooses the ID of an offer, so several offers can have it. The lookup with the payload hash from the
    // listing of an offer returns that offer, whichever other offers have its ID.
    @Test
    void theLookupByIdAndPayloadHashReturnsTheOfferWithThatPayload() {
        Offer offer = fiatOffer(OFFER_ID, true);
        Offer otherOfferWithTheId = fiatOffer(OFFER_ID, true);
        when(offerBookService.getOffers()).thenReturn(List.of(otherOfferWithTheId, offer));

        assertSame(offer, coreOffersService.getOffer(OFFER_ID, payloadHash(offer)));
        assertSame(otherOfferWithTheId, coreOffersService.getOffer(OFFER_ID, payloadHash(otherOfferWithTheId)));
        assertSame(offer, coreOffersService.getOffer(OFFER_ID, payloadHash(offer).toUpperCase(Locale.ROOT)));
    }

    // For example an offer which was taken while another offer with its ID is still listed, or which the maker has
    // edited. The take is not made for an offer whose terms the client has not chosen.
    @Test
    void theLookupByIdAndPayloadHashOfAnOfferWhichTheOfferBookDoesNotHoldIsNotFound() {
        Offer offer = fiatOffer(OFFER_ID, true);
        Offer otherOfferWithTheId = fiatOffer(OFFER_ID, true);
        when(offerBookService.getOffers()).thenReturn(List.of(otherOfferWithTheId));

        NotFoundException exception = assertThrows(NotFoundException.class,
                () -> coreOffersService.getOffer(OFFER_ID, payloadHash(offer)));

        assertEquals("offer with id 'offerId' and payload hash '" + payloadHash(offer) + "' not found",
                exception.getMessage());
    }

    @Test
    void thePayloadHashFindsAnOfferOnlyWithTheIdOfThatOffer() {
        Offer offer = fiatOffer(OFFER_ID, true);
        when(offerBookService.getOffers()).thenReturn(List.of(offer));

        assertThrows(NotFoundException.class, () -> coreOffersService.getOffer("otherOfferId", payloadHash(offer)));
    }

    @Test
    void aPayloadHashWhichIsNotAHashOf64HexDigitsIsRefused() {
        Offer offer = fiatOffer(OFFER_ID, true);
        when(offerBookService.getOffers()).thenReturn(List.of(offer));
        String hash = payloadHash(offer);

        for (String payloadHash : List.of("", hash.substring(1), hash + "0", "g" + hash.substring(1), " " + hash)) {
            assertThrows(IllegalArgumentException.class, () -> coreOffersService.getOffer(OFFER_ID, payloadHash),
                    payloadHash);
            assertThrows(IllegalArgumentException.class,
                    () -> coreOffersService.getBsqSwapOffer(OFFER_ID, payloadHash), payloadHash);
        }
    }

    // The lookup by the payload hash applies the rules of the lookup by the ID to the offer of the hash
    @Test
    void theLookupByIdAndPayloadHashAppliesTheRulesOfTheOfferBookToItsOffer() {
        Offer notAdmitted = fiatOffer(OFFER_ID, false);
        Offer myOffer = fiatOffer(OFFER_ID, true);
        when(myOffer.isMyOffer(keyRing)).thenReturn(true);
        Offer offerOfABannedCurrency = fiatOffer(OFFER_ID, true);
        when(offerFilterService.canTakeOffer(offerOfABannedCurrency, false))
                .thenReturn(OfferFilterService.Result.IS_CURRENCY_BANNED);
        when(offerBookService.getOffers()).thenReturn(List.of(notAdmitted, myOffer, offerOfABannedCurrency));

        assertThrows(NotFoundException.class, () -> coreOffersService.getOffer(OFFER_ID, payloadHash(notAdmitted)));
        CannotTakeOfferException myOfferRefusal = assertThrows(CannotTakeOfferException.class,
                () -> coreOffersService.getOffer(OFFER_ID, payloadHash(myOffer)));
        assertEquals("You can't take your own offer ('offerId').", myOfferRefusal.getMessage());
        CannotTakeOfferException refusal = assertThrows(CannotTakeOfferException.class,
                () -> coreOffersService.getOffer(OFFER_ID, payloadHash(offerOfABannedCurrency)));
        assertEquals("You can't take this offer ('offerId') because of the following reason: IS_CURRENCY_BANNED.",
                refusal.getMessage());
    }

    @Test
    void theLookupOfABsqSwapOfferByIdAndPayloadHashRefusesABisqV1Offer() {
        Offer bisqV1Offer = fiatOffer(OFFER_ID, true);
        Offer swapOffer = swapOffer(OFFER_ID, true);
        when(offerBookService.getOffers()).thenReturn(List.of(bisqV1Offer, swapOffer));

        assertSame(swapOffer, coreOffersService.getBsqSwapOffer(OFFER_ID, payloadHash(swapOffer)));
        CannotTakeOfferException exception = assertThrows(CannotTakeOfferException.class,
                () -> coreOffersService.getBsqSwapOffer(OFFER_ID, payloadHash(bisqV1Offer)));
        assertEquals("You can't take a non-BSQ offer ('offerId')", exception.getMessage());
        assertThrows(NotFoundException.class,
                () -> coreOffersService.getBsqSwapOffer(OFFER_ID, payloadHash(fiatOffer(OFFER_ID, true))));
    }

    // A lookup by the ID only refuses an ID which more than one offer has, instead of answering with one of them by
    // chance. The lookup by the payload hash still finds each of them.
    @Test
    void theLookupsByIdOnlyRefuseAnIdOfSeveralAdmittedOffers() {
        Offer offer = fiatOffer(OFFER_ID, true);
        Offer otherOfferWithTheId = fiatOffer(OFFER_ID, true);
        when(offerBookService.getOffers()).thenReturn(List.of(offer, otherOfferWithTheId));

        FailedPreconditionException exception = assertThrows(FailedPreconditionException.class,
                () -> coreOffersService.getOffer(OFFER_ID));
        assertEquals("several offers have the id 'offerId': name the offer by its id and its payload hash, as in " +
                "its listing", exception.getMessage());
        assertThrows(FailedPreconditionException.class, () -> coreOffersService.findAvailableOffer(OFFER_ID));
        assertSame(offer, coreOffersService.getOffer(OFFER_ID, payloadHash(offer)));
        assertSame(otherOfferWithTheId, coreOffersService.getOffer(OFFER_ID, payloadHash(otherOfferWithTheId)));
    }

    @Test
    void theLookupOfABsqSwapOfferByIdOnlyRefusesAnIdOfSeveralAdmittedOffers() {
        Offer swapOffer = swapOffer(OFFER_ID, true);
        Offer otherSwapOfferWithTheId = swapOffer(OFFER_ID, true);
        when(offerBookService.getOffers()).thenReturn(List.of(swapOffer, otherSwapOfferWithTheId));

        assertThrows(FailedPreconditionException.class, () -> coreOffersService.getBsqSwapOffer(OFFER_ID));
        assertSame(swapOffer, coreOffersService.getBsqSwapOffer(OFFER_ID, payloadHash(swapOffer)));
    }

    // An offer of the user counts also if the API does not present it, as a lookup of it for a take tells the user
    // that the offer is their own
    @Test
    void anOfferOfTheUserCountsForTheLookupsByIdOnlyAlsoIfItIsNotAdmitted() {
        Offer myOffer = fiatOffer(OFFER_ID, false);
        when(myOffer.isMyOffer(keyRing)).thenReturn(true);
        Offer otherOfferWithTheId = fiatOffer(OFFER_ID, true);
        when(offerBookService.getOffers()).thenReturn(List.of(otherOfferWithTheId, myOffer));

        assertThrows(FailedPreconditionException.class, () -> coreOffersService.getOffer(OFFER_ID));
    }

    private static String payloadHash(Offer offer) {
        return Utilities.encodeToHex(offer.getOfferPayloadHash());
    }

    // An admitted offer which a lookup has returned, and which the offer book still holds
    private Offer offerOfAnEarlierLookup() {
        Offer offer = fiatOffer(OFFER_ID, true);
        byte[] payloadHash = offer.getOfferPayloadHash();
        Offer offerOfTheOfferBook = fiatOffer(OFFER_ID, true);
        when(offerOfTheOfferBook.getOfferPayloadHash()).thenReturn(payloadHash);
        when(offerBookService.getOffers()).thenReturn(List.of(offerOfTheOfferBook));
        return offer;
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
        when(offer.getOfferPayloadHash()).thenReturn(Hash.getSha256Hash(String.valueOf(++numPayloads)));
        when(offer.getDirection()).thenReturn(OfferDirection.BUY);
        when(offer.getPrice()).thenReturn(Price.valueOf("EUR", 500_000_000));
        when(offerFilterService.isAdmittableToOfferBook(offer)).thenReturn(isAdmitted);
        return offer;
    }
}
