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

package bisq.desktop.main.offer.offerbook;

import bisq.desktop.maker.OfferMaker;

import bisq.core.account.witness.AccountAgeWitnessService;
import bisq.core.dao.state.DaoStateListener;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.Block;
import bisq.core.filter.FilterPolicyService;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferBookService;
import bisq.core.offer.OfferFilterService;
import bisq.core.payment.TradeLimits;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.user.Preferences;

import bisq.network.p2p.NodeAddress;

import bisq.common.UserThread;
import bisq.common.crypto.Encryption;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.Sig;

import org.bitcoinj.core.Coin;

import javafx.beans.property.SimpleIntegerProperty;

import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import static com.natpryce.makeiteasy.MakeItEasy.make;
import static com.natpryce.makeiteasy.MakeItEasy.with;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OfferBookTest {
    private static final String OFFER_ID = "offer-id";
    // Outside of regtest the offer book shows only offers of makers with a Tor v3 address
    private static final NodeAddress MAKER_NODE_ADDRESS = new NodeAddress("a".repeat(56) + ".onion", 9999);
    // Every trade limit is at most the maximum trade amount of 0.5 BTC, whatever the DAO has set
    private static final long ABOVE_EVERY_TRADE_LIMIT = TradeLimits.MAX_TRADE_AMOUNT.value + 1;

    private OfferBookService offerBookService;
    private DaoStateService daoStateService;
    private TradeLimits tradeLimits;
    private FilterPolicyService filterPolicyService;
    private OfferBook offerBook;
    private OfferBookService.OfferBookChangedListener listener;

    @BeforeEach
    void setUp() {
        UserThread.resetForTests();

        offerBookService = mock(OfferBookService.class);
        daoStateService = mock(DaoStateService.class);
        tradeLimits = mock(TradeLimits.class);
        when(tradeLimits.getMaxTradeLimitFromDaoParam()).thenReturn(TradeLimits.MAX_TRADE_AMOUNT);
        filterPolicyService = mock(FilterPolicyService.class);
        PriceFeedService priceFeedService = mock(PriceFeedService.class);
        when(filterPolicyService.isPriceInBounds(any())).thenReturn(true);
        when(priceFeedService.updateCounterProperty()).thenReturn(new SimpleIntegerProperty());

        OfferFilterService offerFilterService = new OfferFilterService(null,
                mock(Preferences.class),
                filterPolicyService,
                mock(AccountAgeWitnessService.class));
        offerBook = new OfferBook(offerBookService, filterPolicyService, offerFilterService,
                priceFeedService, tradeLimits, daoStateService);
        var listenerCaptor = ArgumentCaptor.forClass(OfferBookService.OfferBookChangedListener.class);
        verify(offerBookService).addOfferBookChangedListener(listenerCaptor.capture());
        listener = listenerCaptor.getValue();
    }

    @AfterEach
    void tearDown() {
        UserThread.resetForTests();
    }

    @Test
    void offerOfTheSameOwnerReplacesListedOfferWithTheSameId() {
        PubKeyRing owner = pubKeyRing();
        Offer listedOffer = offer(OFFER_ID, owner, 100_000);
        Offer editedOffer = offer(OFFER_ID, owner, 200_000);

        listener.onAdded(listedOffer);
        listener.onAdded(editedOffer);

        assertEquals(List.of(editedOffer), offersInBook());
    }

    @Test
    void offerOfAnotherOwnerDoesNotReplaceListedOfferWithTheSameId() {
        Offer listedOffer = offer(OFFER_ID, pubKeyRing(), 100_000);
        Offer offerWithCopiedId = offer(OFFER_ID, pubKeyRing(), 200_000);

        listener.onAdded(listedOffer);
        listener.onAdded(offerWithCopiedId);

        assertEquals(List.of(listedOffer, offerWithCopiedId), offersInBook());
    }

    // The offer book holds the offers which pass the admission rule of core
    @Test
    void fillListsOnlyAdmittedOffers() {
        Offer admittedOffer = offer("admitted", pubKeyRing(), 100_000);
        Offer offerWithPriceOutOfBounds = offer("out-of-bounds", pubKeyRing(), 100_000);
        when(filterPolicyService.isPriceInBounds(offerWithPriceOutOfBounds)).thenReturn(false);
        when(offerBookService.getOffers()).thenReturn(List.of(admittedOffer, offerWithPriceOutOfBounds));

        offerBook.fillOfferBookListItems();

        assertEquals(List.of(admittedOffer), offersInBook());
    }

    // An arriving offer passes the same rule. It was listed with a price out of bounds until the next price update,
    // and with a banned maker until the list was filled again.
    @Test
    void arrivingOfferWithPriceOutOfBoundsIsNotListed() {
        Offer offer = offer(OFFER_ID, pubKeyRing(), 100_000);
        when(filterPolicyService.isPriceInBounds(offer)).thenReturn(false);

        listener.onAdded(offer);

        assertEquals(List.of(), offersInBook());
    }

    // The offer book view hid such an offer by a filter of its own, but the chart and the spread view showed it
    @Test
    void arrivingOfferAboveTheTradeLimitOfItsPaymentMethodIsNotListed() {
        Offer offer = offer(OFFER_ID, pubKeyRing(), ABOVE_EVERY_TRADE_LIMIT);

        listener.onAdded(offer);

        assertEquals(List.of(), offersInBook());
    }

    @Test
    void fillLeavesOutAnOfferAboveTheTradeLimitOfItsPaymentMethod() {
        Offer offerWithinLimit = offer("within-limit", pubKeyRing(), 100_000);
        Offer offerAboveLimit = offer("above-limit", pubKeyRing(), ABOVE_EVERY_TRADE_LIMIT);
        when(offerBookService.getOffers()).thenReturn(List.of(offerWithinLimit, offerAboveLimit));

        offerBook.fillOfferBookListItems();

        assertEquals(List.of(offerWithinLimit), offersInBook());
    }

    @Test
    void openBookReappliesAdmissionWhenTheDaoTradeLimitChanges() {
        var daoListener = ArgumentCaptor.forClass(DaoStateListener.class);
        verify(daoStateService).addDaoStateListener(daoListener.capture());
        Block block = mock(Block.class);
        PaymentMethod paymentMethod = mock(PaymentMethod.class);
        when(paymentMethod.getMaxTradeLimitAsCoin("USD"))
                .thenAnswer(invocation -> tradeLimits.getMaxTradeLimitFromDaoParam());
        Offer offer = spy(offer(OFFER_ID, pubKeyRing(), 100_000));
        doReturn(paymentMethod).when(offer).getPaymentMethod();
        when(offerBookService.getOffers()).thenReturn(List.of(offer));
        offerBook.fillOfferBookListItems();
        assertEquals(List.of(offer), offersInBook());

        daoListener.getValue().onParseBlockCompleteAfterBatchProcessing(block);
        verify(offerBookService).getOffers();

        when(tradeLimits.getMaxTradeLimitFromDaoParam()).thenReturn(Coin.valueOf(80_000));
        daoListener.getValue().onParseBlockCompleteAfterBatchProcessing(block);
        assertEquals(List.of(), offersInBook());

        when(tradeLimits.getMaxTradeLimitFromDaoParam()).thenReturn(Coin.valueOf(100_000));
        daoListener.getValue().onParseBlockCompleteAfterBatchProcessing(block);
        assertEquals(List.of(offer), offersInBook());

        // The book compares with the limit it saw last, not with the first one
        daoListener.getValue().onParseBlockCompleteAfterBatchProcessing(block);
        verify(offerBookService, times(3)).getOffers();
    }

    // The user can accept, reject or withdraw a ban while the offer book is open
    @Test
    void openBookReappliesAdmissionWhenABanChanges() {
        var policyListener = ArgumentCaptor.forClass(Runnable.class);
        verify(filterPolicyService).addListener(policyListener.capture());
        Offer offer = offer(OFFER_ID, pubKeyRing(), 100_000);
        Offer offerOfOtherMaker = make(OfferMaker.btcUsdOffer.but(
                with(OfferMaker.id, "other-maker"),
                with(OfferMaker.pubKeyRing, pubKeyRing()),
                with(OfferMaker.nodeAddress, new NodeAddress("b".repeat(56) + ".onion", 9999))));
        when(offerBookService.getOffers()).thenReturn(List.of(offer, offerOfOtherMaker));
        offerBook.fillOfferBookListItems();
        assertEquals(List.of(offer, offerOfOtherMaker), offersInBook());
        assertEquals(2, offerBook.getBuyOfferCountMap().get("USD"));

        when(filterPolicyService.isNodeAddressBanned(MAKER_NODE_ADDRESS)).thenReturn(true);
        policyListener.getValue().run();
        assertEquals(List.of(offerOfOtherMaker), offersInBook());
        assertEquals(1, offerBook.getBuyOfferCountMap().get("USD"));

        when(filterPolicyService.isNodeAddressBanned(MAKER_NODE_ADDRESS)).thenReturn(false);
        policyListener.getValue().run();
        assertEquals(List.of(offer, offerOfOtherMaker), offersInBook());
        assertEquals(2, offerBook.getBuyOfferCountMap().get("USD"));
    }

    @Test
    void arrivingOfferOfBannedMakerIsNotListed() {
        Offer offer = offer(OFFER_ID, pubKeyRing(), 100_000);
        when(filterPolicyService.isNodeAddressBanned(MAKER_NODE_ADDRESS)).thenReturn(true);

        listener.onAdded(offer);

        assertEquals(List.of(), offersInBook());
    }

    @Test
    void ignoresPresentationUpdatesDuringJvmShutdown() {
        OfferBookListItem existingItem = mock(OfferBookListItem.class);
        Offer addedOffer = mock(Offer.class);
        Offer removedOffer = mock(Offer.class);
        offerBook.getOfferBookListItems().add(existingItem);
        UserThread.executeAtShutdown(() -> {
        });

        var policyListener = ArgumentCaptor.forClass(Runnable.class);
        verify(filterPolicyService).addListener(policyListener.capture());

        listener.onAdded(addedOffer);
        listener.onRemoved(removedOffer);
        policyListener.getValue().run();

        assertEquals(1, offerBook.getOfferBookListItems().size());
        assertSame(existingItem, offerBook.getOfferBookListItems().get(0));
        verifyNoInteractions(addedOffer, removedOffer);
        verify(offerBookService, never()).getOffers();
    }

    private List<Offer> offersInBook() {
        return offerBook.getOfferBookListItems().stream()
                .map(OfferBookListItem::getOffer)
                .collect(Collectors.toList());
    }

    private static Offer offer(String offerId, PubKeyRing owner, long amount) {
        return make(OfferMaker.btcUsdOffer.but(
                with(OfferMaker.id, offerId),
                with(OfferMaker.pubKeyRing, owner),
                with(OfferMaker.amount, amount),
                with(OfferMaker.minAmount, amount),
                with(OfferMaker.nodeAddress, MAKER_NODE_ADDRESS)));
    }

    private static PubKeyRing pubKeyRing() {
        return new PubKeyRing(Sig.generateKeyPair().getPublic(), Encryption.generateKeyPair().getPublic());
    }
}
