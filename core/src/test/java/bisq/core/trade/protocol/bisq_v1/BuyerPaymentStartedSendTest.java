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

import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.TradeWalletService;
import bisq.core.filter.FilterPolicyService;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferDirection;
import bisq.core.offer.OfferMaker;
import bisq.core.testutil.ManualTimer;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.bisq_v1.BuyerAsTakerTrade;
import bisq.core.trade.model.bisq_v1.Contract;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.bisq_v1.messages.CounterCurrencyTransferStartedMessage;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.user.User;

import bisq.network.p2p.AckMessage;
import bisq.network.p2p.AckMessageSourceType;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.SendMailboxMessageListener;
import bisq.network.p2p.mailbox.MailboxMessageService;

import bisq.common.FrameRateTimer;
import bisq.common.UserThread;
import bisq.common.crypto.Encryption;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.Sig;
import bisq.common.handlers.ErrorMessageHandler;

import org.bitcoinj.core.Address;
import org.bitcoinj.core.Coin;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.SegwitAddress;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.params.RegTestParams;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static com.natpryce.makeiteasy.MakeItEasy.a;
import static com.natpryce.makeiteasy.MakeItEasy.make;
import static com.natpryce.makeiteasy.MakeItEasy.with;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The buyer sends the payment started message again until the seller confirms it, which can take ten days. A retry of
 * the user, the end of a hold or another start of the protocol begins a new send, which replaces the earlier one. Real
 * trade, real ProcessModel, real protocol and real tasks; only the services are mocked.
 */
class BuyerPaymentStartedSendTest {
    private static final NetworkParameters PARAMS = RegTestParams.get();
    private static final NodeAddress SELLER = new NodeAddress("seller.onion:9999");
    private static final Address PAYOUT_ADDRESS = SegwitAddress.fromKey(PARAMS, new ECKey());
    private static final byte[] MULTI_SIG_PUB_KEY = new ECKey().getPubKey();
    private static final byte[] PAYOUT_SIGNATURE = {1};

    private final Provider provider = mock(Provider.class);
    private final TradeManager tradeManager = mock(TradeManager.class);
    private final BtcWalletService btcWalletService = mock(BtcWalletService.class);
    private final TradeWalletService tradeWalletService = mock(TradeWalletService.class);
    private final FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
    private final MailboxMessageService mailboxMessageService = mock(MailboxMessageService.class);
    // One listener per message handed over to the network
    private final List<SendMailboxMessageListener> sends = new ArrayList<>();
    private final List<String> results = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();
    // The step before the send which can fail
    private Supplier<byte[]> payoutSigner = () -> PAYOUT_SIGNATURE;
    private Offer offer;
    private Trade trade;
    private BuyerAsTakerProtocol protocol;

    @BeforeEach
    void setUp() throws Exception {
        UserThread.setTimerClass(ManualTimer.class);

        P2PService p2PService = mock(P2PService.class);
        when(p2PService.getAddress()).thenReturn(new NodeAddress("buyer.onion:9999"));
        when(p2PService.getMailboxMessageService()).thenReturn(mailboxMessageService);
        doAnswer(invocation -> sends.add(invocation.getArgument(3)))
                .when(mailboxMessageService).sendEncryptedMailboxMessage(any(), any(), any(), any());

        when(provider.getP2PService()).thenReturn(p2PService);
        when(provider.getUser()).thenReturn(mock(User.class));
        when(provider.getFilterPolicyService()).thenReturn(filterPolicyService);
        when(provider.getBtcWalletService()).thenReturn(btcWalletService);
        when(provider.getTradeWalletService()).thenReturn(tradeWalletService);

        AddressEntry addressEntry = mock(AddressEntry.class);
        when(addressEntry.getAddress()).thenReturn(PAYOUT_ADDRESS);
        when(addressEntry.getAddressString()).thenReturn(PAYOUT_ADDRESS.toString());
        when(addressEntry.getPubKey()).thenReturn(MULTI_SIG_PUB_KEY);
        when(btcWalletService.getParams()).thenReturn(PARAMS);
        when(btcWalletService.getAddressEntry(any(), any())).thenReturn(Optional.of(addressEntry));
        when(btcWalletService.getOrCreateAddressEntry(any(), any())).thenReturn(addressEntry);
        when(btcWalletService.getTransaction("depositTxId")).thenReturn(mock(Transaction.class));
        when(tradeWalletService.buyerSignsPayoutTx(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(invocation -> payoutSigner.get());
    }

    @AfterEach
    void tearDown() {
        UserThread.setTimerClass(FrameRateTimer.class);
        ManualTimer.clear();
    }

    @Test
    void aRetryReplacesTheEarlierSend() {
        startProtocol(Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        protocol.onPaymentStarted(() -> results.add("first"), errors::add);
        assertEquals(1, sends.size());
        assertEquals(Trade.State.BUYER_SENT_FIAT_PAYMENT_INITIATED_MSG, trade.getTradeState());
        sends.get(0).onStoredInMailbox();

        protocol.retryPaymentStarted(() -> results.add("retry"), errors::add);
        assertEquals(2, sends.size());
        sends.get(1).onStoredInMailbox();

        assertIgnoresCallbacksOf(sends.get(0));
        assertEquals(1, countResends());

        receiveAck();
        assertEquals(List.of("retry"), results);
        assertEquals(Trade.State.BUYER_SAW_ARRIVED_FIAT_PAYMENT_INITIATED_MSG, trade.getTradeState());

        assertIgnoresCallbacksOf(sends.get(0));
        assertEquals(0, countResends());
        assertEquals(List.of("retry"), results);
        assertEquals(List.of(), errors);
    }

    // The network can report the result of one broadcast several times
    @Test
    void aRepeatedReportOfAFailureStartsOnlyOneResend() {
        startProtocol(Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        protocol.onPaymentStarted(() -> results.add("first"), errors::add);

        sends.get(0).onFault("Not sufficiently broadcast");
        sends.get(0).onFault("Not sufficiently broadcast");
        sends.get(0).onFault("Not sufficiently broadcast");

        assertEquals(1, countResends());
    }

    // The seller must get the message also if the wallet cannot sign the payout again
    @Test
    void theEarlierSendGoesOnIfTheRetryFailsBeforeItsSend() {
        startProtocol(Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        protocol.onPaymentStarted(() -> results.add("first"), errors::add);
        sends.get(0).onStoredInMailbox();

        payoutSigner = () -> {
            throw new IllegalStateException("Signing failed");
        };
        protocol.retryPaymentStarted(() -> results.add("retry"), errors::add);
        assertEquals(1, errors.size());
        assertEquals(1, sends.size());

        assertEquals(1, countResends());
        receiveAck();
        assertEquals(List.of("first"), results);
        assertEquals(0, countResends());
    }

    @Test
    void duringAHoldTheMessageIsNotSentAgainButTheAckStillCounts() {
        startProtocol(Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        protocol.onPaymentStarted(() -> results.add("first"), errors::add);
        sends.get(0).onArrived();
        setPaused(true);
        assertEquals(0, countResends());

        receiveAck();
        assertEquals(List.of("first"), results);
        assertEquals(Trade.State.BUYER_SAW_ARRIVED_FIAT_PAYMENT_INITIATED_MSG, trade.getTradeState());

        setPaused(false);
        assertEquals(1, sends.size());
        assertEquals(0, countResends());
    }

    @Test
    void theEndOfAHoldReplacesTheHeldSend() {
        startProtocol(Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        protocol.onPaymentStarted(() -> results.add("first"), errors::add);
        sends.get(0).onStoredInMailbox();
        setPaused(true);
        assertEquals(0, countResends());

        setPaused(false);
        assertEquals(2, sends.size());
        sends.get(1).onStoredInMailbox();
        assertIgnoresCallbacksOf(sends.get(0));
        assertEquals(1, countResends());

        receiveAck();
        assertEquals(List.of(), results);
        assertEquals(Trade.State.BUYER_SAW_ARRIVED_FIAT_PAYMENT_INITIATED_MSG, trade.getTradeState());
        // The payout listener belongs to the trade, not to the send
        verify(btcWalletService).addAddressConfidenceListener(any());
        verify(btcWalletService, never()).removeAddressConfidenceListener(any());
    }

    // After a restart of the application, and again when the user moves the trade back from the failed trades
    @ParameterizedTest
    @CsvSource({
            "BUYER_CONFIRMED_IN_UI_FIAT_PAYMENT_INITIATED,       false",
            "BUYER_SENT_FIAT_PAYMENT_INITIATED_MSG,              true",
            "BUYER_SAW_ARRIVED_FIAT_PAYMENT_INITIATED_MSG,       false",
            "BUYER_STORED_IN_MAILBOX_FIAT_PAYMENT_INITIATED_MSG, true",
            "BUYER_SEND_FAILED_FIAT_PAYMENT_INITIATED_MSG,       true"})
    void eachStartOfTheProtocolBeginsOneSendIfTheAckIsMissing(Trade.State state, boolean isAckMissing) {
        startProtocol(state);
        assertEquals(isAckMissing ? 1 : 0, sends.size());
        sends.forEach(SendMailboxMessageListener::onStoredInMailbox);

        protocol.initialize(provider, tradeManager, offer);
        assertEquals(isAckMissing ? 2 : 0, sends.size());
        List.copyOf(sends).forEach(SendMailboxMessageListener::onStoredInMailbox);
        assertEquals(isAckMissing ? 1 : 0, countResends());
    }

    // The steps before the send can find a payout which is in the wallet already
    @Test
    void theMessageIsSentAlsoIfThePayoutIsFoundRightBefore() {
        startProtocol(Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        payoutSigner = () -> {
            trade.setState(Trade.State.BUYER_SAW_PAYOUT_TX_IN_NETWORK);
            return PAYOUT_SIGNATURE;
        };

        protocol.onPaymentStarted(() -> results.add("first"), errors::add);

        assertEquals(1, sends.size());
        assertEquals(List.of(), errors);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aFailureIsReportedOnce(boolean isSendFailing) {
        startProtocol(Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        mockFailure(isSendFailing);

        protocol.onPaymentStarted(() -> results.add("first"), errors::add);

        assertEquals(1, errors.size(), errors.toString());
        assertTrue(errors.get(0).contains("Not possible now"), errors.toString());
        assertEquals(errors.get(0), trade.getErrorMessage());
        assertEquals(List.of(), results);
    }

    // The API refuses the request with an exception which it throws in the error handler
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void anExceptionOfTheErrorHandlerReachesTheCaller(boolean isSendFailing) {
        startProtocol(Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN);
        mockFailure(isSendFailing);
        ErrorMessageHandler errorMessageHandler = errorMessage -> {
            throw new IllegalStateException("Request refused");
        };

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> protocol.onPaymentStarted(() -> results.add("first"), errorMessageHandler));

        assertEquals("Request refused", exception.getMessage());
        assertEquals(List.of(), results);
    }

    private void mockFailure(boolean isSendFailing) {
        RuntimeException failure = new IllegalStateException("Not possible now");
        if (isSendFailing) {
            doThrow(failure).when(mailboxMessageService).sendEncryptedMailboxMessage(any(), any(), any(), any());
        } else {
            payoutSigner = () -> {
                throw failure;
            };
        }
    }

    // A message can still be on its way when another send replaces its one
    private void assertIgnoresCallbacksOf(SendMailboxMessageListener replacedSend) {
        Trade.State state = trade.getTradeState();
        clearInvocations(tradeManager);

        replacedSend.onArrived();
        replacedSend.onStoredInMailbox();
        replacedSend.onFault("No connection");

        assertEquals(state, trade.getTradeState());
        verify(tradeManager, never()).requestPersistence();
    }

    // Each send which is still active sends its message again
    private int countResends() {
        int numSends = sends.size();
        ManualTimer.firePendingTimers();
        List<SendMailboxMessageListener> resends = List.copyOf(sends.subList(numSends, sends.size()));
        resends.forEach(SendMailboxMessageListener::onStoredInMailbox);
        return resends.size();
    }

    private void receiveAck() {
        protocol.onAckMessage(new AckMessage(SELLER,
                AckMessageSourceType.TRADE_MESSAGE,
                CounterCurrencyTransferStartedMessage.class.getSimpleName(),
                "uid",
                trade.getId(),
                true,
                null), SELLER);
    }

    private void setPaused(boolean isPaused) {
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(isPaused);
        protocol.onPolicyChanged();
    }

    private void startProtocol(Trade.State state) {
        offer = make(a(OfferMaker.Offer, with(OfferMaker.direction, OfferDirection.SELL)));
        ProcessModel processModel = new ProcessModel(offer.getId(), "account-id",
                new PubKeyRing(Sig.generateKeyPair().getPublic(), Encryption.generateKeyPair().getPublic()));
        processModel.setMyMultiSigPubKey(MULTI_SIG_PUB_KEY);
        processModel.setPayoutTxSignature(PAYOUT_SIGNATURE);
        processModel.getTradePeer().setPayoutAddressString(PAYOUT_ADDRESS.toString());
        Contract contract = mock(Contract.class);
        when(contract.getBuyerPayoutAddressString()).thenReturn(PAYOUT_ADDRESS.toString());
        when(contract.getSellerPayoutAddressString()).thenReturn(PAYOUT_ADDRESS.toString());

        BuyerAsTakerTrade buyerTrade = new BuyerAsTakerTrade(offer,
                Coin.valueOf(100_000) /* tradeAmount */,
                Coin.valueOf(1_000) /* txFee */,
                Coin.valueOf(100) /* takerFee */,
                true,
                50_000_000L /* tradePrice */,
                SELLER,
                null /* arbitratorNodeAddress */,
                null /* mediatorNodeAddress */,
                null /* refundAgentNodeAddress */,
                btcWalletService,
                processModel,
                "uid");
        buyerTrade.setContract(contract);
        buyerTrade.setDepositTxId("depositTxId");
        buyerTrade.setState(state);
        trade = buyerTrade;
        protocol = new BuyerAsTakerProtocol(buyerTrade);
        protocol.initialize(provider, tradeManager, offer);
        assertNull(trade.getErrorMessage());
    }
}
