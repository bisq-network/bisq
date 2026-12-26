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

import bisq.core.api.exception.FailedPreconditionException;
import bisq.core.api.exception.NotFoundException;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.dao.DaoFacade;
import bisq.core.dao.burningman.DelayedPayoutTxReceiverService;
import bisq.core.monetary.Price;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferFilterService;
import bisq.core.offer.OfferUtil;
import bisq.core.offer.OpenOfferManager;
import bisq.core.offer.availability.OfferAvailabilityModel;
import bisq.core.offer.bisq_v1.OfferPayload;
import bisq.core.offer.bisq_v1.TakeOfferModel;
import bisq.core.offer.bsq_swap.BsqSwapTakeOfferModel;
import bisq.core.payment.MoneyBeamAccount;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.proto.persistable.CorePersistenceProtoResolver;
import bisq.core.provider.fee.FeeService;
import bisq.core.provider.mempool.FeeValidationStatus;
import bisq.core.provider.mempool.MempoolService;
import bisq.core.provider.mempool.TxValidator;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.support.dispute.mediation.mediator.Mediator;
import bisq.core.support.dispute.mediation.mediator.MediatorManager;
import bisq.core.support.dispute.refund.refundagent.RefundAgent;
import bisq.core.support.dispute.refund.refundagent.RefundAgentManager;
import bisq.core.trade.ClosedTradableFormatter;
import bisq.core.trade.ClosedTradableManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.DumpDelayedPayoutTx;
import bisq.core.trade.bisq_v1.FailedTradesManager;
import bisq.core.trade.bisq_v1.TradeUtil;
import bisq.core.trade.bsq_swap.BsqSwapTradeManager;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.TradeProtocolFactory;
import bisq.core.trade.protocol.bisq_v1.BuyerAsTakerProtocol;
import bisq.core.trade.statistics.ReferralIdService;
import bisq.core.trade.statistics.TradeStatisticsManager;
import bisq.core.user.User;

import bisq.network.p2p.P2PService;

import bisq.common.ClockWatcher;
import bisq.common.crypto.KeyRing;
import bisq.common.handlers.ResultHandler;
import bisq.common.persistence.PersistenceManager;

import org.bitcoinj.core.Coin;

import javafx.beans.property.SimpleIntegerProperty;

import javafx.collections.FXCollections;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// An API take from its request to its trade, with the check of the maker fee transaction between them. The
// preconditions of the take and the trade manager are the real ones. Only the trade protocols are replaced, so that
// no protocol starts. See docs/specifications/offer/take-offer-preconditions.md.
class CoreTradesServiceTakeOfferStartTest {
    private static final String ACCOUNT_ID = "accountId";
    private static final long AMOUNT = 1_000_000;
    private static final long PRICE_AT_THE_REQUEST = 500_000_000;
    private static final long PRICE_AFTER_THE_CHECK = 520_000_000;

    private CoreTradesService coreTradesService;
    private CoreOffersService coreOffersService;
    private MempoolService mempoolService;
    private TradeManager tradeManager;
    private MockedStatic<TradeProtocolFactory> tradeProtocolFactory;
    private final List<Trade> trades = new ArrayList<>();
    private final List<String> errorMessages = new ArrayList<>();
    private final List<Throwable> exceptions = new ArrayList<>();

    @BeforeEach
    void setUp() {
        // 10 sat/vbyte, for which makers accept the trade transaction fee of 2330 sat of the model below
        FeeService feeService = mock(FeeService.class);
        when(feeService.getTxFeePerVbyte()).thenReturn(Coin.valueOf(10));
        MediatorManager mediatorManager = mock(MediatorManager.class);
        when(mediatorManager.getDisputeAgentByNodeAddress(any())).thenReturn(Optional.empty());
        RefundAgentManager refundAgentManager = mock(RefundAgentManager.class);
        when(refundAgentManager.getDisputeAgentByNodeAddress(any())).thenReturn(Optional.of(mock(RefundAgent.class)));
        Provider provider = mock(Provider.class);
        when(provider.getFeeService()).thenReturn(feeService);
        when(provider.getUser()).thenReturn(mock(User.class));
        when(provider.getKeyRing()).thenReturn(mock(KeyRing.class));
        when(provider.getMediatorManager()).thenReturn(mediatorManager);
        when(provider.getRefundAgentManager()).thenReturn(refundAgentManager);
        ClosedTradableManager closedTradableManager = mock(ClosedTradableManager.class);
        when(closedTradableManager.getObservableList()).thenReturn(FXCollections.observableArrayList());
        BsqSwapTradeManager bsqSwapTradeManager = mock(BsqSwapTradeManager.class);
        when(bsqSwapTradeManager.getObservableList()).thenReturn(FXCollections.observableArrayList());
        FailedTradesManager failedTradesManager = mock(FailedTradesManager.class);
        when(failedTradesManager.getObservableList()).thenReturn(FXCollections.observableArrayList());
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        when(btcWalletService.isChainHeightSyncedWithinTolerance()).thenReturn(true);
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.isBootstrapped()).thenReturn(true);
        when(p2PService.getNumConnectedPeers()).thenReturn(new SimpleIntegerProperty(1));
        User user = mock(User.class);
        when(user.getAcceptedMediatorByAddress(any())).thenReturn(mock(Mediator.class));
        when(user.hasAcceptedRefundAgents()).thenReturn(true);
        when(user.hasAcceptedMediators()).thenReturn(true);
        when(user.getPaymentAccount(ACCOUNT_ID)).thenReturn(new MoneyBeamAccount());
        tradeManager = new TradeManager(user, mock(KeyRing.class), btcWalletService,
                mock(BsqWalletService.class), mock(OpenOfferManager.class), mock(OfferFilterService.class),
                closedTradableManager, bsqSwapTradeManager, failedTradesManager, p2PService,
                mock(PriceFeedService.class), mock(DelayedPayoutTxReceiverService.class),
                mock(TradeStatisticsManager.class), mock(TradeUtil.class), mock(MediatorManager.class),
                provider, mock(ClockWatcher.class), mock(PersistenceManager.class),
                mock(ReferralIdService.class), mock(CorePersistenceProtoResolver.class),
                mock(DumpDelayedPayoutTx.class), false);

        DaoFacade daoFacade = mock(DaoFacade.class);
        when(daoFacade.isDaoStateReadyAndInSync()).thenReturn(true);
        TakeOfferModel takeOfferModel = mock(TakeOfferModel.class);
        when(takeOfferModel.isBtcWalletFunded()).thenReturn(true);
        when(takeOfferModel.getAmount()).thenReturn(Coin.valueOf(AMOUNT));
        when(takeOfferModel.getTxFeeFromFeeService()).thenReturn(Coin.valueOf(2_330));
        when(takeOfferModel.getTakerFee()).thenReturn(Coin.valueOf(5_000));
        when(takeOfferModel.isCurrencyForTakerFeeBtc()).thenReturn(true);
        when(takeOfferModel.getFundsNeededForTrade()).thenReturn(Coin.valueOf(1_200_000));
        mempoolService = mock(MempoolService.class);
        coreOffersService = mock(CoreOffersService.class);
        OfferUtil offerUtil = mock(OfferUtil.class);
        when(offerUtil.maybeSetFeePaymentCurrencyPreference("BTC")).thenReturn(true);
        coreTradesService = new CoreTradesService(new CoreContext(),
                mock(CoreWalletsService.class),
                coreOffersService,
                btcWalletService,
                offerUtil,
                bsqSwapTradeManager,
                closedTradableManager,
                mock(ClosedTradableFormatter.class),
                failedTradesManager,
                mempoolService,
                () -> takeOfferModel,
                () -> mock(BsqSwapTakeOfferModel.class),
                new TakeOfferPreconditions(p2PService, btcWalletService, daoFacade, user, tradeManager),
                tradeManager,
                mock(TradeUtil.class),
                user);

        tradeProtocolFactory = mockStatic(TradeProtocolFactory.class);
        tradeProtocolFactory.when(() -> TradeProtocolFactory.getNewTradeProtocol(any()))
                .thenAnswer(invocation -> mock(BuyerAsTakerProtocol.class));
    }

    @AfterEach
    void tearDown() {
        if (tradeProtocolFactory != null) {
            tradeProtocolFactory.close();
        }
    }

    // The maker checks the price of the availability request against its own price, so that a take whose price
    // differs too much fails before the taker pays a fee. That holds only if the request carries the price of the
    // trade. The price of an offer follows the market, and the check of the maker fee transaction can take
    // minutes.
    @Test
    void theMakerIsAskedForThePriceOfTheTradeAlsoIfThePriceHasChangedDuringTheCheck() {
        RequestedTake take = new RequestedTake("offerId");
        when(take.offer.getPrice()).thenReturn(Price.valueOf("EUR", PRICE_AFTER_THE_CHECK));

        take.check.accept(MakerFeeTxCheck.result(FeeValidationStatus.ACK_FEE_OK));
        assertEquals(List.of(PRICE_AFTER_THE_CHECK), take.pricesOfAvailabilityRequests);
        take.makerAnswersAvailable();

        assertEquals(1, trades.size());
        assertEquals(PRICE_AFTER_THE_CHECK, trades.get(0).getPrice().getValue());
        assertTrue(errorMessages.isEmpty());
        assertTrue(exceptions.isEmpty());
    }

    // Two requests for one offer have both passed the checks of their arrival. The first one has created its trade
    // when the check of the maker fee transaction of the second one answers. The second one is refused with the
    // reason, as a request which arrives then, and the maker is not asked for it.
    @Test
    void aTakeOfAnOfferWhichWasUsedInATradeDuringTheCheckIsRefusedWithTheReason() {
        RequestedTake firstTake = new RequestedTake("offerId");
        RequestedTake secondTake = new RequestedTake("offerId");
        firstTake.check.accept(MakerFeeTxCheck.result(FeeValidationStatus.ACK_FEE_OK));
        firstTake.makerAnswersAvailable();
        assertEquals(1, trades.size());

        secondTake.check.accept(MakerFeeTxCheck.result(FeeValidationStatus.ACK_FEE_OK));

        assertEquals(1, exceptions.size());
        assertEquals(FailedPreconditionException.class, exceptions.get(0).getClass());
        assertEquals("offer with id 'offerId' was already used in a trade", exceptions.get(0).getMessage());
        verify(secondTake.offer, never()).checkOfferAvailability(any(), any(), any());
        assertEquals(1, trades.size());
        assertEquals(1, tradeManager.getObservableList().size());
        assertTrue(errorMessages.isEmpty());
    }

    // The rules of the offer lookup are applied again when the check has answered. An offer which fails them then,
    // for example as a new filter bans its maker, is not taken, and its maker is not asked.
    @Test
    void theMakerOfAnOfferWhichFailsTheRulesOfTheLookupAfterTheCheckIsNotAsked() {
        RequestedTake take = new RequestedTake("offerId");
        doThrow(new NotFoundException("offer with id 'offerId' not found"))
                .when(coreOffersService).verifyOfferCanStillBeTaken(take.offer);

        take.check.accept(MakerFeeTxCheck.result(FeeValidationStatus.ACK_FEE_OK));

        assertEquals(1, exceptions.size());
        assertEquals(NotFoundException.class, exceptions.get(0).getClass());
        verify(take.offer, never()).checkOfferAvailability(any(), any(), any());
        assertTrue(tradeManager.getObservableList().isEmpty());
        assertTrue(errorMessages.isEmpty());
    }

    // A take request with its own offer object, as every lookup of the offer book returns one. The check of the
    // maker fee transaction of the request and the availability request of its take are held back.
    private final class RequestedTake {
        private final Offer offer = mock(Offer.class);
        private final Consumer<TxValidator> check;
        private final List<Long> pricesOfAvailabilityRequests = new ArrayList<>();
        private ResultHandler availabilityResultHandler;

        private RequestedTake(String offerId) {
            OfferPayload offerPayload = mock(OfferPayload.class);
            when(offer.getId()).thenReturn(offerId);
            when(offer.getPaymentMethod()).thenReturn(PaymentMethod.getPaymentMethod(PaymentMethod.MONEY_BEAM_ID));
            when(offer.getCurrencyCode()).thenReturn("EUR");
            when(offer.getMinAmount()).thenReturn(Coin.valueOf(AMOUNT));
            when(offer.getAmount()).thenReturn(Coin.valueOf(AMOUNT));
            when(offer.getPrice()).thenReturn(Price.valueOf("EUR", PRICE_AT_THE_REQUEST));
            when(offer.getOfferPayload()).thenReturn(Optional.of(offerPayload));
            // The availability protocol reads the price for its request when the trade manager starts it
            doAnswer(invocation -> {
                OfferAvailabilityModel model = invocation.getArgument(0);
                pricesOfAvailabilityRequests.add(model.getTakersTradePrice());
                availabilityResultHandler = invocation.getArgument(1);
                return null;
            }).when(offer).checkOfferAvailability(any(), any(), any());

            coreTradesService.takeOffer(offer, ACCOUNT_ID, "BTC", AMOUNT, () -> true, trades::add,
                    errorMessages::add, exceptions::add);

            @SuppressWarnings("unchecked")
            ArgumentCaptor<Consumer<TxValidator>> checkCaptor = ArgumentCaptor.forClass(Consumer.class);
            verify(mempoolService, times(1)).validateOfferMakerTx(same(offerPayload), checkCaptor.capture());
            check = checkCaptor.getValue();
            assertTrue(pricesOfAvailabilityRequests.isEmpty());
        }

        private void makerAnswersAvailable() {
            when(offer.getState()).thenReturn(Offer.State.AVAILABLE);
            availabilityResultHandler.handleResult();
        }
    }
}
