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

package bisq.core.trade.protocol.bsq_swap;

import bisq.core.btc.model.RawTransactionInput;
import bisq.core.offer.TradeKind;
import bisq.core.testutil.ManualTimer;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.bsq_swap.BsqSwapBuyerAsMakerTrade;
import bisq.core.trade.model.bsq_swap.BsqSwapBuyerAsTakerTrade;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;
import bisq.core.trade.protocol.TradeProtocol;
import bisq.core.trade.protocol.TradeTaskRunner;
import bisq.core.trade.protocol.bsq_swap.messages.BsqSwapFinalizeTxRequest;
import bisq.core.trade.protocol.bsq_swap.messages.SellersBsqSwapRequest;
import bisq.core.trade.protocol.bsq_swap.model.BsqSwapProtocolModel;
import bisq.core.trade.protocol.bsq_swap.tasks.buyer_as_taker.BuyerAsTakerCreatesAndSignsFinalizedTx;

import bisq.network.p2p.DecryptedMessageWithPubKey;

import bisq.common.UserThread;
import bisq.common.crypto.PubKeyRing;
import bisq.common.util.Tuple2;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.Transaction;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.BUYER;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.OFFER_ID;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.PARAMS;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.SELLER;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.TRADE_AMOUNT;
import static bisq.core.trade.protocol.bsq_swap.BsqSwapSellerTestEnvironment.TX_FEE_PER_VBYTE;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The BTC buyer of a BSQ swap signs its BSQ inputs into the swap tx which the seller has signed, and publishes it.
 * Once the buyer's trade has failed, for example by the timeout of the protocol, the user sees the swap as failed, so
 * the buyer must not sign and publish a swap tx which arrives later.
 * See docs/specifications/trade/bsq-swap-seller-signing.md.
 */
class BsqSwapBuyerFailedTradeTest {
    private BsqSwapSellerTestEnvironment env;
    private BsqSwapTrade trade;
    private TradeProtocol protocol;

    @BeforeEach
    void setUp() {
        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
    }

    @AfterEach
    void tearDown() {
        ManualTimer.clear();
        UserThread.resetForTests();
    }

    @Test
    void theTakerDoesNotSignASwapTxWhichArrivesAfterTheTimeoutOfTheTake() throws Exception {
        takeSellOffer();
        assertNull(trade.getErrorMessage());
        ManualTimer.firePendingTimers();
        assertNotNull(trade.getErrorMessage());

        BsqSwapFinalizeTxRequest request = receiveSwapTx();

        assertNotSame(request, trade.getBsqSwapProtocolModel().getTradeMessage());
    }

    // The tx is empty, so its processing fails. The test shows only that the message reaches the tasks.
    @Test
    void theTakerProcessesASwapTxWhichArrivesBeforeTheTimeout() throws Exception {
        takeSellOffer();
        assertNull(trade.getErrorMessage());

        BsqSwapFinalizeTxRequest request = receiveSwapTx();

        assertSame(request, trade.getBsqSwapProtocolModel().getTradeMessage());
    }

    @Test
    void theMakerDoesNotSignASwapTxWhichArrivesAfterTheTimeoutOfTheSwap() throws Exception {
        receiveTakeOfferRequest();
        assertNull(trade.getErrorMessage());
        ManualTimer.firePendingTimers();
        assertNotNull(trade.getErrorMessage());

        BsqSwapFinalizeTxRequest request = receiveSwapTx();

        assertNotSame(request, trade.getBsqSwapProtocolModel().getTradeMessage());
    }

    // The tx is empty, so its processing fails. The test shows only that the message reaches the tasks.
    @Test
    void theMakerProcessesASwapTxWhichArrivesBeforeTheTimeout() throws Exception {
        receiveTakeOfferRequest();
        assertNull(trade.getErrorMessage());

        BsqSwapFinalizeTxRequest request = receiveSwapTx();

        assertSame(request, trade.getBsqSwapProtocolModel().getTradeMessage());
    }

    @Test
    void theTakerDoesNotSignOnceASecurityAdvisoryPausesSwaps() throws Exception {
        takeSellOffer();
        assertAStoppedSwapIsNotSigned();
    }

    @Test
    void theMakerDoesNotSignOnceASecurityAdvisoryPausesSwaps() throws Exception {
        receiveTakeOfferRequest();
        assertAStoppedSwapIsNotSigned();
    }

    // The user or the arrival choice has accepted a ban of the seller
    @Test
    void theTakerDoesNotSignOnceTheSellerIsBanned() throws Exception {
        takeSellOffer();
        when(env.provider.getFilterPolicyService().isNodeAddressBanned(SELLER)).thenReturn(true);

        receiveSwapTx();

        assertTrue(trade.getErrorMessage().contains("excluded from trading"));
    }

    @Test
    void theMakerDoesNotSignOnceTheSellerIsBanned() throws Exception {
        receiveTakeOfferRequest();
        when(env.provider.getFilterPolicyService().isNodeAddressBanned(SELLER)).thenReturn(true);

        receiveSwapTx();

        assertTrue(trade.getErrorMessage().contains("excluded from trading"));
    }

    private void assertAStoppedSwapIsNotSigned() {
        assertNull(trade.getErrorMessage());
        when(env.provider.getFilterPolicyService().isNewTradePaused(TradeKind.BSQ_SWAP)).thenReturn(true);

        receiveSwapTx();

        assertTrue(trade.getErrorMessage().contains("paused"));

        // The end of the pause does not bring the failed swap back
        when(env.provider.getFilterPolicyService().isNewTradePaused(TradeKind.BSQ_SWAP)).thenReturn(false);
        BsqSwapFinalizeTxRequest request = receiveSwapTx();
        assertNotSame(request, trade.getBsqSwapProtocolModel().getTradeMessage());
    }

    @Test
    void theTakerIgnoresFurtherRequestsWhilePublicationIsPending() throws Exception {
        takeSellOffer();
        assertFurtherRequestIsIgnored();
    }

    @Test
    void theMakerIgnoresFurtherRequestsWhilePublicationIsPending() throws Exception {
        receiveTakeOfferRequest();
        assertFurtherRequestIsIgnored();
    }

    @Test
    void signingTaskPreservesTheTransactionAlreadySigned() throws Exception {
        takeSellOffer();
        Transaction signedTx = new Transaction(PARAMS);
        trade.getBsqSwapProtocolModel().applyTransaction(signedTx);
        var error = new AtomicReference<String>();
        var runner = new TradeTaskRunner(trade, () -> fail("Signed twice"), error::set);
        runner.addTasks(BuyerAsTakerCreatesAndSignsFinalizedTx.class);

        runner.run();

        assertNotNull(error.get());
        assertTrue(error.get().contains("signed a swap tx for this trade already"));
        assertSame(signedTx, trade.getBsqSwapProtocolModel().getTransaction());
    }

    private void assertFurtherRequestIsIgnored() {
        BsqSwapProtocolModel model = trade.getBsqSwapProtocolModel();
        Transaction signedTx = new Transaction(PARAMS);
        model.applyTransaction(signedTx);
        var previousMessage = model.getTradeMessage();
        ManualTimer timeout = ManualTimer.latest();

        receiveSwapTx();

        assertSame(previousMessage, model.getTradeMessage());
        assertSame(signedTx, model.getTransaction());
        assertNull(trade.getErrorMessage());
        assertFalse(timeout.isStopped());
    }

    // We take a sell offer: the maker sells BTC for our BSQ
    private void takeSellOffer() throws Exception {
        env = new BsqSwapSellerTestEnvironment(true);
        ourNodeIsTheBuyer(env.takerFee);
        BsqSwapBuyerAsTakerTrade takerTrade = new BsqSwapBuyerAsTakerTrade(env.offer,
                TRADE_AMOUNT,
                SELLER,
                TX_FEE_PER_VBYTE,
                env.makerFee,
                env.takerFee,
                new BsqSwapProtocolModel(mock(PubKeyRing.class)));
        BsqSwapBuyerAsTakerProtocol takerProtocol = new BsqSwapBuyerAsTakerProtocol(takerTrade);
        takerProtocol.initialize(env.provider, mock(TradeManager.class), env.offer);
        takerProtocol.onTakeOffer();
        trade = takerTrade;
        protocol = takerProtocol;
    }

    // A taker sells BTC for the BSQ of our buy offer
    private void receiveTakeOfferRequest() throws Exception {
        env = new BsqSwapSellerTestEnvironment(false);
        ourNodeIsTheBuyer(env.makerFee);
        BsqSwapBuyerAsMakerTrade makerTrade = new BsqSwapBuyerAsMakerTrade(env.offer,
                TRADE_AMOUNT,
                System.currentTimeMillis(),
                SELLER,
                TX_FEE_PER_VBYTE,
                env.makerFee,
                env.takerFee,
                new BsqSwapProtocolModel(mock(PubKeyRing.class)));
        BsqSwapBuyerAsMakerProtocol makerProtocol = new BsqSwapBuyerAsMakerProtocol(makerTrade);
        makerProtocol.initialize(env.provider, mock(TradeManager.class), env.offer);
        SellersBsqSwapRequest request = new SellersBsqSwapRequest(OFFER_ID,
                SELLER,
                env.pubKeyRing,
                TRADE_AMOUNT.value,
                TX_FEE_PER_VBYTE,
                env.makerFee,
                env.takerFee,
                System.currentTimeMillis());
        makerProtocol.handleTakeOfferRequest(request, SELLER, errorMessage -> {
        });
        trade = makerTrade;
        protocol = makerProtocol;
    }

    // The environment runs our node as the seller. Here our node is the buyer, with a BSQ output for the swap.
    private void ourNodeIsTheBuyer(long buyersTradeFee) throws Exception {
        when(env.p2PService.getAddress()).thenReturn(BUYER);
        RawTransactionInput bsqInput = env.newBuyersBsqInput(false, buyersTradeFee);
        when(env.bsqWalletService.getBuyersBsqInputsForBsqSwapTx(any()))
                .thenReturn(new Tuple2<>(List.of(bsqInput), Coin.ZERO));
    }

    private BsqSwapFinalizeTxRequest receiveSwapTx() {
        BsqSwapFinalizeTxRequest request = new BsqSwapFinalizeTxRequest(OFFER_ID,
                SELLER,
                new Transaction(PARAMS).bitcoinSerialize(),
                List.of(),
                0,
                "sellersBsqAddress",
                "sellersBtcChangeAddress");
        protocol.onDirectMessage(new DecryptedMessageWithPubKey(request, env.peersSignaturePubKey), SELLER);
        return request;
    }
}
