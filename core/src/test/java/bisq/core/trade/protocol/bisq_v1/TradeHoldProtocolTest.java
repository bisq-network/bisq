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

package bisq.core.trade.protocol.bisq_v1;

import bisq.core.btc.listeners.AddressConfidenceListener;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.TradeWalletService;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.offer.Offer;
import bisq.core.offer.TradeKind;
import bisq.core.payment.payload.PaymentAccountPayload;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.testutil.ManualTimer;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.SellerDepositTxService;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.TradeModel;
import bisq.core.trade.model.bisq_v1.BuyerAsMakerTrade;
import bisq.core.trade.model.bisq_v1.BuyerAsTakerTrade;
import bisq.core.trade.model.bisq_v1.Contract;
import bisq.core.trade.model.bisq_v1.SellerAsMakerTrade;
import bisq.core.trade.model.bisq_v1.SellerAsTakerTrade;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.FluentProtocol;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.TradeMessage;
import bisq.core.trade.protocol.TradeProtocol;
import bisq.core.trade.protocol.TradeTaskRunner;
import bisq.core.trade.protocol.bisq_v1.messages.CounterCurrencyTransferStartedMessage;
import bisq.core.trade.protocol.bisq_v1.messages.DelayedPayoutTxSignatureRequest;
import bisq.core.trade.protocol.bisq_v1.messages.DelayedPayoutTxSignatureResponse;
import bisq.core.trade.protocol.bisq_v1.messages.DepositTxAndDelayedPayoutTxMessage;
import bisq.core.trade.protocol.bisq_v1.messages.DepositTxMessage;
import bisq.core.trade.protocol.bisq_v1.messages.InputsForDepositTxRequest;
import bisq.core.trade.protocol.bisq_v1.messages.InputsForDepositTxResponse;
import bisq.core.trade.protocol.bisq_v1.messages.MediatedPayoutTxPublishedMessage;
import bisq.core.trade.protocol.bisq_v1.messages.MediatedPayoutTxSignatureMessage;
import bisq.core.trade.protocol.bisq_v1.messages.PayoutTxPublishedMessage;
import bisq.core.trade.protocol.bisq_v1.messages.PeerPublishedDelayedPayoutTxMessage;
import bisq.core.trade.protocol.bisq_v1.messages.ShareBuyerPaymentAccountMessage;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.protocol.bisq_v1.model.TradingPeer;
import bisq.core.trade.protocol.bisq_v1.tasks.ApplyFilter;
import bisq.core.trade.protocol.bisq_v1.tasks.VerifyPeersAccountAgeWitness;
import bisq.core.trade.protocol.bisq_v1.tasks.EnforceFilterVersion;
import bisq.core.trade.protocol.bisq_v1.tasks.arbitration.PublishedDelayedPayoutTx;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerAddsDepositTxToWallet;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerProcessDelayedPayoutTxSignatureRequest;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerProcessDepositTxAndDelayedPayoutTxMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerProcessPayoutTxPublishedMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerSendCounterCurrencyTransferStartedMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerSendsShareBuyerPaymentAccountMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerSetupPayoutTxListener;
import bisq.core.trade.protocol.bisq_v1.tasks.buyer.BuyerVerifiesFinalDelayedPayoutTx;
import bisq.core.trade.protocol.bisq_v1.tasks.mediation.SignMediatedPayoutTx;
import bisq.core.trade.protocol.bisq_v1.tasks.seller.SellerProcessCounterCurrencyTransferStartedMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.seller.SellerProcessDelayedPayoutTxSignatureResponse;
import bisq.core.trade.protocol.bisq_v1.tasks.seller.SellerProcessShareBuyerPaymentAccountMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.seller.SellerPublishesDepositTx;
import bisq.core.trade.protocol.bisq_v1.tasks.seller.SellerSendsDepositTxAndDelayedPayoutTxMessage;
import bisq.core.trade.protocol.bisq_v1.tasks.seller.SellerSignAndFinalizePayoutTx;
import bisq.core.trade.protocol.bisq_v1.tasks.seller_as_maker.SellerAsMakerProcessDepositTxMessage;

import bisq.network.p2p.DecryptedMessageWithPubKey;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.mailbox.MailboxMessageService;

import bisq.common.FrameRateTimer;
import bisq.common.UserThread;
import bisq.common.taskrunner.Task;

import javafx.collections.FXCollections;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.script.ScriptBuilder;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Which steps of a running trade a hold stops, and which run once it has ended, in each role. The protocols record
 * their tasks instead of running them.
 */
class TradeHoldProtocolTest {
    private static final String TRADE_ID = "trade-id";
    private static final NodeAddress PEER = new NodeAddress("peer.onion:9999");
    private static final NodeAddress MEDIATOR = new NodeAddress("mediator.onion:9999");
    private static final NodeAddress REFUND_AGENT = new NodeAddress("refundagent.onion:9999");

    private static final NodeAddress OTHER_ADDRESS_OF_PEER = new NodeAddress("other.onion:9999");
    private static final NodeAddress FIRST_ADDRESS_OF_PEER = new NodeAddress("first.onion:9999");

    private enum Ban {
        ADDRESS_OF_CONTRACT,
        OFFER,
        ACCOUNT,
        CURRENCY,
        PAYMENT_METHOD
    }

    private enum Role {
        BUYER_AS_MAKER,
        BUYER_AS_TAKER,
        SELLER_AS_MAKER,
        SELLER_AS_TAKER;

        boolean isBuyer() {
            return this == BUYER_AS_MAKER || this == BUYER_AS_TAKER;
        }
    }

    private final FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
    private final ProcessModel processModel = mock(ProcessModel.class);
    private final Offer offer = mock(Offer.class);
    private final List<Class<? extends Task<TradeModel>>> executedTasks = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();
    private TradeTaskRunner lastTaskRunner;
    private boolean isTimeoutRunning = true;
    private Trade trade;
    private DisputeProtocol protocol;

    @BeforeEach
    void setUp() {
        Res.setup();
        UserThread.setTimerClass(ManualTimer.class);
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.getMailboxMessageService()).thenReturn(mock(MailboxMessageService.class));
        when(processModel.getP2PService()).thenReturn(p2PService);
        when(processModel.getProvider()).thenReturn(mock(Provider.class));
        when(processModel.getFilterPolicyService()).thenReturn(filterPolicyService);
        TradeManager tradeManager = mock(TradeManager.class);
        when(tradeManager.getSellerDepositTxService()).thenReturn(new SellerDepositTxService());
        when(processModel.getTradeManager()).thenReturn(tradeManager);
        when(processModel.getTradePeer()).thenReturn(mock(TradingPeer.class));
        when(processModel.getOfferId()).thenReturn(TRADE_ID);
        when(offer.getCurrencyCode()).thenReturn("EUR");
        when(offer.isFiatOffer()).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        UserThread.setTimerClass(FrameRateTimer.class);
        ManualTimer.clear();
    }

    // A new message needs a decision: is it a step of the peer, which the node records, or does its handler move the
    // take offer process forward?
    @Test
    void eachMessageIsClassified() throws Exception {
        Set<Class<?>> held = Set.of(DepositTxMessage.class,
                DelayedPayoutTxSignatureRequest.class,
                DelayedPayoutTxSignatureResponse.class);
        Set<Class<?>> processed = Set.of(InputsForDepositTxRequest.class,
                InputsForDepositTxResponse.class,
                DepositTxAndDelayedPayoutTxMessage.class,
                ShareBuyerPaymentAccountMessage.class,
                CounterCurrencyTransferStartedMessage.class,
                PayoutTxPublishedMessage.class,
                MediatedPayoutTxSignatureMessage.class,
                MediatedPayoutTxPublishedMessage.class,
                PeerPublishedDelayedPayoutTxMessage.class);

        Set<Class<?>> all = Stream.concat(held.stream(), processed.stream()).collect(Collectors.toSet());
        assertEquals(all, findMessageClasses());
        held.forEach(message -> assertTrue(DisputeProtocol.isHeldDuringHold(mockMessage(message)), message.getName()));
        processed.forEach(message ->
                assertFalse(DisputeProtocol.isHeldDuringHold(mockMessage(message)), message.getName()));
    }

    @ParameterizedTest
    @EnumSource(Role.class)
    void aStepOfTheTakeOfferProcessWaitsAndContinuesAfterTheHold(Role role) {
        createProtocol(role, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        setPaused(true);
        TradeMessage message = mockMessage(role.isBuyer() ?
                DelayedPayoutTxSignatureRequest.class :
                DelayedPayoutTxSignatureResponse.class);
        Class<?> task = role.isBuyer() ?
                BuyerProcessDelayedPayoutTxSignatureRequest.class :
                SellerProcessDelayedPayoutTxSignatureResponse.class;

        receive(message);
        assertEquals(List.of(), executedTasks);

        setPaused(false);
        assertTrue(executedTasks.contains(task), executedTasks.toString());

        executedTasks.clear();
        protocol.onPolicyChanged();
        assertEquals(List.of(), executedTasks);
    }

    // The answer to a security advisory can end the hold or bring another reason. An error of the trade itself stays.
    @Test
    void theErrorFollowsTheReasonOfTheHold() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        when(trade.isHoldError()).thenReturn(true);
        when(filterPolicyService.isTradingDisabled()).thenReturn(true);
        protocol.onPolicyChanged();
        verify(trade).setHoldError(Res.get("trade.hold.UPDATE_REQUIRED"));

        when(filterPolicyService.isTradingDisabled()).thenReturn(false);
        protocol.onPolicyChanged();
        verify(trade).setHoldError(null);

        when(trade.isHoldError()).thenReturn(false);
        when(trade.getErrorMessage()).thenReturn("Timeout reached.");
        protocol.onPolicyChanged();
        verify(trade, times(2)).setHoldError(any());
    }

    @Test
    void theHoldIsRecordedAtTheStartAndAtEachChange() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        protocol.onInitialized();
        verify(trade).recordHold(anyLong());
        verify(processModel.getTradeManager(), never()).requestPersistence();

        when(trade.recordHold(anyLong())).thenReturn(true);
        protocol.onPolicyChanged();
        verify(processModel.getTradeManager()).requestPersistence();
    }

    // The payment account of the buyer can be banned already when the seller gets it
    @Test
    void theHoldIsRecordedOnceTheSellerKnowsTheAccountOfTheBuyer() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);

        receive(mockMessage(ShareBuyerPaymentAccountMessage.class));

        verify(trade).recordHold(anyLong());
    }

    @Test
    void aStartKeepsTheErrorOfTheTrade() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        when(processModel.getFinalizedDepositTx()).thenReturn(new byte[]{1});
        when(trade.getDelayedPayoutTxBytes()).thenReturn(new byte[]{1});
        when(trade.getErrorMessage()).thenReturn("Timeout reached.");

        protocol.onInitialized();
        verify(trade, never()).setHoldError(any());

        // Without it, the user could not move the trade to the failed trades after the hold
        setPaused(true);
        protocol.onInitialized();
        verify(trade, never()).setHoldError(any());
    }

    // The buyer gets the request to pay only for a trade whose seller account has passed the bans
    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"BUYER_AS_MAKER", "BUYER_AS_TAKER"})
    void afterARestartTheCheckedAccountOfTheSellerStaysChecked(Role role) {
        createProtocol(role, Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        protocol.onInitialized();
        verify(trade, never()).setSellerPaymentAccountScreened(anyBoolean());

        when(processModel.getTradePeer().getPaymentAccountPayload()).thenReturn(mock(PaymentAccountPayload.class));
        when(trade.hasFailed()).thenReturn(true);
        protocol.onInitialized();
        verify(trade, never()).setSellerPaymentAccountScreened(anyBoolean());

        when(trade.hasFailed()).thenReturn(false);
        protocol.onInitialized();
        verify(trade).setSellerPaymentAccountScreened(true);
    }

    // The buyer has the deposit tx and can publish it on its own
    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"SELLER_AS_MAKER", "SELLER_AS_TAKER"})
    void afterARestartDuringAHoldTheSellerWatchesTheDepositTx(Role role) {
        createProtocol(role, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        BtcWalletService btcWalletService = mockFinalizedDepositTx();
        setPaused(true);

        protocol.onInitialized();

        assertEquals(List.of(), executedTasks);
        verify(btcWalletService).addAddressConfidenceListener(any(AddressConfidenceListener.class));
        verify(trade).setHoldError(Res.get("trade.hold.SECURITY_ADVISORY_WAITS"));
    }

    // The seller of an altcoin trade has failed as the buyer has not confirmed the message with the deposit tx, but the
    // buyer can get it later from its mailbox. The seller does not publish the deposit, so no hold keeps it back.
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theSellerOfAnAltcoinTradeOnlyWatchesTheDepositTxAfterARestart(boolean isPaused) {
        when(offer.isFiatOffer()).thenReturn(false);
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        BtcWalletService btcWalletService = mockFinalizedDepositTx();
        setPaused(isPaused);

        protocol.onInitialized();

        assertEquals(List.of(), executedTasks);
        verify(btcWalletService).addAddressConfidenceListener(any(AddressConfidenceListener.class));
        verify(trade, never()).setHoldError(any());
    }

    private BtcWalletService mockFinalizedDepositTx() {
        Transaction depositTx = new Transaction(MainNetParams.get());
        depositTx.addOutput(Coin.valueOf(10_000),
                ScriptBuilder.createP2WPKHOutputScript(new ECKey().getPubKeyHash()));
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        when(btcWalletService.getParams()).thenReturn(MainNetParams.get());
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(processModel.getTradeWalletService()).thenReturn(mock(TradeWalletService.class));
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getFinalizedDepositTx()).thenReturn(new byte[]{1});
        when(trade.getDelayedPayoutTxBytes()).thenReturn(new byte[]{1});
        return btcWalletService;
    }

    // The step which has waited also starts those which follow, so a second start would send the message twice
    @Test
    void theSellerSendsTheDepositTxOnceAfterTheHold() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        setPaused(true);
        receive(mockMessage(DelayedPayoutTxSignatureResponse.class));
        when(processModel.getFinalizedDepositTx()).thenReturn(new byte[]{1});
        when(trade.getDelayedPayoutTxBytes()).thenReturn(new byte[]{1});

        setPaused(false);

        assertEquals(1, Collections.frequency(executedTasks, SellerSendsDepositTxAndDelayedPayoutTxMessage.class));
    }

    @Test
    void theDepositTxOfTheTakerWaits() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        setPaused(true);

        receive(mockMessage(DepositTxMessage.class));
        assertEquals(List.of(), executedTasks);

        setPaused(false);
        assertTrue(executedTasks.contains(SellerAsMakerProcessDepositTxMessage.class));
    }

    // The maker cannot answer the step of the taker before it has run, so such a message is out of order
    @Test
    void aMessageDuringAHoldDoesNotReplaceTheWaitingStepOfTheTaker() {
        createProtocol(Role.BUYER_AS_TAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        setPaused(true);
        List<List<Class<? extends Task<TradeModel>>>> tasksAtContinuation = new ArrayList<>();
        assertTrue(((DisputeProtocol) protocol)
                .holdContinuation(() -> tasksAtContinuation.add(List.copyOf(executedTasks))));

        receive(mockMessage(DelayedPayoutTxSignatureRequest.class));
        assertEquals(List.of(), tasksAtContinuation);

        setPaused(false);
        // The step of the taker runs once, and before the message
        assertEquals(List.of(List.of()), tasksAtContinuation);
        assertTrue(executedTasks.contains(BuyerProcessDelayedPayoutTxSignatureRequest.class), executedTasks.toString());
    }

    // A failed step ends the take offer process. This test uses the real timeout, which the failure stops.
    @Test
    void aMessageDoesNotContinueTheTakeOfferProcessAfterTheWaitingStepOfTheTakerHasFailed() {
        BuyerAsTakerTrade buyerAsTakerTrade = mockTrade(BuyerAsTakerTrade.class, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        var takerProtocol = new BuyerAsTakerProtocol(buyerAsTakerTrade) {
            @Override
            protected FluentProtocol expect(FluentProtocol.Condition condition) {
                return record(this, condition);
            }

            void startTakeOfferTimeout() {
                startTimeout(120);
            }

            void failTakeOffer() {
                handleTaskRunnerFault(TakerEvent.TAKE_OFFER, "The step has failed");
            }
        };
        protocol = takerProtocol;
        takerProtocol.startTakeOfferTimeout();
        setPaused(true);
        List<String> failedSteps = new ArrayList<>();
        assertTrue(takerProtocol.holdContinuation(() -> {
            failedSteps.add("step of the taker");
            takerProtocol.failTakeOffer();
        }));
        receive(mockMessage(DelayedPayoutTxSignatureRequest.class));

        setPaused(false);

        assertEquals(List.of("step of the taker"), failedSteps);
        assertTrue(ManualTimer.latest().isStopped());
        assertEquals(List.of(), executedTasks);
    }

    // The peer has given up as well
    @Test
    void aStepOfTheTakeOfferProcessDoesNotContinueAfterTheTimeout() {
        createProtocol(Role.BUYER_AS_MAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        setPaused(true);
        receive(mockMessage(DelayedPayoutTxSignatureRequest.class));

        isTimeoutRunning = false;
        setPaused(false);

        assertEquals(List.of(), executedTasks);
    }

    // Before the taker pays its fee, a stop of new trades ends the trade
    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"BUYER_AS_TAKER", "SELLER_AS_TAKER"})
    void theTakerChecksTheStopOfNewTradesAgainBeforeItsFee(Role role) {
        createProtocol(role, Trade.State.PREPARATION);

        receive(mockMessage(InputsForDepositTxResponse.class));

        assertEquals(EnforceFilterVersion.class, executedTasks.get(0));
    }

    // The peer does not send a message again which has arrived
    @Test
    void whatThePeerHasDoneIsRecordedDuringAHold() {
        createProtocol(Role.BUYER_AS_TAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        setPaused(true);
        receive(mockMessage(DepositTxAndDelayedPayoutTxMessage.class));
        assertTrue(executedTasks.contains(BuyerProcessDepositTxAndDelayedPayoutTxMessage.class));

        createProtocol(Role.SELLER_AS_MAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        receive(mockMessage(ShareBuyerPaymentAccountMessage.class));
        assertTrue(executedTasks.contains(SellerProcessShareBuyerPaymentAccountMessage.class));

        createProtocol(Role.SELLER_AS_TAKER, Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        when(trade.getDepositTx()).thenReturn(mock(Transaction.class));
        receive(mockMessage(CounterCurrencyTransferStartedMessage.class));
        assertTrue(executedTasks.contains(SellerProcessCounterCurrencyTransferStartedMessage.class));

        createProtocol(Role.BUYER_AS_MAKER, Trade.State.BUYER_SAW_ARRIVED_FIAT_PAYMENT_INITIATED_MSG);
        when(trade.getDepositTx()).thenReturn(mock(Transaction.class));
        receive(mockMessage(PayoutTxPublishedMessage.class));
        assertEquals(List.of(BuyerProcessPayoutTxPublishedMessage.class), executedTasks);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"BUYER_AS_MAKER", "BUYER_AS_TAKER"})
    void theBuyerCannotReportThePaymentDuringAHold(Role role) {
        createProtocol(role, Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        setPaused(true);

        onPaymentStarted();
        assertEquals(List.of(), executedTasks);
        assertEquals(List.of(Res.get("trade.hold.SECURITY_ADVISORY_WAITS") + " " + Res.get("trade.hold.doNotPay")), errors);
        verify(trade, never()).setState(any());

        setPaused(false);
        assertEquals(List.of(), executedTasks);
        onPaymentStarted();
        lastTaskRunner.run();
        assertTrue(executedTasks.contains(BuyerSendCounterCurrencyTransferStartedMessage.class));
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"BUYER_AS_MAKER", "BUYER_AS_TAKER"})
    void theBuyerCannotReportThePaymentAgainDuringAHold(Role role) {
        createProtocol(role, Trade.State.BUYER_SEND_FAILED_FIAT_PAYMENT_INITIATED_MSG);
        when(trade.isFiatSent()).thenReturn(true);
        setPaused(true);

        ((BuyerProtocol) protocol).retryPaymentStarted(() -> {
        }, errors::add);

        assertEquals(List.of(), executedTasks);
        assertEquals(List.of(Res.get("trade.hold.SECURITY_ADVISORY_WAITS")), errors);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"SELLER_AS_MAKER", "SELLER_AS_TAKER"})
    void theSellerCannotReleaseTheBitcoinDuringAHold(Role role) {
        createProtocol(role, Trade.State.SELLER_RECEIVED_FIAT_PAYMENT_INITIATED_MSG);
        setPaused(true);

        onPaymentReceived();
        assertEquals(List.of(), executedTasks);
        assertEquals(List.of(Res.get("trade.hold.SECURITY_ADVISORY_WAITS")), errors);
        verify(trade, never()).setState(any());

        setPaused(false);
        onPaymentReceived();
        assertTrue(executedTasks.contains(SellerSignAndFinalizePayoutTx.class));
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"BUYER_AS_MAKER", "BUYER_AS_TAKER"})
    void afterARestartTheBuyerReportsThePaymentAgainOnlyAfterTheHold(Role role) {
        createProtocol(role, Trade.State.BUYER_SEND_FAILED_FIAT_PAYMENT_INITIATED_MSG);
        setPaused(true);

        protocol.onInitialized();
        // The node goes on to watch what the peer does
        assertEquals(List.of(BuyerSetupPayoutTxListener.class), executedTasks);

        executedTasks.clear();
        setPaused(false);
        assertEquals(List.of(BuyerSendCounterCurrencyTransferStartedMessage.class), executedTasks);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"SELLER_AS_MAKER", "SELLER_AS_TAKER"})
    void afterARestartTheSellerPublishesTheDepositOnlyAfterTheHold(Role role) {
        createProtocol(role, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        when(processModel.getFinalizedDepositTx()).thenReturn(new byte[]{1});
        when(trade.getDelayedPayoutTxBytes()).thenReturn(new byte[]{1});
        setPaused(true);

        protocol.onInitialized();
        assertEquals(List.of(), executedTasks);
        verify(trade).setHoldError(Res.get("trade.hold.SECURITY_ADVISORY_WAITS"));

        setPaused(false);
        assertTrue(executedTasks.contains(SellerPublishesDepositTx.class));
    }

    @ParameterizedTest
    @EnumSource(Role.class)
    void aDisputeGoesOnWhileASecurityAdvisoryWaits(Role role) {
        createProtocol(role, Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        when(trade.getDelayedPayoutTx()).thenReturn(mock(Transaction.class));
        setPaused(true);

        protocol.onAcceptMediationResult(() -> {
        }, errors::add);
        assertTrue(executedTasks.contains(SignMediatedPayoutTx.class));

        executedTasks.clear();
        protocol.onFinalizeMediationResultPayout(() -> {
        }, errors::add);
        assertTrue(executedTasks.contains(SignMediatedPayoutTx.class));

        protocol.onPublishDelayedPayoutTx(() -> {
        }, errors::add);
        assertTrue(executedTasks.contains(PublishedDelayedPayoutTx.class));
        assertEquals(List.of(), errors);
    }

    // Accepting the result gives the peer our signature, with which it can publish the payout
    @ParameterizedTest
    @EnumSource(value = Ban.class, mode = EnumSource.Mode.EXCLUDE,
            names = {"CURRENCY", "PAYMENT_METHOD"})
    void aBanOfThePeerHoldsTheMediatedPayout(Ban ban) {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        PaymentAccountPayload account = setUpBannableTrade();

        setBanned(ban, account, true);
        acceptMediationResult();
        assertEquals(List.of(), executedTasks);
        assertEquals(List.of(Res.get("trade.hold.BANNED"), Res.get("trade.hold.BANNED")), errors);

        // The arbitration is the way out
        when(trade.getDelayedPayoutTx()).thenReturn(mock(Transaction.class));
        protocol.onPublishDelayedPayoutTx(() -> {
        }, errors::add);
        assertTrue(executedTasks.contains(PublishedDelayedPayoutTx.class));

        executedTasks.clear();
        setBanned(ban, account, false);
        acceptMediationResult();
        assertEquals(2, Collections.frequency(executedTasks, SignMediatedPayoutTx.class));
    }

    // The mediated payout uses neither of them
    @ParameterizedTest
    @EnumSource(value = Ban.class, names = {"CURRENCY", "PAYMENT_METHOD"})
    void aBanOfTheMarketDoesNotHoldTheMediatedPayout(Ban ban) {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        setBanned(ban, setUpBannableTrade(), true);
        assertTrue(trade.getHold().isPresent());

        acceptMediationResult();

        assertEquals(List.of(), errors);
        assertTrue(executedTasks.contains(SignMediatedPayoutTx.class));
    }

    @Test
    void aRequiredUpdateHoldsTheMediatedPayout() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        when(filterPolicyService.isTradingDisabled()).thenReturn(true);

        acceptMediationResult();

        assertEquals(List.of(), executedTasks);
        assertEquals(List.of(Res.get("trade.hold.UPDATE_REQUIRED"), Res.get("trade.hold.UPDATE_REQUIRED")), errors);
    }

    @Test
    void aStopOnAllVersionsHoldsTheMediatedPayout() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        when(filterPolicyService.isTradingDisabled()).thenReturn(true);
        when(filterPolicyService.isTradingDisabledOnAllVersions()).thenReturn(true);

        acceptMediationResult();

        assertEquals(List.of(), executedTasks);
        assertEquals(List.of(Res.get("trade.hold.TRADING_STOPPED"), Res.get("trade.hold.TRADING_STOPPED")), errors);
    }

    // The result can be the one of somebody else who has the key of the mediator
    @Test
    void aBanOfTheMediatorHoldsOnlyTheAcceptanceOfItsResult() {
        createProtocol(Role.BUYER_AS_TAKER, Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        setBannableAgents();
        when(filterPolicyService.isMediatorBanned(MEDIATOR)).thenReturn(true);
        assertEquals(java.util.Optional.empty(), trade.getHold());

        acceptMediationResult();
        assertEquals(List.of(), executedTasks);
        assertEquals(List.of(Res.get("trade.hold.MEDIATOR_BANNED"), Res.get("trade.hold.MEDIATOR_BANNED")), errors);

        // The peer has the signature of the user already
        ProcessModel processModel = trade.getProcessModel();
        when(processModel.getMediatedPayoutTxSignature()).thenReturn(new byte[]{1});
        assertEquals(java.util.Optional.empty(), trade.getHoldOfMediatedPayout());
    }

    @Test
    void aBanOfTheRefundAgentHoldsOnlyTheDelayedPayout() {
        createProtocol(Role.BUYER_AS_TAKER, Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        setBannableAgents();
        when(trade.getDelayedPayoutTx()).thenReturn(mock(Transaction.class));
        when(filterPolicyService.isRefundAgentBanned(REFUND_AGENT)).thenReturn(true);

        protocol.onPublishDelayedPayoutTx(() -> {
        }, errors::add);
        assertEquals(List.of(), executedTasks);
        assertEquals(List.of(Res.get("trade.suspendedAgent.refundAgent")), errors);
        assertEquals(java.util.Optional.empty(), trade.getHold());
        assertEquals(java.util.Optional.empty(), trade.getHoldOfMediatedPayout());

        when(filterPolicyService.isRefundAgentBanned(REFUND_AGENT)).thenReturn(false);
        protocol.onPublishDelayedPayoutTx(() -> {
        }, errors::add);
        assertTrue(executedTasks.contains(PublishedDelayedPayoutTx.class));
    }

    // Nothing is left to hold
    @Test
    void aPublishedPayoutEndsTheHoldOfTheMediatedPayout() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        setBanned(Ban.OFFER, setUpBannableTrade(), true);
        assertEquals(java.util.Optional.of(TradeHold.BANNED), trade.getHoldOfMediatedPayout());

        when(trade.isPayoutPublished()).thenReturn(true);

        assertEquals(java.util.Optional.empty(), trade.getHoldOfMediatedPayout());
    }

    // Each ban also counts after the deposit, and its end lets the trade continue
    @ParameterizedTest
    @EnumSource(Ban.class)
    void aBanHoldsTheTradeUntilItEnds(Ban ban) {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.SELLER_RECEIVED_FIAT_PAYMENT_INITIATED_MSG);
        PaymentAccountPayload account = setUpBannableTrade();
        assertTrue(trade.getHold().isEmpty());

        setBanned(ban, account, true);
        onPaymentReceived();
        assertEquals(List.of(), executedTasks);
        assertEquals(List.of(Res.get("trade.hold.BANNED")), errors);

        setBanned(ban, account, false);
        onPaymentReceived();
        assertTrue(executedTasks.contains(SellerSignAndFinalizePayoutTx.class));
    }

    // Once the trade has its contract, the addresses which the trade has from later messages do not count
    @Test
    void onlyTheAddressOfTheContractCountsAsTheAddressOfThePeerOnceTheContractExists() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.SELLER_RECEIVED_FIAT_PAYMENT_INITIATED_MSG);
        setUpBannableTrade();
        when(filterPolicyService.isNodeAddressBanned(PEER)).thenReturn(true);
        when(filterPolicyService.isNodeAddressBanned(OTHER_ADDRESS_OF_PEER)).thenReturn(true);
        protocol.onPolicyChanged();

        assertEquals(java.util.Optional.empty(), trade.getHold());
        assertEquals(java.util.Optional.empty(), trade.getHoldOfMediatedPayout());
        onPaymentReceived();
        assertEquals(List.of(), errors);
        assertTrue(executedTasks.contains(SellerSignAndFinalizePayoutTx.class));
    }

    // Before the contract, each address which the node knows counts
    @Test
    void anAddressOfAMessageCountsAsTheAddressOfThePeerUntilTheContractExists() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.PREPARATION);
        when(trade.getTradingPeerNodeAddress()).thenReturn(PEER);
        when(processModel.getTempTradingPeerNodeAddress()).thenReturn(OTHER_ADDRESS_OF_PEER);
        assertEquals(java.util.Optional.empty(), trade.getHold());

        when(filterPolicyService.isNodeAddressBanned(OTHER_ADDRESS_OF_PEER)).thenReturn(true);
        assertEquals(java.util.Optional.of(TradeHold.BANNED), trade.getHold());

        when(filterPolicyService.isNodeAddressBanned(OTHER_ADDRESS_OF_PEER)).thenReturn(false);
        when(filterPolicyService.isNodeAddressBanned(PEER)).thenReturn(true);
        assertEquals(java.util.Optional.of(TradeHold.BANNED), trade.getHold());
    }

    @Test
    void aBanBeforeTheDepositDoesNotSpeakOfLockedBitcoin() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        assertEquals(Res.get("trade.hold.BANNED.noDeposit"), TradeHold.BANNED.getDescription(trade));

        when(trade.isDepositPublished()).thenReturn(true);
        assertEquals(Res.get("trade.hold.BANNED"), TradeHold.BANNED.getDescription(trade));
    }

    // A ban does not fail the step, so the trade can continue after its end
    @Test
    void theReportOfThePaymentOfABannedBuyerIsRecorded() {
        createProtocol(Role.SELLER_AS_TAKER, Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        when(trade.getTradingPeerNodeAddress()).thenReturn(PEER);
        setPeerAddressOfContract(PEER);
        when(trade.getDepositTx()).thenReturn(mock(Transaction.class));
        when(filterPolicyService.isNodeAddressBanned(PEER)).thenReturn(true);

        receive(mockMessage(CounterCurrencyTransferStartedMessage.class));

        assertTrue(executedTasks.contains(SellerProcessCounterCurrencyTransferStartedMessage.class));
        assertFalse(executedTasks.contains(ApplyFilter.class));
    }

    // The buyer must neither send its payment account to a banned seller nor publish the deposit tx, which its wallet
    // does at the next start
    @Test
    void theBuyerFailsTheTradeWithABannedSellerBeforeItAddsTheDepositTxAndSendsItsPaymentAccount() {
        createProtocol(Role.BUYER_AS_TAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);

        receive(mockMessage(DepositTxAndDelayedPayoutTxMessage.class));

        assertEquals(List.of(BuyerProcessDepositTxAndDelayedPayoutTxMessage.class,
                        ApplyFilter.class,
                        VerifyPeersAccountAgeWitness.class,
                        BuyerAddsDepositTxToWallet.class,
                        BuyerSendsShareBuyerPaymentAccountMessage.class,
                        BuyerVerifiesFinalDelayedPayoutTx.class),
                executedTasks);
    }

    private PaymentAccountPayload setUpBannableTrade() {
        when(trade.isDepositPublished()).thenReturn(true);
        when(trade.getTradingPeerNodeAddress()).thenReturn(PEER);
        when(processModel.getTempTradingPeerNodeAddress()).thenReturn(OTHER_ADDRESS_OF_PEER);
        setPeerAddressOfContract(FIRST_ADDRESS_OF_PEER);
        when(offer.getPaymentMethod()).thenReturn(PaymentMethod.SEPA);
        PaymentAccountPayload account = mock(PaymentAccountPayload.class);
        when(processModel.getTradePeer().getPaymentAccountPayload()).thenReturn(account);
        return account;
    }

    private void setPeerAddressOfContract(NodeAddress peer) {
        Contract contract = mock(Contract.class);
        when(contract.getPeersNodeAddress(any())).thenReturn(peer);
        when(trade.getContract()).thenReturn(contract);
    }

    // Before and after the signature of the peer has arrived
    private void setBannableAgents() {
        when(trade.getMediatorNodeAddress()).thenReturn(MEDIATOR);
        when(trade.getRefundAgentNodeAddress()).thenReturn(REFUND_AGENT);
    }

    private void acceptMediationResult() {
        protocol.onAcceptMediationResult(() -> {
        }, errors::add);
        protocol.onFinalizeMediationResultPayout(() -> {
        }, errors::add);
    }

    private void setBanned(Ban ban, PaymentAccountPayload account, boolean isBanned) {
        switch (ban) {
            case ADDRESS_OF_CONTRACT ->
                    when(filterPolicyService.isNodeAddressBanned(FIRST_ADDRESS_OF_PEER)).thenReturn(isBanned);
            case OFFER -> when(filterPolicyService.isOfferIdBanned(TRADE_ID)).thenReturn(isBanned);
            case ACCOUNT -> when(filterPolicyService.arePeersPaymentAccountDataBanned(account)).thenReturn(isBanned);
            case CURRENCY -> when(filterPolicyService.isCurrencyBanned("EUR")).thenReturn(isBanned);
            case PAYMENT_METHOD ->
                    when(filterPolicyService.isPaymentMethodBanned(PaymentMethod.SEPA)).thenReturn(isBanned);
        }
        protocol.onPolicyChanged();
    }

    // The version can have a problem in any step, of any kind of trade
    @ParameterizedTest
    @EnumSource(Role.class)
    void aRequiredUpdateHoldsEachTrade(Role role) {
        holdsEachTrade(role, "trade.hold.UPDATE_REQUIRED");
    }

    @ParameterizedTest
    @EnumSource(Role.class)
    void aStopOnAllVersionsHoldsEachTrade(Role role) {
        when(filterPolicyService.isTradingDisabledOnAllVersions()).thenReturn(true);
        holdsEachTrade(role, "trade.hold.TRADING_STOPPED");
    }

    private void holdsEachTrade(Role role, String reasonKey) {
        createProtocol(role, role.isBuyer() ?
                Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN :
                Trade.State.SELLER_RECEIVED_FIAT_PAYMENT_INITIATED_MSG);
        when(filterPolicyService.isTradingDisabled()).thenReturn(true);

        if (role.isBuyer()) {
            onPaymentStarted();
        } else {
            onPaymentReceived();
        }

        assertEquals(List.of(), executedTasks);
        String reason = Res.get(reasonKey);
        assertEquals(List.of(role.isBuyer() ? reason + " " + Res.get("trade.hold.doNotPay") : reason), errors);
        when(offer.getCurrencyCode()).thenReturn("XMR");
        assertTrue(trade.getHold().isPresent());
    }

    @Test
    void aPauseHoldsOnlyTheTradesWhichItConcerns() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.SELLER_RECEIVED_FIAT_PAYMENT_INITIATED_MSG);
        when(filterPolicyService.isNewTradePaused(TradeKind.XMR)).thenReturn(true);
        when(filterPolicyService.isNewTradePaused(TradeKind.BSQ_SWAP)).thenReturn(true);
        assertTrue(trade.getHold().isEmpty());

        when(offer.getCurrencyCode()).thenReturn("XMR");
        assertTrue(trade.getHold().isPresent());

        // Nothing is left to hold
        when(trade.isPayoutPublished()).thenReturn(true);
        assertTrue(trade.getHold().isEmpty());
    }

    // The trades of the history are not initialized
    @Test
    void aTradeWithoutServicesIsNotOnHold() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.PREPARATION);
        setPaused(true);
        when(processModel.getProvider()).thenReturn(null);

        assertTrue(trade.getHold().isEmpty());
    }

    private void onPaymentStarted() {
        ((BuyerProtocol) protocol).onPaymentStarted(() -> {
        }, errors::add);
    }

    private void onPaymentReceived() {
        ((SellerProtocol) protocol).onPaymentReceived(() -> {
        }, errors::add);
    }

    private void setPaused(boolean isPaused) {
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(isPaused);
        protocol.onPolicyChanged();
    }

    private void receive(TradeMessage message) {
        receive(message, PEER);
    }

    private void receive(TradeMessage message, NodeAddress sender) {
        DecryptedMessageWithPubKey decryptedMessage = mock(DecryptedMessageWithPubKey.class);
        when(decryptedMessage.getNetworkEnvelope()).thenReturn(message);
        protocol.onDirectMessage(decryptedMessage, sender);
    }

    // The ban holds the step before FluentProtocol stores the address of the message
    @Test
    void aBanOfThePeerHoldsAMessageOfTheTakeOfferProcessUntilItEndsOrTheTimeout() {
        NodeAddress bannedPeer = new NodeAddress("banned-peer.onion:9999");
        when(filterPolicyService.isNodeAddressBanned(bannedPeer)).thenReturn(true);

        // 1. SellerAsMaker receiving DepositTxMessage from the banned peer
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        setPeerAddressOfContract(bannedPeer);
        receive(mockMessage(DepositTxMessage.class), bannedPeer);
        assertEquals(List.of(), executedTasks);
        verify(processModel, never()).setTempTradingPeerNodeAddress(bannedPeer);

        // Unrelated policy change while the peer is still banned must keep it waiting
        protocol.onPolicyChanged();
        assertEquals(List.of(), executedTasks);

        // Lifting the ban before timeout resumes the deferred step
        when(filterPolicyService.isNodeAddressBanned(bannedPeer)).thenReturn(false);
        protocol.onPolicyChanged();
        assertTrue(executedTasks.contains(SellerAsMakerProcessDepositTxMessage.class));

        // 2. BuyerAsMaker receiving DelayedPayoutTxSignatureRequest from the banned peer, then timeout expires
        when(filterPolicyService.isNodeAddressBanned(bannedPeer)).thenReturn(true);
        createProtocol(Role.BUYER_AS_MAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        setPeerAddressOfContract(bannedPeer);
        receive(mockMessage(DelayedPayoutTxSignatureRequest.class), bannedPeer);
        assertEquals(List.of(), executedTasks);

        isTimeoutRunning = false;
        when(filterPolicyService.isNodeAddressBanned(bannedPeer)).thenReturn(false);
        protocol.onPolicyChanged();
        assertEquals(List.of(), executedTasks);

        // 3. SellerAsTaker receiving DelayedPayoutTxSignatureResponse from the banned peer
        isTimeoutRunning = true;
        when(filterPolicyService.isNodeAddressBanned(bannedPeer)).thenReturn(true);
        createProtocol(Role.SELLER_AS_TAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        setPeerAddressOfContract(bannedPeer);
        receive(mockMessage(DelayedPayoutTxSignatureResponse.class), bannedPeer);
        assertEquals(List.of(), executedTasks);

        when(filterPolicyService.isNodeAddressBanned(bannedPeer)).thenReturn(false);
        protocol.onPolicyChanged();
        assertTrue(executedTasks.contains(SellerProcessDelayedPayoutTxSignatureResponse.class));
    }

    private static TradeMessage mockMessage(Class<?> messageClass) {
        TradeMessage message = (TradeMessage) mock(messageClass);
        when(message.getTradeId()).thenReturn(TRADE_ID);
        return message;
    }

    private static Set<Class<?>> findMessageClasses() throws Exception {
        String packageName = DepositTxMessage.class.getPackageName();
        Path directory = Path.of(DepositTxMessage.class.getResource("DepositTxMessage.class").toURI()).getParent();
        try (Stream<Path> files = Files.list(directory)) {
            return files.map(file -> file.getFileName().toString())
                    .filter(name -> name.endsWith("Message.class") || name.endsWith("Request.class") ||
                            name.endsWith("Response.class"))
                    .map(name -> name.substring(0, name.length() - ".class".length()))
                    .filter(name -> !name.equals("TradeMailboxMessage"))
                    .map(name -> {
                        try {
                            return Class.forName(packageName + "." + name);
                        } catch (ClassNotFoundException e) {
                            throw new IllegalStateException(e);
                        }
                    })
                    .collect(Collectors.toSet());
        }
    }

    private void createProtocol(Role role, Trade.State state) {
        executedTasks.clear();
        lastTaskRunner = null;
        switch (role) {
            case BUYER_AS_MAKER -> {
                BuyerAsMakerTrade buyerAsMakerTrade = mockTrade(BuyerAsMakerTrade.class, state);
                protocol = new BuyerAsMakerProtocol(buyerAsMakerTrade) {
                    @Override
                    protected FluentProtocol expect(FluentProtocol.Condition condition) {
                        return record(this, condition);
                    }

                    @Override
                    protected FluentProtocol given(FluentProtocol.Condition condition) {
                        return record(this, condition);
                    }

                    @Override
                    protected boolean isTimeoutRunning() {
                        return isTimeoutRunning;
                    }
                };
            }
            case BUYER_AS_TAKER -> {
                BuyerAsTakerTrade buyerAsTakerTrade = mockTrade(BuyerAsTakerTrade.class, state);
                protocol = new BuyerAsTakerProtocol(buyerAsTakerTrade) {
                    @Override
                    protected FluentProtocol expect(FluentProtocol.Condition condition) {
                        return record(this, condition);
                    }

                    @Override
                    protected FluentProtocol given(FluentProtocol.Condition condition) {
                        return record(this, condition);
                    }

                    @Override
                    protected boolean isTimeoutRunning() {
                        return isTimeoutRunning;
                    }
                };
            }
            case SELLER_AS_MAKER -> {
                SellerAsMakerTrade sellerAsMakerTrade = mockTrade(SellerAsMakerTrade.class, state);
                protocol = new SellerAsMakerProtocol(sellerAsMakerTrade) {
                    @Override
                    protected FluentProtocol expect(FluentProtocol.Condition condition) {
                        return record(this, condition);
                    }

                    @Override
                    protected FluentProtocol given(FluentProtocol.Condition condition) {
                        return record(this, condition);
                    }

                    @Override
                    protected boolean isTimeoutRunning() {
                        return isTimeoutRunning;
                    }
                };
            }
            case SELLER_AS_TAKER -> {
                SellerAsTakerTrade sellerAsTakerTrade = mockTrade(SellerAsTakerTrade.class, state);
                protocol = new SellerAsTakerProtocol(sellerAsTakerTrade) {
                    @Override
                    protected FluentProtocol expect(FluentProtocol.Condition condition) {
                        return record(this, condition);
                    }

                    @Override
                    protected FluentProtocol given(FluentProtocol.Condition condition) {
                        return record(this, condition);
                    }

                    @Override
                    protected boolean isTimeoutRunning() {
                        return isTimeoutRunning;
                    }
                };
            }
        }
    }

    private <T extends Trade> T mockTrade(Class<T> tradeClass, Trade.State state) {
        T mockedTrade = mock(tradeClass);
        when(mockedTrade.getProcessModel()).thenReturn(processModel);
        when(mockedTrade.getTradeProtocolModel()).thenReturn(processModel);
        when(mockedTrade.getOffer()).thenReturn(offer);
        when(mockedTrade.getId()).thenReturn(TRADE_ID);
        when(mockedTrade.getTradeState()).thenReturn(state);
        when(mockedTrade.getTradePhase()).thenReturn(state.getTradePhase());
        when(mockedTrade.getDisputeState()).thenReturn(Trade.DisputeState.NO_DISPUTE);
        when(mockedTrade.confirmPermitted()).thenReturn(true);
        when(mockedTrade.getHold()).thenCallRealMethod();
        when(mockedTrade.getHoldOfMediatedPayout()).thenCallRealMethod();
        when(mockedTrade.holdStep()).thenCallRealMethod();
        when(mockedTrade.consumeEndOfHold()).thenCallRealMethod();
        trade = mockedTrade;
        return mockedTrade;
    }

    @Test
    void aBanWhichHoldsAMessageIsReportedAndRecordedUntilItEnds() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        setPeerAddressOfContract(OTHER_ADDRESS_OF_PEER);
        when(trade.getTradingPeerNodeAddress()).thenReturn(PEER);
        when(filterPolicyService.isNodeAddressBanned(OTHER_ADDRESS_OF_PEER)).thenReturn(true);

        protocol.onDirectTradeMessage(mockMessage(DepositTxMessage.class), OTHER_ADDRESS_OF_PEER);

        assertEquals(List.of(), executedTasks);
        assertEquals(java.util.Optional.of(TradeHold.BANNED), trade.getHold());
        verify(trade).recordHold(anyLong());

        // An unrelated policy notification must not resume the message while the peer ban still applies
        protocol.onPolicyChanged();
        assertEquals(List.of(), executedTasks);

        when(filterPolicyService.isNodeAddressBanned(OTHER_ADDRESS_OF_PEER)).thenReturn(false);
        protocol.onPolicyChanged();
        assertEquals(java.util.Optional.empty(), trade.getHold());
        assertTrue(executedTasks.contains(SellerAsMakerProcessDepositTxMessage.class), executedTasks.toString());
    }

    // A hold by the address of the contract does not depend on the address of a later message
    @Test
    void aHoldByTheAddressOfTheContractOutlastsLaterMessages() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        setPeerAddressOfContract(OTHER_ADDRESS_OF_PEER);
        when(trade.getTradingPeerNodeAddress()).thenReturn(PEER);
        when(filterPolicyService.isNodeAddressBanned(OTHER_ADDRESS_OF_PEER)).thenReturn(true);

        // The message is held
        protocol.onDirectTradeMessage(mockMessage(DepositTxMessage.class), OTHER_ADDRESS_OF_PEER);
        assertEquals(List.of(), executedTasks);
        assertEquals(java.util.Optional.of(TradeHold.BANNED), trade.getHold());

        // A later message with another address is held as well
        protocol.onDirectTradeMessage(mockMessage(DepositTxMessage.class), FIRST_ADDRESS_OF_PEER);
        assertEquals(List.of(), executedTasks);
        assertEquals(java.util.Optional.of(TradeHold.BANNED), trade.getHold());

        // Once the ban ends, the held step runs once and is not repeated at later policy changes
        when(filterPolicyService.isNodeAddressBanned(OTHER_ADDRESS_OF_PEER)).thenReturn(false);
        protocol.onPolicyChanged();
        assertEquals(java.util.Optional.empty(), trade.getHold());
        assertEquals(1, Collections.frequency(executedTasks, SellerAsMakerProcessDepositTxMessage.class));

        protocol.onPolicyChanged();
        assertEquals(1, Collections.frequency(executedTasks, SellerAsMakerProcessDepositTxMessage.class));
    }

    @Test
    void aLateMessageAfterMovingToFailedTradesDoesNotReopenHoldHistory() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        when(processModel.getTradeManager().getObservableList()).thenReturn(FXCollections.observableArrayList());
        when(filterPolicyService.isNewTradePaused(TradeKind.OTHER)).thenReturn(true);

        ((SellerProtocol) protocol).handle(mock(ShareBuyerPaymentAccountMessage.class), PEER);

        verify(trade, never()).recordHold(anyLong());
    }

    @Test
    void aPaymentStartedMessageUpdatesHoldHistory() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        when(trade.getDepositTx()).thenReturn(mock(Transaction.class));

        ((SellerProtocol) protocol).handle(mock(CounterCurrencyTransferStartedMessage.class), PEER);

        verify(trade).recordHold(anyLong());
    }

    @Test
    void aMediatedPayoutSignatureMessageUpdatesHoldHistory() {
        createProtocol(Role.SELLER_AS_MAKER, Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        when(trade.getDepositTx()).thenReturn(mock(Transaction.class));
        when(trade.getDisputeState()).thenReturn(Trade.DisputeState.MEDIATION_CLOSED);
        when(trade.getTradingPeerNodeAddress()).thenReturn(OTHER_ADDRESS_OF_PEER);
        setPeerAddressOfContract(OTHER_ADDRESS_OF_PEER);
        when(filterPolicyService.isNodeAddressBanned(OTHER_ADDRESS_OF_PEER)).thenReturn(true);

        MediatedPayoutTxSignatureMessage message = (MediatedPayoutTxSignatureMessage)
                mockMessage(MediatedPayoutTxSignatureMessage.class);
        protocol.handle(message, OTHER_ADDRESS_OF_PEER);
        lastTaskRunner.run();

        verify(trade).recordHold(anyLong());
        assertFalse(executedTasks.contains(SignMediatedPayoutTx.class));
    }

    @Test
    void aDepositTxAndDelayedPayoutMessageUpdatesHoldHistory() {
        createProtocol(Role.BUYER_AS_TAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        when(trade.getTradingPeerNodeAddress()).thenReturn(OTHER_ADDRESS_OF_PEER);
        setPeerAddressOfContract(OTHER_ADDRESS_OF_PEER);
        when(filterPolicyService.isNodeAddressBanned(OTHER_ADDRESS_OF_PEER)).thenReturn(true);

        DepositTxAndDelayedPayoutTxMessage message = (DepositTxAndDelayedPayoutTxMessage)
                mockMessage(DepositTxAndDelayedPayoutTxMessage.class);
        ((BuyerProtocol) protocol).handle(message, OTHER_ADDRESS_OF_PEER);
        lastTaskRunner.run();

        verify(trade).recordHold(anyLong());
        verify(trade).setSellerPaymentAccountScreened(true);
    }

    @Test
    void aBannedSellerAccountInDepositMessageRecordsHoldHistoryWhenApplyFilterFails() {
        createProtocol(Role.BUYER_AS_TAKER, Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        PaymentAccountPayload bannedSellerAccount = setUpBannableTrade();
        when(filterPolicyService.arePeersPaymentAccountDataBanned(bannedSellerAccount)).thenReturn(true);
        when(trade.getTradingPeerNodeAddress()).thenReturn(PEER);

        DepositTxAndDelayedPayoutTxMessage message = (DepositTxAndDelayedPayoutTxMessage)
                mockMessage(DepositTxAndDelayedPayoutTxMessage.class);
        ((BuyerProtocol) protocol).handle(message, PEER);
        // Execute the actual ApplyFilter task inside the captured TradeTaskRunner so its fault callback runs
        lastTaskRunner.addTasks(ApplyFilter.class);
        lastTaskRunner.run();

        verify(trade).setErrorMessage(any());
        verify(trade).recordHold(anyLong());
        verify(trade, never()).setSellerPaymentAccountScreened(true);
    }

    private FluentProtocol record(TradeProtocol tradeProtocol, FluentProtocol.Condition condition) {
        return new FluentProtocol(tradeProtocol) {
            private Setup recordedSetup;

            {
                condition(condition);
            }

            @Override
            public FluentProtocol setup(Setup setup) {
                recordedSetup = setup;
                return this;
            }

            @Override
            public FluentProtocol executeTasks() {
                return run(() -> {
                    executedTasks.addAll(List.of(recordedSetup.getTasks()));
                    lastTaskRunner = recordedSetup.getTaskRunner(condition.getMessage(), condition.getEvent());
                });
            }
        };
    }
}
