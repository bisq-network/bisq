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

package bisq.core.offer.bsq_swap;

import bisq.core.btc.listeners.BsqBalanceListener;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.dao.DaoFacade;
import bisq.core.filter.FilterManager;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.monetary.Volume;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferBookService;
import bisq.core.offer.OfferUtil;
import bisq.core.offer.OpenOffer;
import bisq.core.offer.OpenOfferManager;
import bisq.core.provider.fee.FeeService;

import bisq.network.p2p.P2PService;

import bisq.common.crypto.PubKeyRing;
import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.handlers.ResultHandler;

import org.bitcoinj.core.Coin;

import javafx.beans.property.SimpleIntegerProperty;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OpenBsqSwapOfferServiceTest {

    @Test
    void openBuyOfferTracksEligibleBsqWhenTheTotalBalanceDoesNotChange() {
        BsqWalletService wallet = mock(BsqWalletService.class);
        Coin total = Coin.valueOf(200_000);
        when(wallet.getAvailableBalanceForBsqSwap()).thenReturn(Coin.ZERO);
        FeeService fees = mock(FeeService.class);
        when(fees.getTxFeePerVbyte()).thenReturn(Coin.valueOf(1));
        when(fees.feeUpdateCounterProperty()).thenReturn(new SimpleIntegerProperty());
        Offer offer = mock(Offer.class);
        when(offer.isBuyOffer()).thenReturn(true);
        when(offer.getMakerFee()).thenReturn(Coin.valueOf(10));
        when(offer.getVolume()).thenReturn(Volume.parse("1000", "BSQ"));
        OpenOffer openOffer = new OpenOffer(offer);
        OpenBsqSwapOfferService service = mock(OpenBsqSwapOfferService.class);
        new OpenBsqSwapOffer(openOffer, service, fees, mock(BtcWalletService.class), wallet, mock(DaoFacade.class));
        assertTrue(openOffer.isBsqSwapOfferHasMissingFunds());

        var listener = ArgumentCaptor.forClass(BsqBalanceListener.class);
        verify(wallet).addBsqBalanceListener(listener.capture());
        when(wallet.getAvailableBalanceForBsqSwap()).thenReturn(total);
        listener.getValue().onUpdateBalances(total, Coin.ZERO, Coin.ZERO, Coin.ZERO, Coin.ZERO, Coin.ZERO, Coin.ZERO);
        assertFalse(openOffer.isBsqSwapOfferHasMissingFunds());
        verify(service).enableBsqSwapOffer(openOffer);

        when(wallet.getAvailableBalanceForBsqSwap()).thenReturn(Coin.ZERO);
        listener.getValue().onUpdateBalances(total, Coin.ZERO, Coin.ZERO, Coin.ZERO, Coin.ZERO, Coin.ZERO, Coin.ZERO);
        assertTrue(openOffer.isBsqSwapOfferHasMissingFunds());
    }

    @Test
    void redoProofOfWorkDoesNotPublishAReplacementWhenTheRemovalFailed() {
        OpenOfferManager openOfferManager = mock(OpenOfferManager.class);
        FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
        OpenBsqSwapOfferService service = new OpenBsqSwapOfferService(openOfferManager,
                mock(BtcWalletService.class),
                mock(BsqWalletService.class),
                mock(FeeService.class),
                mock(P2PService.class),
                mock(DaoFacade.class),
                mock(OfferBookService.class),
                mock(OfferUtil.class),
                mock(FilterManager.class),
                filterPolicyService,
                mock(PubKeyRing.class));

        Offer offer = mock(Offer.class);
        OpenOffer openOffer = mock(OpenOffer.class);
        when(openOffer.getOffer()).thenReturn(offer);
        when(openOffer.getId()).thenReturn("offerId");
        // An invalid proof of work routes the activation into the redo, which replaces the
        // offer under a mutated id.
        when(filterPolicyService.isProofOfWorkValid(offer)).thenReturn(false);

        // The removal fails, e.g. before the P2P network is bootstrapped. The old offer then
        // stays persisted and alive on the network, so no mutated-id replacement may be
        // published next to it.
        doAnswer(invocation -> {
            ((ErrorMessageHandler) invocation.getArgument(2)).handleErrorMessage("not bootstrapped");
            return null;
        }).when(openOfferManager).removeOpenOffer(eq(openOffer), any(ResultHandler.class), any(ErrorMessageHandler.class));

        service.activateOpenOffer(openOffer, () -> {
        }, errorMessage -> {
        });

        verify(openOfferManager).removeOpenOffer(eq(openOffer), any(ResultHandler.class), any(ErrorMessageHandler.class));
        verify(openOfferManager, never()).maybeRepublishOffer(any());
        verify(openOfferManager, never()).addOpenBsqSwapOffer(any());
    }

    // The trade fee comes from the DAO state, so no offer may be created from a state which is not in sync
    @Test
    void placeOfferIsRefusedUnlessTheDaoStateIsInSync() {
        Res.setup();
        DaoFacade daoFacade = mock(DaoFacade.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenBsqSwapOfferService service = new OpenBsqSwapOfferService(mock(OpenOfferManager.class),
                mock(BtcWalletService.class),
                mock(BsqWalletService.class),
                mock(FeeService.class),
                mock(P2PService.class),
                daoFacade,
                offerBookService,
                mock(OfferUtil.class),
                mock(FilterManager.class),
                mock(FilterPolicyService.class),
                mock(PubKeyRing.class));
        Offer offer = mock(Offer.class);
        when(offer.isBsqSwapOffer()).thenReturn(true);
        List<String> errorMessages = new ArrayList<>();
        String daoStateNotReady = Res.get("popup.warning.daoStateNotReady");

        when(daoFacade.isDaoStateReadyAndInSync()).thenReturn(false);
        service.placeBsqSwapOffer(offer, () -> fail("offer was placed"), errorMessages::add);

        assertEquals(List.of(daoStateNotReady), errorMessages);
        // The create offer screen shows the error of the offer
        verify(offer).setErrorMessage(daoStateNotReady);
        verifyNoInteractions(offerBookService);

        // With a DAO state in sync the offer itself is validated, and this one has no amount
        when(daoFacade.isDaoStateReadyAndInSync()).thenReturn(true);
        service.placeBsqSwapOffer(offer, () -> fail("offer was placed"), errorMessages::add);

        assertEquals(2, errorMessages.size());
        assertNotEquals(daoStateNotReady, errorMessages.get(1));
    }
}
