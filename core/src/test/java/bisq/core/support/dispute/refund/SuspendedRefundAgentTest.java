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
package bisq.core.support.dispute.refund;

import bisq.core.btc.setup.WalletsSetup;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.TradeWalletService;
import bisq.core.dao.DaoFacade;
import bisq.core.dao.burningman.DelayedPayoutTxReceiverService;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.offer.OpenOfferManager;
import bisq.core.provider.mempool.MempoolService;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.support.SupportType;
import bisq.core.support.dispute.Dispute;
import bisq.core.support.dispute.DisputeResult;
import bisq.core.support.dispute.HeldAgentMessageService;
import bisq.core.support.dispute.messages.DisputeResultMessage;
import bisq.core.support.dispute.messages.PeerOpenedDisputeMessage;
import bisq.core.support.messages.ChatMessage;
import bisq.core.support.messages.SupportMessage;
import bisq.core.testutil.ManualTimer;
import bisq.core.trade.ClosedTradableManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.FailedTradesManager;
import bisq.core.trade.model.bisq_v1.Contract;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;

import bisq.network.p2p.DecryptedDirectMessageListener;
import bisq.network.p2p.DecryptedMessageWithPubKey;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.mailbox.MailboxMessageService;
import bisq.network.p2p.network.NetworkNode;

import bisq.common.FrameRateTimer;
import bisq.common.UserThread;
import bisq.common.config.Config;
import bisq.common.crypto.Encryption;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.KeyStorage;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.Sig;
import bisq.common.persistence.PersistenceManager;
import bisq.common.proto.persistable.PersistableEnvelope;

import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;

import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.property.SimpleIntegerProperty;

import java.io.File;

import java.util.List;
import java.util.Optional;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * An arbitration without a mediation and a banned refund agent, see
 * docs/specifications/dispute/suspended-dispute-agents.md.
 */
class SuspendedRefundAgentTest {
    private static final String TRADE_ID = "trade-id";
    private static final NodeAddress REFUND_AGENT = new NodeAddress("refundagent.onion", 9999);
    private static final NodeAddress TRADER = new NodeAddress("trader.onion", 9999);
    private static final String DEPOSIT_TX_ID = "ab".repeat(32);
    private static final String DELAYED_PAYOUT_TX_ID = "cd".repeat(32);

    @TempDir
    private File keyStorageDir;

    private final PubKeyRing refundAgent =
            new PubKeyRing(Sig.generateKeyPair().getPublic(), Encryption.generateKeyPair().getPublic());
    private final Trade trade = mock(Trade.class);
    private final FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
    private final RefundDisputeListService disputes = new RefundDisputeListService(persistenceManager());
    private RefundManager manager;
    private DecryptedDirectMessageListener messageListener;
    private PeerOpenedDisputeMessage message;

    @BeforeEach
    void setUp() {
        Res.setup();
        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        KeyRing keyRing = new KeyRing(new KeyStorage(keyStorageDir));
        Contract contract = mock(Contract.class);
        when(contract.getBuyerNodeAddress()).thenReturn(TRADER);
        when(contract.getSellerNodeAddress()).thenReturn(new NodeAddress("peer.onion", 9999));
        when(contract.getRefundAgentNodeAddress()).thenReturn(REFUND_AGENT);
        Transaction depositTx = transaction(DEPOSIT_TX_ID);
        Transaction delayedPayoutTx = transaction(DELAYED_PAYOUT_TX_ID);
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        when(trade.getId()).thenReturn(TRADE_ID);
        when(trade.getContract()).thenReturn(contract);
        when(trade.getDepositTx()).thenReturn(depositTx);
        when(trade.getDelayedPayoutTx(btcWalletService)).thenReturn(delayedPayoutTx);
        when(trade.getRefundAgentPubKeyRing()).thenReturn(refundAgent);
        when(trade.getRefundAgentNodeAddress()).thenReturn(REFUND_AGENT);
        when(trade.getProcessModel()).thenReturn(mock(ProcessModel.class));
        when(trade.getDisputeState()).thenReturn(Trade.DisputeState.NO_DISPUTE);
        TradeManager tradeManager = mock(TradeManager.class);
        when(tradeManager.getTradeById(TRADE_ID)).thenReturn(Optional.of(trade));

        MailboxMessageService mailboxMessageService = mock(MailboxMessageService.class);
        NetworkNode networkNode = mock(NetworkNode.class);
        when(networkNode.getNodeAddress()).thenReturn(TRADER);
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.getMailboxMessageService()).thenReturn(mailboxMessageService);
        when(p2PService.getNetworkNode()).thenReturn(networkNode);
        when(p2PService.getAddress()).thenReturn(TRADER);
        when(p2PService.isBootstrapped()).thenReturn(true);
        WalletsSetup walletsSetup = mock(WalletsSetup.class);
        when(walletsSetup.isDownloadComplete()).thenReturn(true);
        when(walletsSetup.hasSufficientPeersForBroadcast()).thenReturn(true);
        when(walletsSetup.downloadPercentageProperty()).thenReturn(new SimpleDoubleProperty());
        when(walletsSetup.numPeersProperty()).thenReturn(new SimpleIntegerProperty());
        ClosedTradableManager closedTradableManager = mock(ClosedTradableManager.class);
        when(closedTradableManager.getClosedTrades()).thenReturn(List.of());
        manager = new RefundManager(p2PService,
                mock(TradeWalletService.class),
                btcWalletService,
                walletsSetup,
                tradeManager,
                closedTradableManager,
                mock(FailedTradesManager.class),
                mock(OpenOfferManager.class),
                mock(DaoFacade.class),
                mock(DelayedPayoutTxReceiverService.class),
                keyRing,
                disputes,
                mock(Config.class),
                mock(PriceFeedService.class),
                mock(MempoolService.class),
                mock(RefundPayoutReceiptService.class),
                filterPolicyService,
                new HeldAgentMessageService(persistenceManager()));
        ArgumentCaptor<DecryptedDirectMessageListener> captor =
                ArgumentCaptor.forClass(DecryptedDirectMessageListener.class);
        verify(p2PService).addDecryptedDirectMessageListener(captor.capture());
        messageListener = captor.getValue();
        manager.onAllServicesInitialized();

        // As the refund agent creates it for the trader whose peer has opened an arbitration
        Dispute dispute = new Dispute(0,
                TRADE_ID,
                keyRing.getPubKeyRing().hashCode(),
                true,
                true,
                keyRing.getPubKeyRing(),
                0,
                0,
                contract,
                null,
                new byte[]{1},
                null,
                DEPOSIT_TX_ID,
                null,
                "",
                null,
                null,
                refundAgent,
                false,
                SupportType.REFUND);
        dispute.setDelayedPayoutTxId(DELAYED_PAYOUT_TX_ID);
        message = new PeerOpenedDisputeMessage(dispute, REFUND_AGENT, "uid", SupportType.REFUND);
    }

    @AfterEach
    void tearDown() {
        UserThread.setTimerClass(FrameRateTimer.class);
        ManualTimer.clear();
    }

    @Test
    void theTraderAcceptsAnArbitrationOfThePeerWithoutAMediation() {
        receive(message);

        assertEquals(1, disputes.getDisputeList().size());
        verify(trade).setDisputeState(Trade.DisputeState.REFUND_REQUEST_STARTED_BY_PEER);
    }

    @Test
    void theCaseOfABannedRefundAgentWaits() {
        when(filterPolicyService.isRefundAgentBanned(REFUND_AGENT)).thenReturn(true);

        receive(message);

        assertEquals(0, disputes.getDisputeList().size());
        verify(trade, never()).setDisputeState(any());
        assertEquals(List.of(TRADE_ID), manager.getTradeIdsOfHeldMessages());
    }

    @Test
    void aResultWhichArrivesBeforeItsDisputeWaitsIfTheBanBeginsBeforeItIsTriedAgain() {
        Dispute dispute = message.getDispute();
        DisputeResult result = new DisputeResult(TRADE_ID, dispute.getTraderId());
        result.setChatMessage(new ChatMessage(SupportType.REFUND, TRADE_ID, dispute.getTraderId(), false, "result", REFUND_AGENT));
        receive(new DisputeResultMessage(result,
                REFUND_AGENT,
                result.getChatMessage().getUid(),
                SupportType.REFUND,
                refundAgent.getSignaturePubKey()));
        disputes.getDisputeList().add(dispute);
        when(filterPolicyService.isRefundAgentBanned(REFUND_AGENT)).thenReturn(true);

        ManualTimer.latest().fire();

        assertNull(dispute.getDisputeResultProperty().get());
        assertEquals(List.of(TRADE_ID), manager.getTradeIdsOfHeldMessages());
    }

    private void receive(SupportMessage message) {
        messageListener.onDirectMessage(new DecryptedMessageWithPubKey(message, refundAgent.getSignaturePubKey()),
                REFUND_AGENT);
    }

    private static Transaction transaction(String txId) {
        Transaction transaction = mock(Transaction.class);
        when(transaction.getTxId()).thenReturn(Sha256Hash.wrap(txId));
        return transaction;
    }

    @SuppressWarnings("unchecked")
    private static <T extends PersistableEnvelope> PersistenceManager<T> persistenceManager() {
        return mock(PersistenceManager.class);
    }
}
