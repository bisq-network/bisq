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

package bisq.core.trade.protocol.bisq_v1.tasks.buyer;

import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.WalletService;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.offer.Offer;
import bisq.core.payment.payload.CustomPaymentMethodAccountPayload;
import bisq.core.payment.payload.PaymentAccountPayload;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.TradeModel;
import bisq.core.trade.model.bisq_v1.BuyerAsMakerTrade;
import bisq.core.trade.model.bisq_v1.Contract;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.messages.DepositTxAndDelayedPayoutTxMessage;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.protocol.bisq_v1.model.TradingPeer;
import bisq.core.trade.protocol.bisq_v1.tasks.ApplyFilter;
import bisq.core.trade.protocol.bisq_v1.tasks.SepaInstantTakerContractFixture;

import bisq.network.p2p.NodeAddress;

import bisq.common.crypto.KeyRing;
import bisq.common.crypto.Sig;
import bisq.common.taskrunner.TaskRunner;

import org.bitcoinj.core.Address;
import org.bitcoinj.core.Coin;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.SegwitAddress;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionInput;
import org.bitcoinj.core.TransactionOutPoint;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.script.ScriptBuilder;
import org.bitcoinj.wallet.Wallet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BuyerProcessDepositTxAndDelayedPayoutTxMessageTest {
    private static final NetworkParameters PARAMS = MainNetParams.get();
    private static final NodeAddress NODE_ADDRESS = new NodeAddress("peer.onion", 9999);

    @Test
    void runAcceptsDelayedPayoutTxWithNonZeroLockTime() {
        Transaction depositTx = depositTx(0);
        Transaction delayedPayoutTx = delayedPayoutTx(depositTx, 144);
        Wallet wallet = mock(Wallet.class);
        Trade trade = trade(depositTx, delayedPayoutTx.bitcoinSerialize(), wallet);

        try (MockedStatic<WalletService> walletService = mockStatic(WalletService.class)) {
            walletService.when(() -> WalletService.maybeAddSelfTxToWallet(any(Transaction.class), same(wallet)))
                    .thenReturn(depositTx);

            runTasks(trade);

            walletService.verify(() -> WalletService.maybeAddSelfTxToWallet(any(Transaction.class), same(wallet)));
            verify(trade).applyDepositTx(depositTx);
            verify(trade).applyDelayedPayoutTxBytes(delayedPayoutTx.bitcoinSerialize());
        }
    }

    // The wallet can see the deposit tx before the message arrives
    @Test
    void runKeepsTheStateOfADepositTxWhichWasSeenInTheNetwork() {
        Transaction depositTx = depositTx(0);
        Transaction delayedPayoutTx = delayedPayoutTx(depositTx, 144);
        Wallet wallet = mock(Wallet.class);
        Trade trade = trade(depositTx, delayedPayoutTx.bitcoinSerialize(), wallet);
        when(trade.getTradeState()).thenReturn(Trade.State.BUYER_SAW_DEPOSIT_TX_IN_NETWORK);

        try (MockedStatic<WalletService> walletService = mockStatic(WalletService.class)) {
            walletService.when(() -> WalletService.maybeAddSelfTxToWallet(any(Transaction.class), same(wallet)))
                    .thenReturn(depositTx);

            runTasks(trade);
        }

        verify(trade).applyDepositTx(depositTx);
        verify(trade, never()).setState(any());
        verify(trade.getProcessModel().getBtcWalletService()).swapTradeEntryToAvailableEntry("trade-id",
                AddressEntry.Context.RESERVED_FOR_TRADE);
    }

    @Test
    void runUsesPreparedDepositTxForBuyerAsMaker() {
        Transaction preparedDepositTx = depositTx(0);
        Transaction delayedPayoutTx = delayedPayoutTx(preparedDepositTx, 144);
        Wallet wallet = mock(Wallet.class);
        BuyerAsMakerTrade trade = buyerAsMakerTrade(preparedDepositTx, delayedPayoutTx.bitcoinSerialize(), wallet);

        try (MockedStatic<WalletService> walletService = mockStatic(WalletService.class)) {
            walletService.when(() -> WalletService.maybeAddSelfTxToWallet(any(Transaction.class), same(wallet)))
                    .thenReturn(preparedDepositTx);

            runTasks(trade);

            walletService.verify(() -> WalletService.maybeAddSelfTxToWallet(any(Transaction.class), same(wallet)));
            verify(trade).applyDepositTx(preparedDepositTx);
            verify(trade).applyDelayedPayoutTxBytes(delayedPayoutTx.bitcoinSerialize());
        }
    }

    @Test
    void runRejectsMismatchedDelayedPayoutTxBeforeWalletMutation() {
        Transaction depositTx = depositTx(0);
        Transaction delayedPayoutTx = delayedPayoutTx(depositTx, 144);
        Transaction otherDelayedPayoutTx = delayedPayoutTx(depositTx, 145);
        Wallet wallet = mock(Wallet.class);
        Trade trade = trade(depositTx,
                otherDelayedPayoutTx.bitcoinSerialize(),
                delayedPayoutTx.bitcoinSerialize(),
                wallet);

        try (MockedStatic<WalletService> walletService = mockStatic(WalletService.class)) {
            runTasks(trade);

            walletService.verifyNoInteractions();
            verify(trade, never()).applyDepositTx(any(Transaction.class));
            verify(trade, never()).applyDelayedPayoutTxBytes(any(byte[].class));
        }
    }

    // Direct simulation of the crit.md attack: the seller sends the correct negotiated delayed
    // payout tx but swaps in a different deposit tx that is not the buyer's locally known deposit
    // tx and is not the tx the delayed payout tx spends. The buyer must reject the message before
    // any wallet or trade-state mutation.
    @Test
    void runRejectsPeerDepositTxNotBoundToBuyersDepositTxBeforeWalletMutation() {
        Transaction myDepositTx = depositTx(0);
        Transaction delayedPayoutTx = delayedPayoutTx(myDepositTx, 144);
        Transaction attackerDepositTx = depositTx(1);
        Wallet wallet = mock(Wallet.class);
        Trade trade = trade(myDepositTx,
                attackerDepositTx,
                delayedPayoutTx.bitcoinSerialize(),
                delayedPayoutTx.bitcoinSerialize(),
                wallet);

        try (MockedStatic<WalletService> walletService = mockStatic(WalletService.class)) {
            runTasks(trade);

            walletService.verifyNoInteractions();
            verify(trade, never()).applyDepositTx(any(Transaction.class));
            verify(trade, never()).applyDelayedPayoutTxBytes(any(byte[].class));
        }
    }

    // Exercises the checkDelayedPayoutTxInput binding through the full task path: peer sends its
    // own deposit tx bytes together with a delayed payout tx whose input does not spend output 0
    // of that deposit tx. Must reject before any wallet or trade-state mutation.
    @Test
    void runRejectsPeerDelayedPayoutTxNotSpendingDepositTxOutputZeroBeforeWalletMutation() {
        Transaction myDepositTx = depositTx(0);
        Transaction otherDepositTx = depositTx(1);
        Transaction delayedPayoutTx = delayedPayoutTx(otherDepositTx, 144);
        Wallet wallet = mock(Wallet.class);
        Trade trade = trade(myDepositTx,
                myDepositTx,
                delayedPayoutTx.bitcoinSerialize(),
                delayedPayoutTx.bitcoinSerialize(),
                wallet);

        try (MockedStatic<WalletService> walletService = mockStatic(WalletService.class)) {
            runTasks(trade);

            walletService.verifyNoInteractions();
            verify(trade, never()).applyDepositTx(any(Transaction.class));
            verify(trade, never()).applyDelayedPayoutTxBytes(any(byte[].class));
        }
    }

    @Test
    void runRejectsMissingCustomSellerAccountBeforeWalletMutation() {
        Transaction depositTx = depositTx(0);
        Transaction delayedPayoutTx = delayedPayoutTx(depositTx, 144);
        Wallet wallet = mock(Wallet.class);
        Trade trade = trade(depositTx, delayedPayoutTx.bitcoinSerialize(), wallet);
        Offer offer = offer(PaymentMethod.CUSTOM_ID);
        when(trade.getOffer()).thenReturn(offer);

        try (MockedStatic<WalletService> walletService = mockStatic(WalletService.class)) {
            walletService.when(() -> WalletService.maybeAddSelfTxToWallet(any(Transaction.class), same(wallet)))
                    .thenReturn(depositTx);

            runTasks(trade);

            walletService.verifyNoInteractions();
            verify(trade, never()).applyDepositTx(any(Transaction.class));
            verify(trade, never()).applyDelayedPayoutTxBytes(any(byte[].class));
            verify(trade.getProcessModel().getTradePeer(), never()).setPaymentAccountPayload(any());
            verify(trade).setErrorMessage(contains("peersPaymentAccountPayload must not be null"));
        }
    }

    // All custom payment methods share one payment method ID. A seller with a modified client could commit to an
    // account of another custom payment method than the one of the offer.
    @Test
    void runRejectsSellerAccountOfAnotherCustomPaymentMethodBeforeWalletMutation() {
        Transaction depositTx = depositTx(0);
        Transaction delayedPayoutTx = delayedPayoutTx(depositTx, 144);
        Wallet wallet = mock(Wallet.class);
        Trade trade = trade(depositTx, delayedPayoutTx.bitcoinSerialize(), wallet);
        when(trade.getProcessModel().getTradeMessage()).thenReturn(new DepositTxAndDelayedPayoutTxMessage("uid",
                "trade-id",
                NODE_ADDRESS,
                depositTx.bitcoinSerialize(),
                delayedPayoutTx.bitcoinSerialize(),
                customPayload("PayPal")));
        Offer offer = offer(PaymentMethod.CUSTOM_ID);
        when(offer.getCustomPaymentMethodName()).thenReturn("M-Pesa");
        when(trade.getOffer()).thenReturn(offer);

        try (MockedStatic<WalletService> walletService = mockStatic(WalletService.class)) {
            runTasks(trade);

            walletService.verifyNoInteractions();
            verify(trade, never()).applyDepositTx(any(Transaction.class));
            verify(trade, never()).applyDelayedPayoutTxBytes(any(byte[].class));
            verify(trade.getProcessModel().getTradePeer(), never()).setPaymentAccountPayload(any());
            verify(trade).setErrorMessage(contains("is not for the custom payment method of the offer"));
        }
    }

    // Shows that the test above fails for the name and not for another part of its setup: with the name of the
    // offer the same account is taken and the task ends without an error
    @Test
    void runTakesSellerAccountOfTheCustomPaymentMethodOfTheOffer() {
        Transaction depositTx = depositTx(0);
        Wallet wallet = mock(Wallet.class);
        CustomPaymentMethodAccountPayload sellerPaymentAccountPayload = customPayload("m pesa");
        Trade trade = tradeWithCustomSellerAccount(depositTx, wallet, sellerPaymentAccountPayload);

        try (MockedStatic<WalletService> walletService = mockStatic(WalletService.class)) {
            walletService.when(() -> WalletService.maybeAddSelfTxToWallet(any(Transaction.class), same(wallet)))
                    .thenReturn(depositTx);

            runTasks(trade);

            verify(trade, never()).setErrorMessage(any());
            assertSame(sellerPaymentAccountPayload, trade.getProcessModel().getTradePeer().getPaymentAccountPayload());
            verify(trade).setContractAsJson(any());
            verify(trade).setContractHash(any());
        }
    }

    // The wallet publishes the deposit tx at its next start, which locks the bitcoin of the buyer with a banned seller
    @Test
    void runDoesNotBringTheDepositTxOfABannedSellerIntoTheWallet() {
        Res.setup();
        Wallet wallet = mock(Wallet.class);
        CustomPaymentMethodAccountPayload sellerPaymentAccountPayload = customPayload("m pesa");
        Trade trade = tradeWithCustomSellerAccount(depositTx(0), wallet, sellerPaymentAccountPayload);
        ProcessModel processModel = trade.getProcessModel();
        when(processModel.getFilterPolicyService().arePeersPaymentAccountDataBanned(sellerPaymentAccountPayload))
                .thenReturn(true);

        try (MockedStatic<WalletService> walletService = mockStatic(WalletService.class)) {
            runTasks(trade);

            walletService.verifyNoInteractions();
        }

        verify(trade).setErrorMessage(contains("The other trader uses a payment account excluded from trading"));
        verify(trade, never()).applyDepositTx(any(Transaction.class));
        verify(trade, never()).setState(any());
        // With the account, the trade is on hold if the seller publishes the deposit tx
        assertSame(sellerPaymentAccountPayload, processModel.getTradePeer().getPaymentAccountPayload());
    }

    private static Trade tradeWithCustomSellerAccount(Transaction depositTx,
                                                      Wallet wallet,
                                                      CustomPaymentMethodAccountPayload sellerPaymentAccountPayload) {
        Transaction delayedPayoutTx = delayedPayoutTx(depositTx, 144);
        Trade trade = trade(depositTx, delayedPayoutTx.bitcoinSerialize(), wallet);
        ProcessModel processModel = trade.getProcessModel();
        when(processModel.getTradePeer()).thenReturn(new TradingPeer());
        when(processModel.getTradeMessage()).thenReturn(new DepositTxAndDelayedPayoutTxMessage("uid",
                "trade-id",
                NODE_ADDRESS,
                depositTx.bitcoinSerialize(),
                delayedPayoutTx.bitcoinSerialize(),
                sellerPaymentAccountPayload));
        Offer offer = offer(PaymentMethod.CUSTOM_ID);
        when(offer.getCustomPaymentMethodName()).thenReturn("M-Pesa");
        when(trade.getOffer()).thenReturn(offer);
        Contract contract = mock(Contract.class);
        when(trade.getContract()).thenReturn(contract);
        when(contract.getHashOfPeersPaymentAccountPayload(processModel.getPubKeyRing()))
                .thenReturn(sellerPaymentAccountPayload.getHashForContract());
        when(contract.getPeersPaymentMethodId(processModel.getPubKeyRing()))
                .thenReturn(sellerPaymentAccountPayload.getPaymentMethodId());
        when(processModel.getPaymentAccountPayload(trade)).thenReturn(customPayload("M-Pesa"));
        KeyRing keyRing = mock(KeyRing.class);
        when(keyRing.getSignatureKeyPair()).thenReturn(Sig.generateKeyPair());
        when(processModel.getKeyRing()).thenReturn(keyRing);
        return trade;
    }

    private static Offer offer(String paymentMethodId) {
        Offer offer = mock(Offer.class);
        when(offer.getPaymentMethod()).thenReturn(PaymentMethod.getPaymentMethod(paymentMethodId));
        return offer;
    }

    private static CustomPaymentMethodAccountPayload customPayload(String paymentMethodName) {
        CustomPaymentMethodAccountPayload payload = new CustomPaymentMethodAccountPayload(PaymentMethod.CUSTOM_ID, "id");
        payload.setPaymentMethodName(paymentMethodName);
        payload.setAccountData("Jane Doe, +254 700 000000");
        return payload;
    }

    // The buyer is the maker of a SEPA offer, the seller has taken it with a SEPA Instant account. The payment
    // method of the seller is then not the one of the offer and not the one of the buyer.
    @Test
    void runAcceptsSepaInstantAccountOfTheTakerOfASepaOffer() {
        SepaInstantTakerContractFixture fixture = new SepaInstantTakerContractFixture(true);
        Transaction preparedDepositTx = depositTx(0);
        Transaction delayedPayoutTx = delayedPayoutTx(preparedDepositTx, 144);
        Wallet wallet = mock(Wallet.class);
        BuyerAsMakerTrade trade = buyerAsMakerTrade(preparedDepositTx, delayedPayoutTx.bitcoinSerialize(), wallet);
        ProcessModel processModel = trade.getProcessModel();
        when(processModel.getTradeMessage()).thenReturn(new DepositTxAndDelayedPayoutTxMessage("uid",
                "trade-id",
                NODE_ADDRESS,
                preparedDepositTx.bitcoinSerialize(),
                delayedPayoutTx.bitcoinSerialize(),
                fixture.takerPaymentAccountPayload));
        when(trade.getContract()).thenReturn(fixture.contract);
        when(processModel.getPubKeyRing()).thenReturn(fixture.makerPubKeyRing);
        when(processModel.getPaymentAccountPayload(trade)).thenReturn(fixture.makerPaymentAccountPayload);
        KeyRing keyRing = mock(KeyRing.class);
        when(keyRing.getSignatureKeyPair()).thenReturn(Sig.generateKeyPair());
        when(processModel.getKeyRing()).thenReturn(keyRing);

        try (MockedStatic<WalletService> walletService = mockStatic(WalletService.class)) {
            walletService.when(() -> WalletService.maybeAddSelfTxToWallet(any(Transaction.class), same(wallet)))
                    .thenReturn(preparedDepositTx);

            runTasks(trade);
        }

        verify(trade, never()).setErrorMessage(any());
        verify(processModel.getTradePeer()).setPaymentAccountPayload(fixture.takerPaymentAccountPayload);
        assertSame(fixture.takerPaymentAccountPayload, fixture.contract.getSellerPaymentAccountPayload());
        assertSame(fixture.makerPaymentAccountPayload, fixture.contract.getBuyerPaymentAccountPayload());
        verify(trade).setContractAsJson(any());
        verify(trade).setState(Trade.State.BUYER_RECEIVED_DEPOSIT_TX_PUBLISHED_MSG);
    }

    // The seller has committed the hash of the revealed account in the contract, but has agreed there to another
    // payment method than the one of that account.
    @ParameterizedTest
    @CsvSource({
            "REVOLUT, SEPA, peersPaymentMethodId mismatch",
            "USDT_ERC20, USDT_ERC20, Seller payment account details do not match the payment rail"
    })
    void runRejectsSellerAccountWithWrongPaymentMethodOrPayloadType(String declaredId,
                                                                    String expectedId,
                                                                    String expectedError) {
        Transaction depositTx = depositTx(0);
        Transaction delayedPayoutTx = delayedPayoutTx(depositTx, 144);
        Wallet wallet = mock(Wallet.class);
        Trade trade = trade(depositTx, delayedPayoutTx.bitcoinSerialize(), wallet);
        byte[] paymentAccountHash = {3};
        PaymentAccountPayload sellerPaymentAccountPayload = mock(PaymentAccountPayload.class);
        when(sellerPaymentAccountPayload.getHashForContract()).thenReturn(paymentAccountHash);
        when(sellerPaymentAccountPayload.getPaymentMethodId()).thenReturn(declaredId);
        Offer expectedOffer = offer(expectedId);
        when(trade.getOffer()).thenReturn(expectedOffer);
        ProcessModel processModel = trade.getProcessModel();
        when(processModel.getTradeMessage()).thenReturn(new DepositTxAndDelayedPayoutTxMessage("uid",
                "trade-id",
                NODE_ADDRESS,
                depositTx.bitcoinSerialize(),
                delayedPayoutTx.bitcoinSerialize(),
                sellerPaymentAccountPayload));
        Contract contract = mock(Contract.class);
        when(trade.getContract()).thenReturn(contract);
        when(contract.getHashOfPeersPaymentAccountPayload(processModel.getPubKeyRing()))
                .thenReturn(paymentAccountHash);
        when(contract.getPeersPaymentMethodId(processModel.getPubKeyRing())).thenReturn(expectedId);

        try (MockedStatic<WalletService> walletService = mockStatic(WalletService.class)) {
            runTasks(trade);

            walletService.verifyNoInteractions();
        }

        verify(trade, never()).applyDepositTx(any(Transaction.class));
        verify(processModel.getTradePeer(), never()).setPaymentAccountPayload(any());
        verify(contract, never()).setPaymentAccountPayloads(any(), any(), any());
        verify(trade, never()).setContractAsJson(any());
        verify(trade).setErrorMessage(contains(expectedError));
    }

    private static Trade trade(Transaction depositTx, byte[] delayedPayoutTxBytes, Wallet wallet) {
        return trade(depositTx, delayedPayoutTxBytes, delayedPayoutTxBytes, wallet);
    }

    private static Trade trade(Transaction myDepositTx,
                               Transaction messageDepositTx,
                               byte[] delayedPayoutTxBytes,
                               byte[] messageDelayedPayoutTxBytes,
                               Wallet wallet) {
        Trade trade = mock(Trade.class);
        ProcessModel processModel = processModel(myDepositTx,
                messageDepositTx,
                null,
                messageDelayedPayoutTxBytes,
                wallet);

        Offer offer = offer(PaymentMethod.SEPA_ID);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getOffer()).thenReturn(offer);
        when(trade.getDelayedPayoutTxBytes()).thenReturn(delayedPayoutTxBytes);
        when(trade.getTradeState()).thenReturn(Trade.State.BUYER_RECEIVED_DEPOSIT_TX_PUBLISHED_MSG);
        when(trade.getId()).thenReturn("trade-id");
        return trade;
    }

    private static BuyerAsMakerTrade buyerAsMakerTrade(Transaction preparedDepositTx,
                                                       byte[] delayedPayoutTxBytes,
                                                       Wallet wallet) {
        BuyerAsMakerTrade trade = mock(BuyerAsMakerTrade.class);
        ProcessModel processModel = processModel(preparedDepositTx,
                preparedDepositTx.bitcoinSerialize(),
                delayedPayoutTxBytes,
                wallet);
        Offer offer = offer(PaymentMethod.SEPA_ID);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getOffer()).thenReturn(offer);
        when(trade.getDelayedPayoutTxBytes()).thenReturn(delayedPayoutTxBytes);
        when(trade.getTradeState()).thenReturn(Trade.State.BUYER_RECEIVED_DEPOSIT_TX_PUBLISHED_MSG);
        when(trade.getId()).thenReturn("trade-id");
        return trade;
    }

    // The tasks in the order of the BuyerProtocol, up to the one which adds the deposit tx to the wallet
    private static void runTasks(Trade trade) {
        @SuppressWarnings("unchecked")
        TaskRunner<TradeModel> taskRunner = new TaskRunner<>(trade,
                (Class<TradeModel>) (Class<?>) Trade.class,
                () -> {
                },
                errorMessage -> {
                });
        taskRunner.addTasks(BuyerProcessDepositTxAndDelayedPayoutTxMessage.class,
                ApplyFilter.class,
                BuyerAddsDepositTxToWallet.class);
        taskRunner.run();
    }

    private static Trade trade(Transaction depositTx,
                               byte[] delayedPayoutTxBytes,
                               byte[] messageDelayedPayoutTxBytes,
                               Wallet wallet) {
        Trade trade = mock(Trade.class);
        ProcessModel processModel = processModel(depositTx,
                depositTx,
                null,
                messageDelayedPayoutTxBytes,
                wallet);

        Offer offer = offer(PaymentMethod.SEPA_ID);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getOffer()).thenReturn(offer);
        when(trade.getDelayedPayoutTxBytes()).thenReturn(delayedPayoutTxBytes);
        when(trade.getTradeState()).thenReturn(Trade.State.BUYER_RECEIVED_DEPOSIT_TX_PUBLISHED_MSG);
        when(trade.getId()).thenReturn("trade-id");
        return trade;
    }

    private static ProcessModel processModel(Transaction depositTx,
                                             byte[] preparedDepositTx,
                                             byte[] messageDelayedPayoutTxBytes,
                                             Wallet wallet) {
        return processModel(depositTx, depositTx, preparedDepositTx, messageDelayedPayoutTxBytes, wallet);
    }

    private static ProcessModel processModel(Transaction myDepositTx,
                                             Transaction messageDepositTx,
                                             byte[] preparedDepositTx,
                                             byte[] messageDelayedPayoutTxBytes,
                                             Wallet wallet) {
        ProcessModel processModel = mock(ProcessModel.class);
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        TradeManager tradeManager = mock(TradeManager.class);

        when(processModel.getTradeMessage()).thenReturn(message(messageDepositTx, messageDelayedPayoutTxBytes));
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(processModel.getTradePeer()).thenReturn(mock(TradingPeer.class));
        when(processModel.getDepositTx()).thenReturn(myDepositTx);
        when(processModel.getPreparedDepositTx()).thenReturn(preparedDepositTx);
        when(processModel.getTradeManager()).thenReturn(tradeManager);
        when(processModel.getFilterPolicyService()).thenReturn(mock(FilterPolicyService.class));
        when(processModel.getTempTradingPeerNodeAddress()).thenReturn(NODE_ADDRESS);
        when(btcWalletService.getParams()).thenReturn(PARAMS);
        when(btcWalletService.getWallet()).thenReturn(wallet);
        return processModel;
    }

    private static DepositTxAndDelayedPayoutTxMessage message(Transaction depositTx,
                                                              byte[] delayedPayoutTxBytes) {
        return new DepositTxAndDelayedPayoutTxMessage("uid",
                "trade-id",
                NODE_ADDRESS,
                depositTx.bitcoinSerialize(),
                delayedPayoutTxBytes,
                null);
    }

    private static Transaction depositTx(long outpointIndex) {
        Transaction transaction = new Transaction(PARAMS);
        transaction.addInput(new TransactionInput(PARAMS,
                transaction,
                new byte[]{},
                new TransactionOutPoint(PARAMS, outpointIndex, Sha256Hash.ZERO_HASH),
                Coin.valueOf(2_000)));
        transaction.addOutput(Coin.valueOf(1_000), ScriptBuilder.createP2WPKHOutputScript(new ECKey()));
        return transaction;
    }

    private static Transaction delayedPayoutTx(Transaction depositTx, long lockTime) {
        Transaction transaction = new Transaction(PARAMS);
        transaction.addInput(depositTx.getOutput(0));
        transaction.getInput(0).setSequenceNumber(TransactionInput.NO_SEQUENCE - 1);
        transaction.setLockTime(lockTime);
        transaction.addOutput(Coin.valueOf(500),
                Address.fromString(PARAMS, SegwitAddress.fromKey(PARAMS, new ECKey()).toString()));
        return transaction;
    }
}
