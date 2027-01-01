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

package bisq.core.trade;

import bisq.core.btc.TxFeeEstimationService;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.dao.burningman.DelayedPayoutTxReceiverService;
import bisq.core.dao.governance.param.Param;
import bisq.core.dao.governance.period.PeriodService;
import bisq.core.dao.state.DaoStateService;
import bisq.core.locale.Res;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferFilterService;
import bisq.core.offer.OfferUtil;
import bisq.core.offer.OpenOfferManager;
import bisq.core.offer.TradeKind;
import bisq.core.proto.persistable.CorePersistenceProtoResolver;
import bisq.core.provider.fee.FeeService;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.support.dispute.mediation.mediator.Mediator;
import bisq.core.support.dispute.mediation.mediator.MediatorManager;
import bisq.core.support.dispute.refund.refundagent.RefundAgent;
import bisq.core.support.dispute.refund.refundagent.RefundAgentManager;
import bisq.core.trade.bisq_v1.DumpDelayedPayoutTx;
import bisq.core.trade.bisq_v1.FailedTradesManager;
import bisq.core.trade.bisq_v1.TradeResultHandler;
import bisq.core.trade.bisq_v1.TradeUtil;
import bisq.core.trade.bsq_swap.BsqSwapTradeManager;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.TradeProtocolFactory;
import bisq.core.trade.protocol.bisq_v1.BuyerAsTakerProtocol;
import bisq.core.trade.protocol.bsq_swap.BsqSwapBuyerAsTakerProtocol;
import bisq.core.trade.statistics.ReferralIdService;
import bisq.core.trade.statistics.TradeStatisticsManager;
import bisq.core.user.User;

import bisq.network.p2p.P2PService;

import bisq.common.ClockWatcher;
import bisq.common.crypto.KeyRing;
import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.handlers.ResultHandler;
import bisq.common.persistence.PersistenceManager;

import org.bitcoinj.core.Coin;

import javafx.collections.FXCollections;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import javax.annotation.Nullable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TradeManagerTakeOfferTest {
    private static final long TX_FEE_PER_VBYTE = 10;

    private FeeService feeService;
    private Provider provider;
    private ClosedTradableManager closedTradableManager;
    private BsqSwapTradeManager bsqSwapTradeManager;
    private FailedTradesManager failedTradesManager;
    private OpenOfferManager openOfferManager;
    private TradeManager tradeManager;
    private User user;
    private BtcWalletService btcWalletService;
    private BsqWalletService bsqWalletService;
    private TxFeeEstimationService txFeeEstimationService;
    private Offer offer;
    private ErrorMessageHandler errorMessageHandler;
    private TradeResultHandler<Trade> tradeResultHandler;
    private TradeResultHandler<BsqSwapTrade> bsqSwapTradeResultHandler;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        Res.setup();
        // FeeService keeps the DAO services in static fields that later tests read, so the mock
        // returns no DAO fee parameters, as before any FeeService exists
        DaoStateService daoStateService = mock(DaoStateService.class);
        when(daoStateService.getParamValueAsCoin(any(Param.class), anyInt())).thenReturn(Coin.ZERO);
        feeService = new FeeService(daoStateService, mock(PeriodService.class));
        feeService.updateFeeInfo(TX_FEE_PER_VBYTE, 1);
        provider = mock(Provider.class);
        when(provider.getFeeService()).thenReturn(feeService);
        closedTradableManager = mock(ClosedTradableManager.class);
        bsqSwapTradeManager = mock(BsqSwapTradeManager.class);
        failedTradesManager = mock(FailedTradesManager.class);

        btcWalletService = mock(BtcWalletService.class);
        bsqWalletService = mock(BsqWalletService.class);
        txFeeEstimationService = new TxFeeEstimationService(feeService, btcWalletService, bsqWalletService);

        user = mock(User.class);
        openOfferManager = mock(OpenOfferManager.class);
        tradeManager = spy(new TradeManager(user, mock(KeyRing.class), btcWalletService,
                bsqWalletService, openOfferManager, mock(OfferFilterService.class),
                closedTradableManager,
                bsqSwapTradeManager, failedTradesManager, mock(P2PService.class),
                mock(PriceFeedService.class), mock(DelayedPayoutTxReceiverService.class),
                mock(TradeStatisticsManager.class), mock(TradeUtil.class), mock(MediatorManager.class),
                provider, mock(ClockWatcher.class), mock(PersistenceManager.class),
                mock(ReferralIdService.class), mock(CorePersistenceProtoResolver.class),
                mock(DumpDelayedPayoutTx.class), false));

        offer = mock(Offer.class);
        when(offer.getId()).thenReturn("offerId");
        doReturn(false).when(tradeManager).wasOfferAlreadyUsedInTrade("offerId");
        errorMessageHandler = mock(ErrorMessageHandler.class);
        tradeResultHandler = mock(TradeResultHandler.class);
        bsqSwapTradeResultHandler = mock(TradeResultHandler.class);
    }

    // The taker contacts the maker only up to 2 * 212 vbytes * fee rate, the most that makers up to
    // v1.10.11 accept. The taker averages its fee tx vsize with the 233 vbytes deposit tx, so a fee tx
    // from 617 vbytes on exceeds that.
    // Paying the taker fee in BSQ adds 70 vbytes to the estimate; the check itself
    // does not depend on the fee currency. Both ends of the range scale with the fee rate, and at
    // 2 sat/vbyte the smallest fee, 2 * 233 = 466 sat, is still above the absolute minimum of 424 sat.
    @ParameterizedTest
    @CsvSource({
            "10, 175, true, true",
            "10, 616, true, true",
            "10, 617, true, false",
            "10, 546, false, true",
            "10, 547, false, false",
            "10, 1400, true, false",
            "2, 175, true, true",
            "2, 616, true, true",
            "2, 617, true, false",
            "2, 546, false, true",
            "2, 547, false, false",
            "2, 1400, true, false"
    })
    void takeOfferOnlyContactsMakerWithAcceptedTradeTxFee(long feeRate,
                                                          int feeTxVsize,
                                                          boolean payFeeInBtc,
                                                          boolean acceptedByMaker) throws Exception {
        feeService.updateFeeInfo(feeRate, 1);
        when(btcWalletService.getEstimatedFeeTxVsize(any(), any(), any())).thenReturn(feeTxVsize);
        Coin tradeTxFee = txFeeEstimationService.getEstimatedFeeAndTxVsizeForTaker(Coin.valueOf(1_000_000),
                Coin.valueOf(5_000), payFeeInBtc).first;

        takeOffer(tradeTxFee);

        assertRefusal(acceptedByMaker ? null : "takeOffer.failed.tradeTxFeeTooHigh");
    }

    // The fee is fixed when the screen shows it, so a later change of the fee rate can move it out
    // of the maker's range in both directions.
    @ParameterizedTest
    @CsvSource({
            "5, takeOffer.failed.tradeTxFeeTooHigh",
            "6, ",
            "21, ",
            "22, takeOffer.failed.tradeTxFeeTooLow"
    })
    void feeRateChangeAfterTheEstimateMovesTheTradeTxFeeOutOfTheRange(long feeRateAtTakeOffer,
                                                                      String refusalKey) throws Exception {
        when(btcWalletService.getEstimatedFeeTxVsize(any(), any(), any())).thenReturn(175);
        Coin tradeTxFee = txFeeEstimationService.getEstimatedFeeAndTxVsizeForTaker(Coin.valueOf(1_000_000),
                Coin.valueOf(5_000), true).first;
        assertEquals(2_330, tradeTxFee.value);
        feeService.updateFeeInfo(feeRateAtTakeOffer, 1);

        takeOffer(tradeTxFee);

        assertRefusal(refusalKey);
    }

    // The API states the fee that the maker expects, which is in the range. At 2 sat/vbyte it is the
    // absolute minimum of 424 sat. A provider rate of 1 sat/vbyte is raised to 2, as a fee of 212 sat
    // would be below that minimum.
    @ParameterizedTest
    @CsvSource({
            "1, ",
            "2, ",
            "10, ",
            "100, ",
            "600, "
    })
    void apiTradeTxFeeIsInTheRange(long feeRate, String refusalKey) {
        feeService.updateFeeInfo(feeRate, 1);
        // As TakeOfferModel, which uses a fee tx vsize of 192 vbytes
        Coin apiTradeTxFee = new OfferUtil(null, null, null, null, null, null, null, null)
                .getTxFeeByVsize(feeService.getTxFeePerVbyte(), 192);

        takeOffer(apiTradeTxFee);

        assertRefusal(refusalKey);
    }

    // A fee below the absolute minimum of 424 sat is too low even when it is in the range of the own fee
    // rate, as 423 sat at 2 sat/vbyte. A provider rate of 1 sat/vbyte is raised to 2, so the 233 sat that
    // the desktop would state at 1 sat/vbyte are too low as well. That is a problem of the fee rate, not
    // of the wallet.
    @ParameterizedTest
    @CsvSource({"1, 233", "1, 249", "2, 423"})
    void tradeTxFeeBelowTheAbsoluteMinimumIsTooLow(long feeRate, long tradeTxFee) {
        feeService.updateFeeInfo(feeRate, 1);

        takeOffer(Coin.valueOf(tradeTxFee));

        assertRefusal("takeOffer.failed.tradeTxFeeTooLow");
    }

    // Too many unconfirmed transactions in one of the two wallets block a take
    @ParameterizedTest
    @CsvSource({
            "false, false, false",
            "true, false, true",
            "false, true, true"
    })
    void unconfirmedTransactionsLimitOfEitherWalletCounts(boolean btcLimitHit,
                                                          boolean bsqLimitHit,
                                                          boolean expectedLimitHit) {
        when(btcWalletService.isUnconfirmedTransactionsLimitHit()).thenReturn(btcLimitHit);
        when(bsqWalletService.isUnconfirmedTransactionsLimitHit()).thenReturn(bsqLimitHit);

        assertEquals(expectedLimitHit, tradeManager.isUnconfirmedTransactionsLimitHit());

        tradeManager.checkOfferAvailability(offer, false, mock(ResultHandler.class), errorMessageHandler);

        assertRefusal(expectedLimitHit ? "shared.unconfirmedTransactionsLimitReached" : null);
    }

    // Two takes of one offer can wait for the answer of the maker at the same time. Both have passed the check
    // of the offer at their start. The take whose answer arrives second must not create a second trade with the
    // ID of the offer.
    @Test
    void aTakeCreatesNoTradeForAnOfferWhichWasUsedInATradeWhileTheMakerWasAsked() {
        takeOffer(Coin.valueOf(2_330));
        ResultHandler availabilityAnswer = availabilityAnswer();
        doReturn(true).when(tradeManager).wasOfferAlreadyUsedInTrade("offerId");

        availabilityAnswer.handleResult();

        verify(errorMessageHandler).handleErrorMessage(Res.get("offerbook.warning.offerWasAlreadyUsedInTrade"));
        verify(tradeResultHandler, never()).handleResult(any());
        assertTrue(tradeManager.getObservableList().isEmpty());
    }

    // The check of the offer and the list of the trades are the real ones here. Only the trade protocols are
    // replaced, so that no protocol starts. Both takes pass the check at their start. The answer of the maker for
    // the first take creates its trade, and the answer for the second take arrives after that.
    @Test
    void theSecondOfTwoTakesOfOneOfferWhichWaitForTheMakerCreatesNoTrade() {
        useTheRealCheckOfAUsedOffer();
        stubWhatTheCreationOfABisqV1TradeReads();
        BuyerAsTakerProtocol protocolOfFirstTake = mock(BuyerAsTakerProtocol.class);
        BuyerAsTakerProtocol protocolOfSecondTake = mock(BuyerAsTakerProtocol.class);

        try (MockedStatic<TradeProtocolFactory> factory = mockStatic(TradeProtocolFactory.class)) {
            factory.when(() -> TradeProtocolFactory.getNewTradeProtocol(any()))
                    .thenReturn(protocolOfFirstTake, protocolOfSecondTake);
            takeOffer(Coin.valueOf(2_330));
            takeOffer(Coin.valueOf(2_330));
            ArgumentCaptor<ResultHandler> answers = ArgumentCaptor.forClass(ResultHandler.class);
            verify(offer, times(2)).checkOfferAvailability(any(), answers.capture(), any());
            when(offer.getState()).thenReturn(Offer.State.AVAILABLE);

            answers.getAllValues().get(0).handleResult();
            answers.getAllValues().get(1).handleResult();
        }

        assertEquals(1, tradeManager.getObservableList().size());
        verify(tradeResultHandler).handleResult(tradeManager.getObservableList().get(0));
        verify(protocolOfFirstTake).onTakeOffer();
        verify(protocolOfFirstTake, never()).reset();
        verify(protocolOfSecondTake, never()).onTakeOffer();
        verify(errorMessageHandler).handleErrorMessage(Res.get("offerbook.warning.offerWasAlreadyUsedInTrade"));
    }

    // The nodes of the two traders can apply different bans of dispute agents. A trade with an agent which the taker
    // does not accept would fail in its first step, and the offer could not be taken again.
    @ParameterizedTest
    @CsvSource({
            "true, true, true",
            "false, true, false",
            "true, false, false"
    })
    void aTakeCreatesATradeOnlyWithDisputeAgentsWhichTheNodeAccepts(boolean isMediatorAccepted,
                                                                    boolean isRefundAgentAccepted,
                                                                    boolean isTradeExpected) {
        useTheRealCheckOfAUsedOffer();
        stubWhatTheCreationOfABisqV1TradeReads();
        acceptDisputeAgents(isMediatorAccepted, isRefundAgentAccepted);
        BuyerAsTakerProtocol protocol = mock(BuyerAsTakerProtocol.class);

        try (MockedStatic<TradeProtocolFactory> factory = mockStatic(TradeProtocolFactory.class)) {
            factory.when(() -> TradeProtocolFactory.getNewTradeProtocol(any())).thenReturn(protocol);
            takeOffer(Coin.valueOf(2_330));
            availabilityAnswers(1).get(0).handleResult();

            assertEquals(isTradeExpected ? 1 : 0, tradeManager.getObservableList().size());
            verify(tradeResultHandler, times(isTradeExpected ? 1 : 0)).handleResult(any());
            verify(protocol, times(isTradeExpected ? 1 : 0)).onTakeOffer();
            verify(errorMessageHandler, times(isTradeExpected ? 0 : 1))
                    .handleErrorMessage(Res.get("takeOffer.failed.disputeAgentNotAccepted"));

            if (!isTradeExpected) {
                // The maker selects other agents for the next take
                acceptDisputeAgents(true, true);
                takeOffer(Coin.valueOf(2_330));
                availabilityAnswers(2).get(1).handleResult();
                assertEquals(1, tradeManager.getObservableList().size());
            }
        }
    }

    // New trades can stop while the maker is asked, for example when a security advisory arrives. The first step of the trade
    // would fail then, and the offer could not be taken again after the stop.
    @Test
    void aTakeCreatesNoTradeIfNewTradesHaveStoppedWhileTheMakerWasAsked() {
        useTheRealCheckOfAUsedOffer();
        stubWhatTheCreationOfABisqV1TradeReads();
        BuyerAsTakerProtocol protocol = mock(BuyerAsTakerProtocol.class);

        try (MockedStatic<TradeProtocolFactory> factory = mockStatic(TradeProtocolFactory.class)) {
            factory.when(() -> TradeProtocolFactory.getNewTradeProtocol(any())).thenReturn(protocol);
            takeOffer(Coin.valueOf(2_330));
            when(openOfferManager.getNewTradeStopReason(TradeKind.OTHER)).thenReturn(Optional.of("stop reason"));
            availabilityAnswers(1).get(0).handleResult();

            assertTrue(tradeManager.getObservableList().isEmpty());
            verify(tradeResultHandler, never()).handleResult(any());
            verify(protocol, never()).onTakeOffer();
            verify(errorMessageHandler).handleErrorMessage("stop reason");

            when(openOfferManager.getNewTradeStopReason(TradeKind.OTHER)).thenReturn(Optional.empty());
            takeOffer(Coin.valueOf(2_330));
            availabilityAnswers(2).get(1).handleResult();
            assertEquals(1, tradeManager.getObservableList().size());
        }
    }

    @Test
    void aBsqSwapTakeCreatesNoTradeIfBsqSwapsHaveStoppedWhileTheMakerWasAsked() {
        useTheRealCheckOfAUsedOffer();
        List<BsqSwapBuyerAsTakerProtocol> protocols;

        try (MockedStatic<TradeProtocolFactory> factory = mockStatic(TradeProtocolFactory.class)) {
            protocols = bsqSwapProtocols(factory);
            takeBsqSwapOffer();
            ResultHandler availabilityAnswer = availabilityAnswer();
            when(openOfferManager.getNewTradeStopReason(TradeKind.BSQ_SWAP)).thenReturn(Optional.of("stop reason"));

            availabilityAnswer.handleResult();
        }

        assertTrue(protocols.isEmpty());
        verify(bsqSwapTradeResultHandler, never()).handleResult(any());
        verify(errorMessageHandler).handleErrorMessage("stop reason");
    }

    // The trade of the first take has failed and is in no list any more when the maker answers the second take,
    // as after the user has deleted a failed trade. The check of a used offer does not refuse the second take
    // then. The take creates no trade, as the offer has got a trade protocol since its start.
    @Test
    void aTakeCreatesNoTradeAfterAnotherTakeHasCreatedATradeWhichIsInNoListAnyMore() {
        useTheRealCheckOfAUsedOffer();
        stubWhatTheCreationOfABisqV1TradeReads();
        BuyerAsTakerProtocol protocolOfFirstTake = mock(BuyerAsTakerProtocol.class);
        BuyerAsTakerProtocol protocolOfSecondTake = mock(BuyerAsTakerProtocol.class);

        try (MockedStatic<TradeProtocolFactory> factory = mockStatic(TradeProtocolFactory.class)) {
            factory.when(() -> TradeProtocolFactory.getNewTradeProtocol(any()))
                    .thenReturn(protocolOfFirstTake, protocolOfSecondTake);
            takeOffer(Coin.valueOf(2_330));
            takeOffer(Coin.valueOf(2_330));
            List<ResultHandler> answers = availabilityAnswers(2);

            answers.get(0).handleResult();
            // The failed trades are a mock which keeps nothing
            tradeManager.onMoveInvalidTradeToFailedTrades(tradeManager.getObservableList().get(0));
            assertFalse(tradeManager.wasOfferAlreadyUsedInTrade("offerId"));
            answers.get(1).handleResult();
        }

        assertTrue(tradeManager.getObservableList().isEmpty());
        verify(tradeResultHandler).handleResult(any());
        verify(protocolOfFirstTake, never()).reset();
        verify(protocolOfSecondTake, never()).onTakeOffer();
        verify(errorMessageHandler).handleErrorMessage(Res.get("offerbook.warning.offerWasAlreadyUsedInTrade"));
    }

    @Test
    void aBsqSwapTakeCreatesNoTradeForAnOfferWhichWasUsedInATradeWhileTheMakerWasAsked() {
        tradeManager.onTakeBsqSwapOffer(offer,
                Coin.valueOf(1_000_000),
                TX_FEE_PER_VBYTE,
                1_000,
                1_000,
                false,
                bsqSwapTradeResultHandler,
                errorMessageHandler);
        ResultHandler availabilityAnswer = availabilityAnswer();
        doReturn(true).when(tradeManager).wasOfferAlreadyUsedInTrade("offerId");

        availabilityAnswer.handleResult();

        verify(errorMessageHandler).handleErrorMessage(Res.get("offerbook.warning.offerWasAlreadyUsedInTrade"));
        verify(bsqSwapTradeResultHandler, never()).handleResult(any());
    }

    // The check of the offer and the bookkeeping of the trade protocols are the real ones here. Only the protocols
    // are replaced, so that no swap starts. Both takes pass the check of the offer at their start. The answer of the
    // maker for the first take creates its swap, and the answer for the second take arrives after that.
    @Test
    void theSecondOfTwoBsqSwapTakesOfOneOfferWhichWaitForTheMakerCreatesNoTrade() {
        useTheRealCheckOfAUsedOffer();
        List<BsqSwapBuyerAsTakerProtocol> protocols;

        try (MockedStatic<TradeProtocolFactory> factory = mockStatic(TradeProtocolFactory.class)) {
            protocols = bsqSwapProtocols(factory);
            takeBsqSwapOffer();
            takeBsqSwapOffer();
            List<ResultHandler> answers = availabilityAnswers(2);

            answers.get(0).handleResult();
            answers.get(1).handleResult();
        }

        verify(bsqSwapTradeResultHandler).handleResult(any());
        assertEquals(1, protocols.size());
        verify(protocols.get(0)).onTakeOffer();
        verify(protocols.get(0), never()).reset();
        verify(errorMessageHandler).handleErrorMessage(Res.get("offerbook.warning.offerWasAlreadyUsedInTrade"));
    }

    // A node stores a BSQ swap trade only when the swap has completed. A take which starts while the swap of an
    // earlier take of the offer is on its way is refused before the maker is asked, so that it cannot end that swap.
    // The callers check the offer before they start the take, and refuse it with the reason.
    @Test
    void aBsqSwapTakeIsRefusedWhileASwapOfTheOfferIsOnItsWay() {
        useTheRealCheckOfAUsedOffer();
        List<BsqSwapBuyerAsTakerProtocol> protocols;

        try (MockedStatic<TradeProtocolFactory> factory = mockStatic(TradeProtocolFactory.class)) {
            protocols = bsqSwapProtocols(factory);
            takeBsqSwapOffer();
            availabilityAnswers(1).get(0).handleResult();

            assertTrue(tradeManager.wasOfferAlreadyUsedInTrade("offerId"));
            assertThrows(IllegalArgumentException.class, this::takeBsqSwapOffer);
        }

        verify(offer).checkOfferAvailability(any(), any(), any());
        assertEquals(1, protocols.size());
        verify(protocols.get(0), never()).reset();
    }

    // A node keeps no trade of a swap which has failed, and the offer of such a swap can be taken again today.
    // The offer still has the trade protocol of the failed swap. The second check does not refuse the take for
    // that protocol, as the offer had it when the take started. The new trade resets it.
    @Test
    void aBsqSwapOfferCanBeTakenAgainAfterASwapWhichHasFailed() {
        useTheRealCheckOfAUsedOffer();
        List<BsqSwapBuyerAsTakerProtocol> protocols;

        try (MockedStatic<TradeProtocolFactory> factory = mockStatic(TradeProtocolFactory.class)) {
            protocols = bsqSwapProtocols(factory);
            takeBsqSwapOffer();
            availabilityAnswers(1).get(0).handleResult();
            BsqSwapTrade tradeOfFirstTake = (BsqSwapTrade) protocols.get(0).getTradeModel();
            tradeOfFirstTake.setErrorMessage("The swap has failed");
            assertTrue(tradeOfFirstTake.hasFailed());
            assertFalse(tradeManager.wasOfferAlreadyUsedInTrade("offerId"));

            takeBsqSwapOffer();
            availabilityAnswers(2).get(1).handleResult();
        }

        verify(bsqSwapTradeResultHandler, times(2)).handleResult(any());
        verify(protocols.get(0)).reset();
        verify(protocols.get(1)).onTakeOffer();
        verify(errorMessageHandler, never()).handleErrorMessage(anyString());
    }

    // The swap of the first of two waiting takes fails before the maker answers the second take. The second check
    // refuses the second take, as the offer has got a trade protocol since its start.
    @Test
    void aBsqSwapTakeCreatesNoTradeAfterAnotherTakeHasCreatedASwapWhichHasFailedSinceItsStart() {
        useTheRealCheckOfAUsedOffer();
        List<BsqSwapBuyerAsTakerProtocol> protocols;

        try (MockedStatic<TradeProtocolFactory> factory = mockStatic(TradeProtocolFactory.class)) {
            protocols = bsqSwapProtocols(factory);
            takeBsqSwapOffer();
            takeBsqSwapOffer();
            List<ResultHandler> answers = availabilityAnswers(2);

            answers.get(0).handleResult();
            protocols.get(0).getTradeModel().setErrorMessage("The swap has failed");
            assertFalse(tradeManager.wasOfferAlreadyUsedInTrade("offerId"));
            answers.get(1).handleResult();
        }

        verify(bsqSwapTradeResultHandler).handleResult(any());
        assertEquals(1, protocols.size());
        verify(protocols.get(0), never()).reset();
        verify(errorMessageHandler).handleErrorMessage(Res.get("offerbook.warning.offerWasAlreadyUsedInTrade"));
    }

    // The trade protocols of the BSQ swaps which the trade manager creates, in the order of their creation. Each one
    // returns its trade.
    private static List<BsqSwapBuyerAsTakerProtocol> bsqSwapProtocols(MockedStatic<TradeProtocolFactory> factory) {
        List<BsqSwapBuyerAsTakerProtocol> protocols = new ArrayList<>();
        factory.when(() -> TradeProtocolFactory.getNewTradeProtocol(any())).thenAnswer(invocation -> {
            BsqSwapBuyerAsTakerProtocol protocol = mock(BsqSwapBuyerAsTakerProtocol.class);
            doReturn(invocation.getArgument(0)).when(protocol).getTradeModel();
            protocols.add(protocol);
            return protocol;
        });
        return protocols;
    }

    private void useTheRealCheckOfAUsedOffer() {
        doCallRealMethod().when(tradeManager).wasOfferAlreadyUsedInTrade("offerId");
        when(bsqSwapTradeManager.getObservableList()).thenReturn(FXCollections.observableArrayList());
        when(failedTradesManager.getObservableList()).thenReturn(FXCollections.observableArrayList());
        when(closedTradableManager.getObservableList()).thenReturn(FXCollections.observableArrayList());
    }

    private void stubWhatTheCreationOfABisqV1TradeReads() {
        when(provider.getUser()).thenReturn(mock(User.class));
        when(provider.getKeyRing()).thenReturn(mock(KeyRing.class));
        MediatorManager mediatorManager = mock(MediatorManager.class);
        when(mediatorManager.getDisputeAgentByNodeAddress(any())).thenReturn(Optional.empty());
        when(provider.getMediatorManager()).thenReturn(mediatorManager);
        RefundAgentManager refundAgentManager = mock(RefundAgentManager.class);
        when(provider.getRefundAgentManager()).thenReturn(refundAgentManager);
        acceptDisputeAgents(true, true);
    }

    private void acceptDisputeAgents(boolean isMediatorAccepted, boolean isRefundAgentAccepted) {
        when(user.getAcceptedMediatorByAddress(any())).thenReturn(isMediatorAccepted ? mock(Mediator.class) : null);
        RefundAgentManager refundAgentManager = provider.getRefundAgentManager();
        when(refundAgentManager.getDisputeAgentByNodeAddress(any()))
                .thenReturn(isRefundAgentAccepted ? Optional.of(mock(RefundAgent.class)) : Optional.empty());
    }

    private void takeBsqSwapOffer() {
        when(offer.isBsqSwapOffer()).thenReturn(true);
        tradeManager.onTakeBsqSwapOffer(offer,
                Coin.valueOf(1_000_000),
                TX_FEE_PER_VBYTE,
                1_000,
                1_000,
                false,
                bsqSwapTradeResultHandler,
                errorMessageHandler);
    }

    // The handlers which the trade manager has passed to the availability requests of the offer, in the order of
    // the takes, each with the answer that the offer is available
    private List<ResultHandler> availabilityAnswers(int takes) {
        ArgumentCaptor<ResultHandler> resultHandlers = ArgumentCaptor.forClass(ResultHandler.class);
        verify(offer, times(takes)).checkOfferAvailability(any(), resultHandlers.capture(), any());
        when(offer.getState()).thenReturn(Offer.State.AVAILABLE);
        return resultHandlers.getAllValues();
    }

    // The handler which the trade manager has passed to the availability request of the offer, with the answer
    // that the offer is available
    private ResultHandler availabilityAnswer() {
        ArgumentCaptor<ResultHandler> resultHandler = ArgumentCaptor.forClass(ResultHandler.class);
        verify(offer).checkOfferAvailability(any(), resultHandler.capture(), any());
        when(offer.getState()).thenReturn(Offer.State.AVAILABLE);
        return resultHandler.getValue();
    }

    private void assertRefusal(@Nullable String refusalKey) {
        if (refusalKey == null) {
            verify(offer).checkOfferAvailability(any(), any(), any());
            verify(errorMessageHandler, never()).handleErrorMessage(anyString());
        } else {
            verify(errorMessageHandler).handleErrorMessage(Res.get(refusalKey));
            verify(offer, never()).checkOfferAvailability(any(), any(), any());
            assertTrue(tradeManager.getObservableList().isEmpty());
        }
    }

    private void takeOffer(Coin tradeTxFee) {
        tradeManager.onTakeOffer(Coin.valueOf(1_000_000),
                tradeTxFee,
                Coin.valueOf(5_000),
                true,
                1,
                Coin.valueOf(1_200_000),
                offer,
                "paymentAccountId",
                true,
                false,
                tradeResultHandler,
                errorMessageHandler);
    }
}
