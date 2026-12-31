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
import bisq.core.locale.Res;
import bisq.core.monetary.Price;
import bisq.core.monetary.Volume;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferBookService;
import bisq.core.offer.OfferDirection;
import bisq.core.offer.OfferUtil;
import bisq.core.offer.OpenOffer;
import bisq.core.offer.OpenOfferManager;
import bisq.core.offer.TradeKind;
import bisq.core.provider.fee.FeeService;

import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;

import bisq.common.UserThread;
import bisq.common.crypto.ProofOfWork;
import bisq.common.crypto.ProofOfWorkService;
import bisq.common.crypto.PubKeyRing;
import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.handlers.ResultHandler;

import org.bitcoinj.core.Coin;

import javafx.beans.property.SimpleIntegerProperty;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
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
    void activationKeepsTheProofOfWorkOfTheOffer() {
        OpenOfferManager openOfferManager = mock(OpenOfferManager.class);
        OpenBsqSwapOfferService service = createService(openOfferManager, mock(P2PService.class));
        OpenOffer openOffer = mock(OpenOffer.class);
        ResultHandler resultHandler = () -> {
        };
        ErrorMessageHandler errorMessageHandler = errorMessage -> {
        };

        service.activateOpenOffer(openOffer, resultHandler, errorMessageHandler);

        verify(openOfferManager).activateOpenOffer(openOffer, resultHandler, errorMessageHandler);
        verify(openOfferManager, never()).removeOpenOffer(any(), any(ResultHandler.class), any(ErrorMessageHandler.class));
    }

    // The node publishes the offer again once the wallet has the funds for it
    @Test
    void aPublishedOfferIsRefreshed() {
        OpenOfferManager openOfferManager = mock(OpenOfferManager.class);
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenBsqSwapOfferService service = createService(openOfferManager, mock(P2PService.class), offerBookService);
        OpenOffer openOffer = mock(OpenOffer.class);
        ArgumentCaptor<ResultHandler> resultHandler = ArgumentCaptor.forClass(ResultHandler.class);

        service.enableBsqSwapOffer(openOffer);

        verify(offerBookService).addOffer(any(), resultHandler.capture(), any(ErrorMessageHandler.class));
        verify(openOfferManager, never()).onOfferPublished();
        resultHandler.getValue().handleResult();
        verify(openOfferManager).onOfferPublished();
    }

    @Test
    void aNewOfferCarriesAProofOfWorkWithoutDifficulty() throws Exception {
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.getAddress()).thenReturn(new NodeAddress("localhost", 9999));
        OpenBsqSwapOfferService service = createService(mock(OpenOfferManager.class), p2PService);
        CompletableFuture<Offer> result = new CompletableFuture<>();
        Executor executor = UserThread.getExecutor();
        UserThread.setExecutor(Runnable::run);
        try {
            service.requestNewOffer("offerId",
                    OfferDirection.BUY,
                    Coin.valueOf(1_000_000),
                    Coin.valueOf(1_000_000),
                    Price.valueOf("BSQ", 3_000),
                    result::complete,
                    errorMessage -> result.completeExceptionally(new IllegalStateException(errorMessage)));
            Offer offer = result.get(30, TimeUnit.SECONDS);
            ProofOfWork proofOfWork = offer.getBsqSwapOfferPayload().orElseThrow().getProofOfWork();

            assertEquals(0, proofOfWork.getVersion());
            assertEquals(0, proofOfWork.getDifficulty());
            // The check of the versions up to 1.10.13 while the filter has no proof of work settings
            assertTrue(ProofOfWorkService.forVersion(0).orElseThrow()
                    .verify(proofOfWork, offer.getId(), offer.getOwnerNodeAddress().toString(), 0));
        } finally {
            UserThread.setExecutor(executor);
        }
    }

    private OpenBsqSwapOfferService createService(OpenOfferManager openOfferManager, P2PService p2PService) {
        return createService(openOfferManager, p2PService, mock(OfferBookService.class));
    }

    private OpenBsqSwapOfferService createService(OpenOfferManager openOfferManager,
                                                  P2PService p2PService,
                                                  OfferBookService offerBookService) {
        return createService(openOfferManager, p2PService, offerBookService, mock(DaoFacade.class));
    }

    private OpenBsqSwapOfferService createService(OpenOfferManager openOfferManager,
                                                  P2PService p2PService,
                                                  OfferBookService offerBookService,
                                                  DaoFacade daoFacade) {
        return new OpenBsqSwapOfferService(openOfferManager,
                mock(BtcWalletService.class),
                mock(BsqWalletService.class),
                mock(FeeService.class),
                p2PService,
                daoFacade,
                offerBookService,
                mock(OfferUtil.class),
                mock(PubKeyRing.class));
    }

    // The protocol would name the task which failed instead of the reason alone
    @Test
    void placeOfferIsRefusedWithTheReasonOfAStop() {
        OpenOfferManager openOfferManager = mock(OpenOfferManager.class);
        when(openOfferManager.getNewTradeStopReason(TradeKind.BSQ_SWAP)).thenReturn(Optional.of("stopped"));
        DaoFacade daoFacade = mock(DaoFacade.class);
        when(daoFacade.isDaoStateReadyAndInSync()).thenReturn(true);
        OfferBookService offerBookService = mock(OfferBookService.class);
        OpenBsqSwapOfferService service = createService(openOfferManager, mock(P2PService.class), offerBookService,
                daoFacade);
        Offer offer = mock(Offer.class);
        when(offer.isBsqSwapOffer()).thenReturn(true);
        List<String> errorMessages = new ArrayList<>();

        service.placeBsqSwapOffer(offer, () -> fail("offer was placed"), errorMessages::add);

        assertEquals(List.of("stopped"), errorMessages);
        // The create offer screen shows the error of the offer
        verify(offer).setErrorMessage("stopped");
        verifyNoInteractions(offerBookService);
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
