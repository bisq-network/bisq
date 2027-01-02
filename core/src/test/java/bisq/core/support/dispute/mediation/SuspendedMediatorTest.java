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
package bisq.core.support.dispute.mediation;

import bisq.core.btc.setup.WalletsSetup;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.TradeWalletService;
import bisq.core.dao.DaoFacade;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.offer.OpenOfferManager;
import bisq.core.proto.network.CoreNetworkProtoResolver;
import bisq.core.proto.persistable.CorePersistenceProtoResolver;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.support.SupportType;
import bisq.core.support.dispute.Dispute;
import bisq.core.support.dispute.DisputeResult;
import bisq.core.support.dispute.HeldAgentMessageList;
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

import bisq.network.p2p.AckMessage;
import bisq.network.p2p.DecryptedDirectMessageListener;
import bisq.network.p2p.DecryptedMessageWithPubKey;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.mailbox.MailboxMessage;
import bisq.network.p2p.mailbox.MailboxMessageService;
import bisq.network.p2p.messaging.DecryptedMailboxListener;
import bisq.network.p2p.network.NetworkNode;

import bisq.common.FrameRateTimer;
import bisq.common.UserThread;
import bisq.common.app.Version;
import bisq.common.config.Config;
import bisq.common.crypto.Encryption;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.KeyStorage;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.Sig;
import bisq.common.persistence.PersistenceManager;
import bisq.common.proto.persistable.PersistableEnvelope;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;

import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleObjectProperty;

import java.time.Clock;

import java.io.File;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What the node of a trader does with a banned mediator in an open trade, see
 * docs/specifications/dispute/suspended-dispute-agents.md.
 */
class SuspendedMediatorTest {
    private static final String TRADE_ID = "trade-id";
    private static final NodeAddress MEDIATOR = new NodeAddress("mediator.onion", 9999);
    private static final NodeAddress TRADER = new NodeAddress("trader.onion", 9999);
    private static final String DEPOSIT_TX_ID = "ab".repeat(32);
    private static final String DELAYED_PAYOUT_TX_ID = "cd".repeat(32);

    @TempDir
    private File keyStorageDir;

    private final PubKeyRing mediator = pubKeyRing();
    private final Trade trade = mock(Trade.class);
    private final TradeManager tradeManager = mock(TradeManager.class);
    private final FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
    private final MailboxMessageService mailboxMessageService = mock(MailboxMessageService.class);
    private final MediationDisputeListService disputes = new MediationDisputeListService(persistenceManager());
    // What the node has written to disk, or null
    private protobuf.PersistableEnvelope heldMessagesOnDisk;
    private HeldAgentMessageService heldMessages = loadHeldMessages();
    private final ProcessModel processModel = mock(ProcessModel.class);
    private KeyRing keyRing;
    private MediationManager manager;
    private DecryptedDirectMessageListener directMessageListener;
    private DecryptedMailboxListener mailboxListener;
    private Runnable policyListener;
    private MockedStatic<Version> version;

    @BeforeEach
    void setUp() {
        Res.setup();
        version = mockStatic(Version.class, CALLS_REAL_METHODS);
        version.when(Version::getP2PMessageVersion).thenReturn(10);
        ManualTimer.clear();
        UserThread.setTimerClass(ManualTimer.class);
        keyRing = new KeyRing(new KeyStorage(keyStorageDir));
        when(trade.getId()).thenReturn(TRADE_ID);
        when(trade.getMediatorPubKeyRing()).thenReturn(mediator);
        when(trade.getMediatorNodeAddress()).thenReturn(MEDIATOR);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getDisputeState()).thenReturn(Trade.DisputeState.NO_DISPUTE);
        when(trade.disputeStateProperty()).thenReturn(new SimpleObjectProperty<>(Trade.DisputeState.NO_DISPUTE));
        when(trade.mediationResultStateProperty()).thenReturn(new SimpleObjectProperty<>());
        when(trade.statePhaseProperty()).thenReturn(new SimpleObjectProperty<>());
        when(tradeManager.getTradeById(TRADE_ID)).thenReturn(Optional.of(trade));
        manager = startManager();
    }

    @AfterEach
    void tearDown() {
        version.close();
        UserThread.setTimerClass(FrameRateTimer.class);
        ManualTimer.clear();
    }

    @Test
    void theMessagesOfABannedMediatorWaitUntilTheBanEnds() {
        Dispute dispute = disputeOfPeer();
        ChatMessage chatMessage = chatMessage("chat");
        DisputeResultMessage result = result(dispute);
        setBanned(true);

        receive(new PeerOpenedDisputeMessage(dispute, MEDIATOR, "opened", SupportType.MEDIATION), mediator);
        receive(chatMessage, mediator);
        receive(result, mediator);

        assertTrue(disputes.getDisputeList().getList().isEmpty());
        verify(trade, never()).setDisputeState(any());
        // The mediator learns that the messages were processed only once they are
        verify(mailboxMessageService, never()).sendEncryptedMailboxMessage(any(), any(), any(), any());

        setBanned(false);

        assertEquals(List.of(dispute), disputes.getDisputeList().getList());
        verify(trade).setDisputeState(Trade.DisputeState.MEDIATION_STARTED_BY_PEER);
        assertTrue(dispute.getChatMessages().stream().anyMatch(m -> m.getUid().equals(chatMessage.getUid())));
        assertEquals(result.getDisputeResult(), dispute.getDisputeResultProperty().get());
        assertTrue(heldMessages.getMessages(SupportType.MEDIATION).isEmpty());
        ArgumentCaptor<MailboxMessage> acks = ArgumentCaptor.forClass(MailboxMessage.class);
        verify(mailboxMessageService, atLeastOnce())
                .sendEncryptedMailboxMessage(any(), any(), acks.capture(), any());
        assertTrue(acks.getAllValues().stream().allMatch(ack -> ((AckMessage) ack).isSuccess()));
    }

    @Test
    void aStoredMailboxMessageLeavesTheMailboxAndOutlastsARestart() {
        disputes.getDisputeList().add(disputeOfPeer());
        setBanned(true);
        ChatMessage message = chatMessage("from the mailbox");

        mailboxListener.onMailboxMessageAdded(new DecryptedMessageWithPubKey(message, mediator.getSignaturePubKey()),
                MEDIATOR);

        verify(mailboxMessageService).removeMailboxMsg(message);
        // The next start has nothing but the messages on disk
        heldMessages = loadHeldMessages();
        manager = startManager();
        assertFalse(hasMessage(message));
        setBanned(false);
        assertTrue(hasMessage(message));
        assertTrue(loadHeldMessages().getMessages(SupportType.MEDIATION).isEmpty());
    }

    @Test
    void aMessageWhichArrivesBeforeItsDisputeWaitsIfTheBanBeginsBeforeItIsTriedAgain() {
        Dispute dispute = disputeOfPeer();
        ChatMessage chatMessage = chatMessage("chat");
        DisputeResultMessage result = result(dispute);
        receive(chatMessage, mediator);
        ManualTimer retryOfChatMessage = ManualTimer.latest();
        receive(result, mediator);
        ManualTimer retryOfResult = ManualTimer.latest();
        disputes.getDisputeList().add(dispute);
        setBanned(true);

        retryOfChatMessage.fire();
        retryOfResult.fire();

        assertFalse(hasMessage(chatMessage));
        assertNull(dispute.getDisputeResultProperty().get());
        verify(mailboxMessageService, never()).sendEncryptedMailboxMessage(any(), any(), any(), any());

        setBanned(false);

        assertTrue(hasMessage(chatMessage));
        assertEquals(result.getDisputeResult(), dispute.getDisputeResultProperty().get());
    }

    @Test
    void aMessageWhichHasWaitedIsTriedAgainIfItsDisputeIsStillMissing() {
        ChatMessage message = chatMessage("chat");
        receive(message, mediator);
        ManualTimer retryBeforeTheBan = ManualTimer.latest();
        setBanned(true);
        retryBeforeTheBan.fire();

        setBanned(false);

        ManualTimer retryAfterTheBan = ManualTimer.latest();
        assertNotSame(retryBeforeTheBan, retryAfterTheBan);
        disputes.getDisputeList().add(disputeOfPeer());
        retryAfterTheBan.fire();
        assertTrue(hasMessage(message));
    }

    @Test
    void theStoredMessagesKeepTheirSenderAndOrder() {
        setBanned(true);
        receive(chatMessage("first"), mediator);
        receive(chatMessage("second"), mediator);
        HeldAgentMessageList list = new HeldAgentMessageList();
        list.getMessages().addAll(heldMessages.getMessages(SupportType.MEDIATION));

        HeldAgentMessageList restored = fromProto((protobuf.PersistableEnvelope) list.toProtoMessage());

        assertEquals(List.of("first", "second"), restored.getMessages().stream()
                .map(message -> ((ChatMessage) message.getNetworkEnvelope()).getMessage())
                .toList());
        assertTrue(restored.getMessages().stream()
                .allMatch(message -> message.getSignaturePubKey().equals(mediator.getSignaturePubKey())));
    }

    // Anybody can send a message about the trade, and it must not wait under the name of the mediator
    @Test
    void onlyAMessageOfTheMediatorOfTheTradeWaits() {
        setBanned(true);

        receive(chatMessage("chat"), pubKeyRing());

        assertTrue(heldMessages.getMessages(SupportType.MEDIATION).isEmpty());
    }

    @Test
    void theNodeOfABannedMediatorGoesOn() {
        when(trade.getMediatorPubKeyRing()).thenReturn(keyRing.getPubKeyRing());
        setBanned(true);

        assertFalse(manager.isAgentSuspended(trade));
    }

    @Test
    void aBannedMediatorCannotStoreMessagesWithoutLimit() {
        setBanned(true);
        ChatMessage first = chatMessage("first");
        receive(first, mediator);
        receive(first, mediator);
        assertEquals(1, heldMessages.getMessages(SupportType.MEDIATION).size());

        for (int i = 0; i < 100; i++) {
            receive(chatMessage("chat"), mediator);
        }

        assertEquals(50, heldMessages.getMessages(SupportType.MEDIATION).size());

        // The messages of the refund agent of the trade have a limit of their own
        ChatMessage ofRefundAgent = new ChatMessage(SupportType.REFUND, TRADE_ID, 1, false, "chat", MEDIATOR);
        heldMessages.add(new DecryptedMessageWithPubKey(ofRefundAgent, pubKeyRing().getSignaturePubKey()));
        assertEquals(1, heldMessages.getMessages(SupportType.REFUND).size());
    }

    // It would move the completed trade back to the open trades
    @Test
    void aDisputeWhichWaitedIsDroppedIfTheTradeIsCompletedMeanwhile() {
        setBanned(true);
        receive(new PeerOpenedDisputeMessage(disputeOfPeer(), MEDIATOR, "opened", SupportType.MEDIATION), mediator);
        when(trade.isPayoutPublished()).thenReturn(true);

        setBanned(false);

        assertTrue(disputes.getDisputeList().getList().isEmpty());
        assertTrue(heldMessages.getMessages(SupportType.MEDIATION).isEmpty());
        verify(trade, never()).setDisputeState(any());
    }

    // A handler which ran would have stored the dispute
    @Test
    void noDisputeIsOpenedWithABannedMediator() {
        setBanned(true);
        List<String> errors = new ArrayList<>();

        manager.sendOpenNewDisputeMessage(disputeOfPeer(), false, () -> {
        }, (errorMessage, throwable) -> errors.add(errorMessage));

        assertEquals(List.of(Res.get("support.agentSuspended")), errors);
        assertTrue(disputes.getDisputeList().getList().isEmpty());
        verify(mailboxMessageService, never()).sendEncryptedMailboxMessage(any(), any(), any(), any());
    }

    @Test
    void noChatMessageIsSentToABannedMediator() {
        disputes.getDisputeList().add(disputeOfPeer());
        setBanned(true);

        ChatMessage message = chatMessage("chat");
        manager.sendChatMessage(message);

        verify(mailboxMessageService, never()).sendEncryptedMailboxMessage(any(), any(), any(), any());
        assertEquals(Optional.of(Res.get("support.agentSuspended")), manager.findReasonNotToSend(TRADE_ID));

        setBanned(false);
        manager.sendChatMessage(message);

        verify(mailboxMessageService).sendEncryptedMailboxMessage(any(), any(), any(), any());
        assertEquals(Optional.empty(), manager.findReasonNotToSend(TRADE_ID));
    }

    @Test
    void theUserLearnsThatAMessageWaits() {
        disputes.getDisputeList().add(disputeOfPeer());
        setBanned(true);
        receive(chatMessage("first"), mediator);
        receive(chatMessage("second"), mediator);
        assertEquals(List.of(TRADE_ID), manager.getTradeIdsOfHeldMessages());

        // Also after a restart
        manager = startManager();
        assertEquals(List.of(TRADE_ID), manager.getTradeIdsOfHeldMessages());

        setBanned(false);
        assertEquals(List.of(), manager.getTradeIdsOfHeldMessages());
    }

    private void setBanned(boolean isBanned) {
        when(filterPolicyService.isMediatorBanned(MEDIATOR)).thenReturn(isBanned);
        policyListener.run();
    }

    private void receive(SupportMessage message, PubKeyRing sender) {
        directMessageListener.onDirectMessage(new DecryptedMessageWithPubKey(message, sender.getSignaturePubKey()),
                MEDIATOR);
    }

    private boolean hasMessage(ChatMessage message) {
        return disputes.getDisputeList().getList().get(0).getChatMessages().stream()
                .anyMatch(chatMessage -> chatMessage.getUid().equals(message.getUid()));
    }

    private HeldAgentMessageService loadHeldMessages() {
        PersistenceManager<HeldAgentMessageList> persistenceManager = persistenceManager();
        AtomicReference<HeldAgentMessageList> list = new AtomicReference<>();
        doAnswer(invocation -> {
            list.set(invocation.getArgument(0));
            return null;
        }).when(persistenceManager).initialize(any(), any(PersistenceManager.Source.class));
        doAnswer(invocation -> {
            heldMessagesOnDisk = (protobuf.PersistableEnvelope) list.get().toProtoMessage();
            return null;
        }).when(persistenceManager).requestPersistence();
        doAnswer(invocation -> {
            if (heldMessagesOnDisk == null) {
                invocation.<Runnable>getArgument(1).run();
            } else {
                invocation.<Consumer<HeldAgentMessageList>>getArgument(0).accept(fromProto(heldMessagesOnDisk));
            }
            return null;
        }).when(persistenceManager).readPersisted(any(), any());
        HeldAgentMessageService service = new HeldAgentMessageService(persistenceManager);
        service.readPersisted(() -> {
        });
        return service;
    }

    private static HeldAgentMessageList fromProto(protobuf.PersistableEnvelope proto) {
        return (HeldAgentMessageList) new CorePersistenceProtoResolver(null,
                new CoreNetworkProtoResolver(Clock.systemDefaultZone())).fromProto(proto);
    }

    private MediationManager startManager() {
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
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        Transaction delayedPayoutTx = transaction(DELAYED_PAYOUT_TX_ID);
        when(trade.getDelayedPayoutTx(btcWalletService)).thenReturn(delayedPayoutTx);
        MediationManager mediationManager = new MediationManager(p2PService,
                mock(TradeWalletService.class),
                btcWalletService,
                walletsSetup,
                tradeManager,
                closedTradableManager,
                mock(FailedTradesManager.class),
                mock(OpenOfferManager.class),
                mock(DaoFacade.class),
                keyRing,
                disputes,
                mock(Config.class),
                mock(PriceFeedService.class),
                filterPolicyService,
                heldMessages);
        ArgumentCaptor<DecryptedDirectMessageListener> directCaptor =
                ArgumentCaptor.forClass(DecryptedDirectMessageListener.class);
        verify(p2PService).addDecryptedDirectMessageListener(directCaptor.capture());
        directMessageListener = directCaptor.getValue();
        ArgumentCaptor<DecryptedMailboxListener> mailboxCaptor = ArgumentCaptor.forClass(DecryptedMailboxListener.class);
        verify(mailboxMessageService, atLeastOnce())
                .addDecryptedMailboxListener(mailboxCaptor.capture());
        mailboxListener = mailboxCaptor.getValue();
        mediationManager.onAllServicesInitialized();
        ArgumentCaptor<Runnable> policyCaptor = ArgumentCaptor.forClass(Runnable.class);
        verify(filterPolicyService, atLeastOnce()).addListener(policyCaptor.capture());
        policyListener = policyCaptor.getValue();
        return mediationManager;
    }

    // As the mediator creates it for the trader whose peer has opened a mediation
    private Dispute disputeOfPeer() {
        Contract contract = mock(Contract.class);
        when(contract.getBuyerNodeAddress()).thenReturn(TRADER);
        when(contract.getSellerNodeAddress()).thenReturn(new NodeAddress("peer.onion", 9999));
        when(contract.getMediatorNodeAddress()).thenReturn(MEDIATOR);
        when(trade.getContract()).thenReturn(contract);
        Transaction depositTx = transaction(DEPOSIT_TX_ID);
        when(trade.getDepositTx()).thenReturn(depositTx);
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
                mediator,
                false,
                SupportType.MEDIATION);
        dispute.setDelayedPayoutTxId(DELAYED_PAYOUT_TX_ID);
        return dispute;
    }

    private ChatMessage chatMessage(String text) {
        return new ChatMessage(SupportType.MEDIATION, TRADE_ID, keyRing.getPubKeyRing().hashCode(), false, text, MEDIATOR);
    }

    private DisputeResultMessage result(Dispute dispute) {
        DisputeResult result = new DisputeResult(TRADE_ID, dispute.getTraderId());
        result.setBuyerPayoutAmount(Coin.valueOf(80_000));
        result.setSellerPayoutAmount(Coin.valueOf(30_000));
        result.setChatMessage(chatMessage("result"));
        return new DisputeResultMessage(result,
                MEDIATOR,
                result.getChatMessage().getUid(),
                SupportType.MEDIATION,
                mediator.getSignaturePubKey());
    }

    private static Transaction transaction(String txId) {
        Transaction transaction = mock(Transaction.class);
        when(transaction.getTxId()).thenReturn(Sha256Hash.wrap(txId));
        return transaction;
    }

    private static PubKeyRing pubKeyRing() {
        return new PubKeyRing(Sig.generateKeyPair().getPublic(), Encryption.generateKeyPair().getPublic());
    }

    @SuppressWarnings("unchecked")
    private static <T extends PersistableEnvelope> PersistenceManager<T> persistenceManager() {
        return mock(PersistenceManager.class);
    }
}
