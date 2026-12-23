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

import bisq.core.btc.listeners.AddressConfidenceListener;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.TradeWalletService;
import bisq.core.dao.burningman.DelayedPayoutTxReceiverService;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferDirection;
import bisq.core.offer.OfferFilterService;
import bisq.core.offer.OfferMaker;
import bisq.core.offer.OpenOfferManager;
import bisq.core.proto.persistable.CorePersistenceProtoResolver;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.support.dispute.mediation.mediator.MediatorManager;
import bisq.core.support.dispute.refund.refundagent.RefundAgentManager;
import bisq.core.trade.bisq_v1.CleanupMailboxMessagesService;
import bisq.core.trade.bisq_v1.DumpDelayedPayoutTx;
import bisq.core.trade.bisq_v1.FailedTradesManager;
import bisq.core.trade.bisq_v1.TradeUtil;
import bisq.core.trade.bsq_swap.BsqSwapTradeManager;
import bisq.core.trade.model.bisq_v1.SellerAsMakerTrade;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.TradeProtocol;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.statistics.ReferralIdService;
import bisq.core.trade.statistics.TradeStatisticsManager;
import bisq.core.user.Preferences;
import bisq.core.user.User;

import bisq.network.p2p.P2PService;
import bisq.network.p2p.mailbox.MailboxMessageService;

import bisq.common.ClockWatcher;
import bisq.common.crypto.Encryption;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.Sig;
import bisq.common.persistence.PersistenceManager;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.Context;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionConfidence;
import org.bitcoinj.core.TransactionInput;
import org.bitcoinj.core.TransactionOutPoint;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.script.ScriptBuilder;

import com.google.protobuf.ByteString;

import java.util.List;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.natpryce.makeiteasy.MakeItEasy.a;
import static com.natpryce.makeiteasy.MakeItEasy.make;
import static com.natpryce.makeiteasy.MakeItEasy.with;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The buyer has the complete deposit tx before the seller publishes it, and can publish it also after the user of the
 * seller has moved the trade to the failed trades.
 */
class TradeManagerFailedTradeTest {
    private static final NetworkParameters PARAMS = MainNetParams.get();

    private final BtcWalletService btcWalletService = mock(BtcWalletService.class);
    private final P2PService p2PService = mock(P2PService.class);
    private final FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
    private final Transaction depositTx = depositTx();
    private FailedTradesManager failedTradesManager;
    private TradeManager tradeManager;

    @BeforeEach
    void setUp() {
        Res.setup();
        Context.propagate(new Context(PARAMS));
        when(btcWalletService.getParams()).thenReturn(PARAMS);
        when(btcWalletService.getTxFromSerializedTx(any()))
                .thenAnswer(invocation -> new Transaction(PARAMS, invocation.<byte[]>getArgument(0)));
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        when(tradeWalletService.getWalletTx(depositTx.getTxId())).thenReturn(depositTx);
        when(p2PService.isBootstrapped()).thenReturn(true);
        when(p2PService.getMailboxMessageService()).thenReturn(mock(MailboxMessageService.class));
        KeyRing keyRing = mock(KeyRing.class);

        Provider provider = mock(Provider.class);
        when(provider.getBtcWalletService()).thenReturn(btcWalletService);
        when(provider.getTradeWalletService()).thenReturn(tradeWalletService);
        when(provider.getFilterPolicyService()).thenReturn(filterPolicyService);
        when(provider.getMediatorManager()).thenReturn(mock(MediatorManager.class));
        when(provider.getRefundAgentManager()).thenReturn(mock(RefundAgentManager.class));
        when(provider.getP2PService()).thenReturn(p2PService);
        when(provider.getKeyRing()).thenReturn(keyRing);
        when(provider.getUser()).thenReturn(mock(User.class));

        TradeUtil tradeUtil = mock(TradeUtil.class);
        failedTradesManager = new FailedTradesManager(keyRing, mock(PriceFeedService.class), btcWalletService,
                mock(Preferences.class), mock(PersistenceManager.class), tradeUtil,
                mock(CleanupMailboxMessagesService.class), mock(DumpDelayedPayoutTx.class), false);
        tradeManager = new TradeManager(mock(User.class), keyRing, btcWalletService, mock(BsqWalletService.class),
                mock(OpenOfferManager.class), mock(OfferFilterService.class), mock(ClosedTradableManager.class),
                mock(BsqSwapTradeManager.class), failedTradesManager, p2PService, mock(PriceFeedService.class),
                mock(DelayedPayoutTxReceiverService.class), mock(TradeStatisticsManager.class), tradeUtil,
                mock(MediatorManager.class), provider, mock(ClockWatcher.class), mock(PersistenceManager.class),
                mock(ReferralIdService.class), mock(CorePersistenceProtoResolver.class),
                mock(DumpDelayedPayoutTx.class), false);
    }

    @Test
    void aFailedTradeComesBackWhenTheBuyerPublishesItsDeposit() {
        Trade trade = restoredTrade(depositTx.bitcoinSerialize());
        trade.setHoldError("On hold");
        failedTradesManager.add(trade);

        tradeManager.onAllServicesInitialized();
        assertFailed(trade);

        TransactionConfidence confidence = depositTx.getConfidence();
        confidence.setConfidenceType(TransactionConfidence.ConfidenceType.PENDING);
        confidence.setSource(TransactionConfidence.Source.NETWORK);
        captureListener().onTransactionConfidenceChanged(confidence);

        assertOpen(trade);
        assertEquals(Trade.State.SELLER_PUBLISHED_DEPOSIT_TX, trade.getTradeState());
        assertNull(trade.getErrorMessage());
    }

    @Test
    void aFailedTradeComesBackAtTheStartIfItsDepositIsConfirmed() {
        Trade trade = restoredTrade(depositTx.bitcoinSerialize());
        failedTradesManager.add(trade);
        confirmDeposit();

        tradeManager.onAllServicesInitialized();

        assertOpen(trade);
        assertEquals(Trade.State.DEPOSIT_CONFIRMED_IN_BLOCK_CHAIN, trade.getTradeState());
    }

    // For example by a payout which the support has made with the traders
    @Test
    void aFailedTradeWhoseDepositIsSpentStaysFailed() {
        Trade trade = restoredTrade(depositTx.bitcoinSerialize());
        failedTradesManager.add(trade);
        confirmDeposit();
        depositTx.getOutput(0).markAsSpent(new Transaction(PARAMS).addInput(depositTx.getOutput(0)));

        tradeManager.onAllServicesInitialized();

        assertFailed(trade);
    }

    // The user has decided that, after a warning
    @Test
    void aTradeWhichTheUserHasMovedWithItsDepositStaysFailed() {
        Trade trade = restoredTrade(depositTx.bitcoinSerialize());
        confirmDeposit();
        trade.applyDepositTx(depositTx);
        failedTradesManager.add(trade);

        tradeManager.onAllServicesInitialized();

        assertFailed(trade);
        verify(btcWalletService, never()).addAddressConfidenceListener(any());
    }

    @Test
    void aFailedTradeWithInvalidDataDoesNotStopTheStart() {
        Trade invalid = restoredTrade("invalid", new byte[]{1});
        Trade trade = restoredTrade(depositTx.bitcoinSerialize());
        failedTradesManager.add(invalid);
        failedTradesManager.add(trade);

        tradeManager.onAllServicesInitialized();

        assertFailed(invalid);
        assertFailed(trade);
        assertEquals(depositTx.getOutput(0).getScriptPubKey().getToAddress(PARAMS), captureListener().getAddress());
    }

    @Test
    void anOpenTradeWhoseDepositIsConfirmedStartsOnlyOnce() {
        Trade trade = addOpenTradeOnHold();
        confirmDeposit();

        tradeManager.onAllServicesInitialized();

        assertOpen(trade);
        verify(p2PService).addDecryptedDirectMessageListener(any(TradeProtocol.class));
    }

    // The offer of a maker stays open until the deposit, so an earlier attempt to take it can have failed
    @Test
    void anEarlierAttemptToTakeTheSameOfferStaysFailed() {
        Trade earlierAttempt = restoredTrade(new byte[0]);
        failedTradesManager.add(earlierAttempt);
        Trade trade = addOpenTradeOnHold();
        assertEquals(earlierAttempt.getId(), trade.getId());
        confirmDeposit();

        tradeManager.onAllServicesInitialized();

        assertEquals(List.of(trade), tradeManager.getTrades());
        assertEquals(List.of(earlierAttempt), failedTradesManager.getTrades());
        verify(p2PService).addDecryptedDirectMessageListener(any(TradeProtocol.class));
    }

    // The hold keeps the node from publishing the deposit, so only the watcher sees it
    private Trade addOpenTradeOnHold() {
        Trade trade = restoredTrade(depositTx.bitcoinSerialize());
        trade.applyDelayedPayoutTxBytes(new byte[]{1});
        tradeManager.getObservableList().add(trade);
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);
        return trade;
    }

    private void confirmDeposit() {
        TransactionConfidence confidence = depositTx.getConfidence();
        confidence.setAppearedAtChainHeight(100);
        when(btcWalletService.getTransaction(depositTx.getTxId())).thenReturn(depositTx);
        when(btcWalletService.getConfidenceForAddress(any())).thenReturn(confidence);
    }

    private AddressConfidenceListener captureListener() {
        ArgumentCaptor<AddressConfidenceListener> listener = ArgumentCaptor.forClass(AddressConfidenceListener.class);
        verify(btcWalletService).addAddressConfidenceListener(listener.capture());
        return listener.getValue();
    }

    private void assertOpen(Trade trade) {
        assertEquals(List.of(trade), tradeManager.getTrades());
        assertEquals(List.of(), failedTradesManager.getTrades());
        assertEquals(depositTx, trade.getDepositTx());
    }

    private void assertFailed(Trade trade) {
        assertEquals(List.of(), tradeManager.getTrades());
        assertEquals(trade, failedTradesManager.getTradeById(trade.getId()).orElseThrow());
    }

    // As after a restart, so without the services and the parsed deposit tx
    private Trade restoredTrade(byte[] finalizedDepositTx) {
        return restoredTrade("trade", finalizedDepositTx);
    }

    private Trade restoredTrade(String id, byte[] finalizedDepositTx) {
        Offer offer = make(a(OfferMaker.Offer, with(OfferMaker.id, id), with(OfferMaker.direction, OfferDirection.SELL)));
        ProcessModel stored = new ProcessModel(offer.getId(), "account-id",
                new PubKeyRing(Sig.generateKeyPair().getPublic(), Encryption.generateKeyPair().getPublic()));
        ProcessModel processModel = ProcessModel.fromProto(stored.toProtoMessage().toBuilder()
                .setFinalizedDepositTx(ByteString.copyFrom(finalizedDepositTx))
                .build(), null);
        Trade trade = new SellerAsMakerTrade(offer,
                Coin.valueOf(1_000) /* txFee */,
                Coin.valueOf(100) /* takerFee */,
                true,
                null /* arbitratorNodeAddress */,
                null /* mediatorNodeAddress */,
                null /* refundAgentNodeAddress */,
                btcWalletService,
                processModel,
                "uid");
        trade.setState(Trade.State.TAKER_PUBLISHED_TAKER_FEE_TX);
        return trade;
    }

    private static Transaction depositTx() {
        Transaction transaction = new Transaction(PARAMS);
        transaction.addInput(new TransactionInput(PARAMS, transaction, new byte[0],
                new TransactionOutPoint(PARAMS, 0, Sha256Hash.of(new byte[]{1}))));
        transaction.addOutput(Coin.valueOf(10_000), ScriptBuilder.createP2WPKHOutputScript(new ECKey()));
        return transaction;
    }
}
