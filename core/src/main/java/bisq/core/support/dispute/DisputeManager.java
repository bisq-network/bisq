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

package bisq.core.support.dispute;

import bisq.core.btc.setup.WalletsSetup;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.Restrictions;
import bisq.core.btc.wallet.TradeWalletService;
import bisq.core.dao.DaoFacade;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.CurrencyUtil;
import bisq.core.locale.Res;
import bisq.core.monetary.Altcoin;
import bisq.core.monetary.Price;
import bisq.core.offer.OpenOfferManager;
import bisq.core.offer.bisq_v1.OfferPayload;
import bisq.core.provider.price.MarketPrice;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.support.SupportManager;
import bisq.core.support.dispute.mediation.MediationResultState;
import bisq.core.support.dispute.messages.DisputeResultMessage;
import bisq.core.support.dispute.messages.OpenNewDisputeMessage;
import bisq.core.support.dispute.messages.PeerOpenedDisputeMessage;
import bisq.core.support.messages.ChatMessage;
import bisq.core.support.messages.SupportMessage;
import bisq.core.trade.ClosedTradableManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.FailedTradesManager;
import bisq.core.trade.model.bisq_v1.Contract;
import bisq.core.trade.model.bisq_v1.Trade;

import bisq.network.p2p.BootstrapListener;
import bisq.network.p2p.DecryptedMessageWithPubKey;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.SendMailboxMessageListener;

import bisq.common.UserThread;
import bisq.common.app.Version;
import bisq.common.config.Config;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.PubKeyRing;
import bisq.common.handlers.FaultHandler;
import bisq.common.handlers.ResultHandler;
import bisq.common.util.MathUtils;
import bisq.common.util.Tuple2;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.utils.Fiat;

import javafx.beans.property.IntegerProperty;

import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import java.security.KeyPair;
import java.security.PublicKey;

import java.time.Instant;

import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

import static bisq.core.trade.validation.DelayedPayoutTxValidation.checkDelayedPayoutTx;
import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;

@Slf4j
public abstract class DisputeManager<T extends DisputeList<Dispute>> extends SupportManager {
    protected final TradeWalletService tradeWalletService;
    protected final BtcWalletService btcWalletService;
    protected final TradeManager tradeManager;
    protected final ClosedTradableManager closedTradableManager;
    private final FailedTradesManager failedTradesManager;
    protected final OpenOfferManager openOfferManager;
    protected final PubKeyRing pubKeyRing;
    protected final DisputeListService<T> disputeListService;
    private final Config config;
    private final PriceFeedService priceFeedService;
    protected final FilterPolicyService filterPolicyService;
    private final HeldAgentMessageService heldAgentMessageService;
    protected final DaoFacade daoFacade;
    protected String pendingOutgoingMessage;

    @Getter
    protected final ObservableList<DisputeValidation.ValidationException> validationExceptions =
            FXCollections.observableArrayList();
    // Open trades without a dispute of this type for which we refused a dispute that the peer opened, because it was
    // not addressed to us. The UI tells the trader.
    @Getter
    private final ObservableList<String> tradeIdsOfRefusedPeerDisputes = FXCollections.observableArrayList();
    // The trades for which a message of a suspended agent waits
    @Getter
    private final ObservableList<String> tradeIdsOfHeldMessages = FXCollections.observableArrayList();
    @Getter
    private final KeyPair signatureKeyPair;


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor

    ///////////////////////////////////////////////////////////////////////////////////////////

    public DisputeManager(P2PService p2PService,
                          TradeWalletService tradeWalletService,
                          BtcWalletService btcWalletService,
                          WalletsSetup walletsSetup,
                          TradeManager tradeManager,
                          ClosedTradableManager closedTradableManager,
                          FailedTradesManager failedTradesManager,
                          OpenOfferManager openOfferManager,
                          DaoFacade daoFacade,
                          KeyRing keyRing,
                          DisputeListService<T> disputeListService,
                          Config config,
                          PriceFeedService priceFeedService,
                          FilterPolicyService filterPolicyService,
                          HeldAgentMessageService heldAgentMessageService) {
        super(p2PService, walletsSetup);

        this.tradeWalletService = tradeWalletService;
        this.btcWalletService = btcWalletService;
        this.tradeManager = tradeManager;
        this.closedTradableManager = closedTradableManager;
        this.failedTradesManager = failedTradesManager;
        this.openOfferManager = openOfferManager;
        this.daoFacade = daoFacade;
        this.pubKeyRing = keyRing.getPubKeyRing();
        signatureKeyPair = keyRing.getSignatureKeyPair();
        this.disputeListService = disputeListService;
        this.config = config;
        this.priceFeedService = priceFeedService;
        this.filterPolicyService = filterPolicyService;
        this.heldAgentMessageService = heldAgentMessageService;
        clearPendingMessage();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Implement template methods

    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public void requestPersistence() {
        disputeListService.requestPersistence();
    }

    @Override
    public NodeAddress getPeerNodeAddress(ChatMessage message) {
        Optional<Dispute> disputeOptional = findDispute(message);
        if (disputeOptional.isEmpty()) {
            log.warn("Could not find dispute for tradeId = {} traderId = {}",
                    message.getTradeId(), message.getTraderId());
            return null;
        }
        return getNodeAddressPubKeyRingTuple(disputeOptional.get()).first;
    }

    @Override
    public PubKeyRing getPeerPubKeyRing(ChatMessage message) {
        Optional<Dispute> disputeOptional = findDispute(message);
        if (disputeOptional.isEmpty()) {
            log.warn("Could not find dispute for tradeId = {} traderId = {}",
                    message.getTradeId(), message.getTraderId());
            return null;
        }

        return getNodeAddressPubKeyRingTuple(disputeOptional.get()).second;
    }

    @Override
    public List<ChatMessage> getAllChatMessages(String tradeId) {
        return getDisputeList().stream()
                .filter(dispute -> dispute.getTradeId().equals(tradeId))
                .flatMap(dispute -> dispute.getChatMessages().stream())
                .collect(Collectors.toList());
    }

    @Override
    public boolean channelOpen(ChatMessage message) {
        return findDispute(message).isPresent();
    }

    @Override
    public void addAndPersistChatMessage(ChatMessage message) {
        findDispute(message).ifPresent(dispute -> {
            if (dispute.getChatMessages().stream().noneMatch(m -> m.getUid().equals(message.getUid()))) {
                dispute.addAndPersistChatMessage(message);
                requestPersistence();
            } else {
                log.warn("We got a chatMessage that we have already stored. UId = {} TradeId = {}",
                        message.getUid(), message.getTradeId());
            }
        });
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Abstract methods

    ///////////////////////////////////////////////////////////////////////////////////////////

    // We get that message at both peers. The dispute object is in context of the trader
    public abstract void onDisputeResultMessage(DisputeResultMessage disputeResultMessage,
                                                PublicKey senderSignaturePubKey);

    @Nullable
    public abstract NodeAddress getAgentNodeAddress(Dispute dispute);

    @Nullable
    protected abstract PubKeyRing getExpectedAgentPubKeyRing(Trade trade);

    @Nullable
    protected abstract NodeAddress getAgentNodeAddress(Trade trade);

    protected abstract boolean isAgentBanned(@Nullable NodeAddress agentNodeAddress);

    protected abstract Trade.DisputeState getDisputeStateStartedByPeer();

    /**
     * Whether a dispute that the peer opened may start in a trade with the given dispute state.
     */
    protected boolean isDisputeStartedByPeerAllowed(Trade.DisputeState disputeState) {
        return true;
    }

    public abstract void cleanupDisputes();

    protected abstract String getDisputeInfo(Dispute dispute);

    protected abstract String getDisputeIntroForPeer(String disputeInfo);

    protected abstract String getDisputeIntroForDisputeCreator(String disputeInfo);


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Delegates for disputeListService

    ///////////////////////////////////////////////////////////////////////////////////////////

    public IntegerProperty getNumOpenDisputes() {
        return disputeListService.getNumOpenDisputes();
    }

    public ObservableList<Dispute> getDisputesAsObservableList() {
        return disputeListService.getObservableList();
    }

    public String getNrOfDisputes(boolean isBuyer, Contract contract) {
        return disputeListService.getNrOfDisputes(isBuyer, contract);
    }

    protected T getDisputeList() {
        return disputeListService.getDisputeList();
    }

    public Set<String> getDisputedTradeIds() {
        return disputeListService.getDisputedTradeIds();
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // API

    ///////////////////////////////////////////////////////////////////////////////////////////

    public void onAllServicesInitialized() {
        super.onAllServicesInitialized();
        disputeListService.onAllServicesInitialized();

        p2PService.addP2PServiceListener(new BootstrapListener() {
            @Override
            public void onDataReceived() {
                tryApplyMessages();
                checkDisputesForUpdates();
            }
        });

        walletsSetup.downloadPercentageProperty().addListener((observable, oldValue, newValue) -> {
            if (walletsSetup.isDownloadComplete())
                tryApplyMessages();
        });

        walletsSetup.numPeersProperty().addListener((observable, oldValue, newValue) -> {
            if (walletsSetup.hasSufficientPeersForBroadcast()) {
                tryApplyMessages();
            }
        });

        filterPolicyService.addListener(this::tryApplyMessages);

        tryApplyMessages();
        cleanupDisputes();

        List<Dispute> disputes = getDisputeList().getList();
        disputes.forEach(dispute -> {
            try {
                DisputeValidation.validateNodeAddresses(dispute, config);
                if (dispute.isUsingLegacyBurningMan()) {
                    DisputeValidation.validateDonationAddressMatchesAnyPastParamValues(dispute, dispute.getDonationAddressOfDelayedPayoutTx(), daoFacade);
                }
            } catch (DisputeValidation.AddressException | DisputeValidation.NodeAddressException e) {
                log.error(e.toString());
                validationExceptions.add(e);
            }
        });

        DisputeValidation.testIfAnyDisputeTriedReplay(disputes,
                disputeReplayException -> {
                    log.error(disputeReplayException.toString());
                    validationExceptions.add(disputeReplayException);
                });

        maybeClearSensitiveData();
    }

    private void checkDisputesForUpdates() {
        List<Dispute> disputes = getDisputeList().getList();
        disputes.forEach(dispute -> {
            if (dispute.isResultProposed()) {
                // an open dispute where the mediator has proposed a result.  has the trade moved on?
                // if so, dispute can close and the mediator needs to be informed so they can close their ticket.
                tradeManager.getTradeById(dispute.getTradeId()).ifPresentOrElse(
                        t -> checkForMediatedTradePayout(t, dispute),
                        () -> findClosedTrade(dispute.getTradeId()).ifPresent(
                                t -> checkForMediatedTradePayout(t, dispute)));
            }
        });
    }

    protected void checkForMediatedTradePayout(Trade trade, Dispute dispute) {
        if (trade.disputeStateProperty().get().isArbitrated() || trade.getTradePhase() == Trade.Phase.PAYOUT_PUBLISHED) {
            disputedTradeUpdate(trade.getDisputeState().toString(), dispute, true);
        } else {
            // user accepted/rejected mediation proposal (before lockup period has expired)
            trade.mediationResultStateProperty().addListener((observable, oldValue, newValue) -> {
                if (newValue == MediationResultState.MEDIATION_RESULT_ACCEPTED ||
                        newValue == MediationResultState.MEDIATION_RESULT_REJECTED) {
                    disputedTradeUpdate(newValue.toString(), dispute, false);
                }
            });
            // user rejected mediation after lockup period: opening arbitration
            trade.disputeStateProperty().addListener((observable, oldValue, newValue) -> {
                if (newValue.isArbitrated()) {
                    disputedTradeUpdate(newValue.toString(), dispute, true);
                }
            });
            // trade paid out through mediation
            trade.statePhaseProperty().addListener((observable, oldValue, newValue) -> {
                if (newValue == Trade.Phase.PAYOUT_PUBLISHED) {
                    disputedTradeUpdate(newValue.toString(), dispute, true);
                }
            });
        }
    }

    public boolean isTrader(Dispute dispute) {
        return pubKeyRing.equals(dispute.getTraderPubKeyRing());
    }


    public Optional<Dispute> findOwnDispute(String tradeId) {
        T disputeList = getDisputeList();
        if (disputeList == null) {
            log.warn("disputes is null");
            return Optional.empty();
        }
        return disputeList.stream().filter(e -> e.getTradeId().equals(tradeId)).findAny();
    }

    public void maybeClearSensitiveData() {
        log.info("{} checking closed disputes eligibility for having sensitive data cleared", super.getClass().getSimpleName());
        Instant safeDate = closedTradableManager.getSafeDateForSensitiveDataClearing();
        getDisputeList().getList().stream()
                .filter(e -> e.isClosed())
                .filter(e -> e.getOpeningDate().toInstant().isBefore(safeDate))
                .forEach(Dispute::maybeClearSensitiveData);
        requestPersistence();
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Message handler

    ///////////////////////////////////////////////////////////////////////////////////////////

    public boolean agentCheckDisputeHealth(Dispute disputeToCheck) {
        // checking from the agent perspective only
        if (disputeToCheck.getChatMessages().stream().anyMatch(ChatMessage::isSenderIsTrader)) {
            return true;
        }
        // consider only messages which have been transmitted
        List<ChatMessage> transmittedMessages = disputeToCheck.getChatMessages().stream()
                .filter(e -> !e.isSystemMessage())
                .filter(e -> !e.getStoredInMailboxProperty().get())
                .collect(Collectors.toList());
        if (transmittedMessages.size() == 0) {
            return true;
        }
        // dispute is healthy if any transmitted message has been ACKd by the peer
        return transmittedMessages.stream()
                .anyMatch(e -> e.acknowledgedProperty().get());
    }

    // dispute agent receives that from trader who opens dispute
    protected void onOpenNewDisputeMessage(OpenNewDisputeMessage openNewDisputeMessage,
                                           PublicKey senderSignaturePubKey) {
        T disputeList = getDisputeList();
        if (disputeList == null) {
            log.warn("disputes is null");
            return;
        }

        String errorMessage = null;
        Dispute dispute = openNewDisputeMessage.getDispute();
        if (dispute == null) {
            log.warn("Ignoring {} because dispute is null", openNewDisputeMessage.getClass().getSimpleName());
            return;
        }

        boolean senderValidated = false;
        try {
            checkArgument(dispute.getSupportType() == openNewDisputeMessage.getSupportType(),
                    "Support type of dispute must match openNewDisputeMessage.getSupportType()");
            checkArgument(dispute.getDisputeState() == Dispute.State.NEW,
                    "Support state of dispute must be NEW at opening dispute");
            checkArgument(dispute.disputeResultProperty().get() == null,
                    "Dispute result must be absent at opening dispute");
            checkArgument(dispute.getDisputePayoutTxId() == null,
                    "Dispute payout transaction ID must be absent at opening dispute");

            checkArgument(isDisputeOpenerSignaturePubKeyValid(dispute,
                            senderSignaturePubKey,
                            openNewDisputeMessage.getClass().getSimpleName()),
                    "Signature validation failed");

            DisputeValidation.validateDisputeData(dispute, btcWalletService);
            DisputeValidation.validateNodeAddresses(dispute, config);
            DisputeValidation.validateDisputeOpenerIsTrader(dispute, openNewDisputeMessage.getSenderNodeAddress());
            senderValidated = true;
            // We keep disputes by trade ID and trader ID. Under the trader ID of another key ring, the opener's dispute
            // would take the place of the other trader's dispute. The trader's node checks the same in
            // isPeerOpenedDisputeRefused.
            checkArgument(dispute.getTraderId() == dispute.getTraderPubKeyRing().hashCode(),
                    "Trader ID must be the hash code of the opener's key ring");
            // The opener encrypts to the agent of its choice. A dispute for another agent, for example the same
            // trade filed with a second agent, must not enter our dispute list and receipt checks.
            checkArgument(isAgent(dispute), "Dispute is not addressed to this agent");
            validateIncomingOpenNewDispute(dispute);
            validateIncomingDisputeReplay(dispute);

            // Normally we do not expect legacy burning man as fee receiver anymore, but in some edge cases we can stil
            // fall back to that, thus we keep that check.
            if (dispute.isUsingLegacyBurningMan()) {
                DisputeValidation.validateDonationAddressMatchesAnyPastParamValues(dispute, dispute.getDonationAddressOfDelayedPayoutTx(), daoFacade);
            }
        } catch (IllegalArgumentException e) {
            log.error("Validating dispute failed", e);
            validationExceptions.add(new DisputeValidation.ValidationException(dispute, e.getMessage()));
            if (senderValidated) {
                sendDisputeOpeningAck(openNewDisputeMessage,
                        Objects.requireNonNullElse(e.getMessage(), "Dispute request validation failed"));
            }
            return;
        } catch (DisputeValidation.ValidationException e) {
            log.error("Validating dispute failed", e);
            validationExceptions.add(e);
            if (senderValidated) {
                sendDisputeOpeningAck(openNewDisputeMessage,
                        Objects.requireNonNullElse(e.getMessage(), "Dispute request validation failed"));
            }
            return;
        }

        Contract contract = dispute.getContract();
        addPriceInfoMessage(dispute, 0);

        PubKeyRing peersPubKeyRing = dispute.isDisputeOpenerIsBuyer() ? contract.getSellerPubKeyRing() : contract.getBuyerPubKeyRing();
        if (isAgent(dispute)) {
            if (!disputeList.contains(dispute)) {
                Optional<Dispute> storedDisputeOptional = findDispute(dispute);
                if (storedDisputeOptional.isEmpty()) {
                    disputeList.add(dispute);
                    sendPeerOpenedDisputeMessage(dispute, contract, peersPubKeyRing);
                } else {
                    updateStoredDisputeFromValidatedIncoming(storedDisputeOptional.get(), dispute);
                    // valid case if both have opened a dispute and agent was not online.
                    log.debug("We got a dispute already open for that trade and trading peer. TradeId = {}",
                            dispute.getTradeId());
                }
            } else {
                errorMessage = "We got a dispute msg what we have already stored. TradeId = " + dispute.getTradeId();
                log.warn(errorMessage);
            }
        } else {
            errorMessage = "Trader received openNewDisputeMessage. That must never happen.";
            log.error(errorMessage);
        }

        sendDisputeOpeningAck(openNewDisputeMessage, errorMessage);

        addMediationResultMessage(dispute);
        requestPersistence();
    }

    private void sendDisputeOpeningAck(OpenNewDisputeMessage request, @Nullable String errorMessage) {
        Dispute dispute = request.getDispute();
        if (!isAgent(dispute)) {
            return;
        }
        Contract contract = dispute.getContract();
        NodeAddress senderAddress = dispute.isDisputeOpenerIsBuyer() ?
                contract.getBuyerNodeAddress() : contract.getSellerNodeAddress();
        if (!Objects.equals(request.getSenderNodeAddress(), senderAddress)) {
            return;
        }
        // The chat message is the persisted ACK target, but its routing fields are supplied by the sender.
        // Bind it to the authenticated opening request before replying, including on validation failures.
        ObservableList<ChatMessage> messages = dispute.getChatMessages();
        if (!messages.isEmpty()) {
            ChatMessage chatMessage = messages.get(0);
            if (chatMessage.getSupportType() != request.getSupportType() ||
                    !Objects.equals(chatMessage.getTradeId(), dispute.getTradeId()) ||
                    chatMessage.getTraderId() != dispute.getTraderId() ||
                    !Objects.equals(chatMessage.getSenderNodeAddress(), request.getSenderNodeAddress())) {
                log.warn("Ignoring unbound dispute opening ACK target for trade {}", dispute.getTradeId());
                return;
            }
            PubKeyRing sendersPubKeyRing = dispute.isDisputeOpenerIsBuyer() ? contract.getBuyerPubKeyRing() : contract.getSellerPubKeyRing();
            sendAckMessage(chatMessage, sendersPubKeyRing, errorMessage == null, errorMessage);
        }
    }

    /**
     * Support-type-specific validation which must succeed before an inbound dispute is stored.
     */
    protected void validateIncomingOpenNewDispute(Dispute dispute) {
    }

    protected void validateIncomingDisputeReplay(Dispute dispute) throws DisputeValidation.DisputeReplayException {
        DisputeValidation.testIfDisputeTriesReplay(dispute, checkNotNull(getDisputeList()).getList());
    }

    /**
     * Lets a support type retain newly validated authorization data when the dispute row already exists.
     */
    protected void updateStoredDisputeFromValidatedIncoming(Dispute storedDispute, Dispute incomingDispute) {
    }

    // Not-dispute-requester receives that msg from dispute agent
    protected void onPeerOpenedDisputeMessage(PeerOpenedDisputeMessage peerOpenedDisputeMessage,
                                              PublicKey senderSignaturePubKey) {
        Dispute dispute = peerOpenedDisputeMessage.getDispute();
        tradeManager.getTradeById(dispute.getTradeId()).ifPresentOrElse(
                trade -> peerOpenedDisputeForTrade(peerOpenedDisputeMessage, dispute, trade, senderSignaturePubKey, false),
                () -> findClosedTrade(dispute.getTradeId()).ifPresentOrElse(
                        trade -> newDisputeRevertsClosedTrade(peerOpenedDisputeMessage, dispute, trade, senderSignaturePubKey),
                        () -> failedTradesManager.getTradeById(dispute.getTradeId()).ifPresentOrElse(
                                trade -> newDisputeRevertsFailedTrade(peerOpenedDisputeMessage, dispute, trade, senderSignaturePubKey),
                                () -> log.warn("Dropping {} for trade {}: no pending, closed or failed trade found.",
                                        peerOpenedDisputeMessage.getClass().getSimpleName(), dispute.getTradeId()))));
    }

    private Optional<Trade> findClosedTrade(String tradeId) {
        return closedTradableManager.getTradableById(tradeId).filter(Trade.class::isInstance).map(Trade.class::cast);
    }

    private void newDisputeRevertsFailedTrade(PeerOpenedDisputeMessage peerOpenedDisputeMessage,
                                              Dispute dispute,
                                              Trade trade,
                                              PublicKey senderSignaturePubKey) {
        if (!isDisputeAgentSignaturePubKeyValid(dispute,
                trade,
                senderSignaturePubKey,
                peerOpenedDisputeMessage.getClass().getSimpleName())) {
            return;
        }
        if (isPeerOpenedDisputeRefused(peerOpenedDisputeMessage, dispute, trade)) {
            return;
        }

        log.info("Peer dispute ticket received, reverting failed trade {} to pending", trade.getShortId());
        failedTradesManager.removeTrade(trade);
        tradeManager.addTradeToPendingTrades(trade);
        peerOpenedDisputeForTrade(peerOpenedDisputeMessage, dispute, trade, senderSignaturePubKey, true);
    }

    private void newDisputeRevertsClosedTrade(PeerOpenedDisputeMessage peerOpenedDisputeMessage,
                                              Dispute dispute,
                                              Trade trade,
                                              PublicKey senderSignaturePubKey) {
        if (!isDisputeAgentSignaturePubKeyValid(dispute,
                trade,
                senderSignaturePubKey,
                peerOpenedDisputeMessage.getClass().getSimpleName())) {
            return;
        }
        if (isPeerOpenedDisputeRefused(peerOpenedDisputeMessage, dispute, trade)) {
            return;
        }

        log.info("Peer dispute ticket received, reverting closed trade {} to pending", trade.getShortId());
        closedTradableManager.remove(trade);
        tradeManager.addTradeToPendingTrades(trade);
        peerOpenedDisputeForTrade(peerOpenedDisputeMessage, dispute, trade, senderSignaturePubKey, true);
    }

    private void peerOpenedDisputeForTrade(PeerOpenedDisputeMessage peerOpenedDisputeMessage,
                                           Dispute dispute,
                                           Trade trade,
                                           PublicKey senderSignaturePubKey,
                                           boolean agentSignatureAlreadyChecked) {
        String errorMessage = null;
        T disputeList = getDisputeList();
        if (disputeList == null) {
            log.warn("disputes is null");
            return;
        }

        if (!agentSignatureAlreadyChecked && !isDisputeAgentSignaturePubKeyValid(dispute,
                trade,
                senderSignaturePubKey,
                peerOpenedDisputeMessage.getClass().getSimpleName())) {
            return;
        }
        if (isPeerOpenedDisputeRefused(peerOpenedDisputeMessage, dispute, trade)) {
            return;
        }

        try {
            DisputeValidation.validateDisputeData(dispute, btcWalletService);
            DisputeValidation.validateNodeAddresses(dispute, config);
            Transaction delayedPayoutTx = null;
            try {
                delayedPayoutTx = checkDelayedPayoutTx(trade.getDelayedPayoutTx(),
                        trade,
                        btcWalletService);
            } catch (RuntimeException e) {
                // The peer sent us an invalid delayed payout tx. We do not return here as we don't want to break
                // mediation/arbitration and log only the issue. The dispute agent will run validation as well and will get
                // a popup displayed to react.
                log.warn("Delayed payout tx is invalid. {}", e.toString());
            }
            if (delayedPayoutTx != null && dispute.isUsingLegacyBurningMan()) {
                DisputeValidation.validateDonationAddress(dispute,
                        delayedPayoutTx,
                        btcWalletService.getParams());
                DisputeValidation.validateDonationAddressMatchesAnyPastParamValues(dispute, dispute.getDonationAddressOfDelayedPayoutTx(), daoFacade);
            }
        } catch (DisputeValidation.ValidationException e) {
            // The peer sent us an invalid donation address. We do not return here as we don't want to break
            // mediation/arbitration and log only the issue. The dispute agent will run validation as well and will get
            // a popup displayed to react.
            log.warn("Donation address is invalid. {}", e.toString());
        }

        if (!isAgent(dispute)) {
            if (!disputeList.contains(dispute)) {
                Optional<Dispute> storedDisputeOptional = findDispute(dispute);
                if (storedDisputeOptional.isEmpty()) {
                    disputeList.add(dispute);
                    trade.setDisputeState(getDisputeStateStartedByPeer());
                    tradeManager.requestPersistence();
                } else {
                    // valid case if both have opened a dispute and agent was not online.
                    log.debug("We got a dispute already open for that trade and trading peer. TradeId = {}",
                            dispute.getTradeId());
                }
            } else {
                errorMessage = "We got a dispute msg what we have already stored. TradeId = " + dispute.getTradeId();
                log.warn(errorMessage);
            }
        } else {
            errorMessage = "Arbitrator received peerOpenedDisputeMessage. That must never happen.";
            log.error(errorMessage);
        }

        // We use the ChatMessage not the peerOpenedDisputeMessage for the ACK
        ObservableList<ChatMessage> messages = peerOpenedDisputeMessage.getDispute().getChatMessages();
        if (!messages.isEmpty()) {
            ChatMessage msg = messages.get(0);
            sendAckMessage(msg, dispute.getAgentPubKeyRing(), errorMessage == null, errorMessage);
        }

        sendAckMessage(peerOpenedDisputeMessage, dispute.getAgentPubKeyRing(), errorMessage == null, errorMessage);
        requestPersistence();
    }


    // The agent creates the dispute for us from the contract that the opener sent. We accept it only if it is ours and
    // about our trade, and a new dispute only if the trade's dispute state allows it, before a closed or failed trade
    // is moved back.
    private boolean isPeerOpenedDisputeRefused(PeerOpenedDisputeMessage peerOpenedDisputeMessage,
                                               Dispute dispute,
                                               Trade trade) {
        String errorMessage = null;
        if (!isTrader(dispute) || dispute.getTraderId() != pubKeyRing.hashCode()) {
            errorMessage = "The dispute is not for this trader";
            onPeerDisputeNotForThisTrader(dispute.getTradeId());
        } else if (findDispute(dispute).isEmpty() && !isDisputeStartedByPeerAllowed(trade.getDisputeState())) {
            errorMessage = "A new dispute is not allowed in dispute state " + trade.getDisputeState();
        } else {
            // The opener chose the contract and the transaction IDs. With another contract, for example with key rings
            // or multisig keys, which the traders do not sign, the agent would decide a case about another trade.
            try {
                DisputeValidation.validateTradeAndDispute(dispute, trade, btcWalletService);
            } catch (DisputeValidation.ValidationException e) {
                errorMessage = "The dispute does not match the trade: " + e.getMessage();
            }
        }
        if (errorMessage == null) {
            return false;
        }

        log.warn("We refuse the {} for trade {}: {}", peerOpenedDisputeMessage.getClass().getSimpleName(),
                dispute.getTradeId(), errorMessage);
        ObservableList<ChatMessage> messages = dispute.getChatMessages();
        if (!messages.isEmpty()) {
            sendAckMessage(messages.get(0), dispute.getAgentPubKeyRing(), false, errorMessage);
        }
        sendAckMessage(peerOpenedDisputeMessage, dispute.getAgentPubKeyRing(), false, errorMessage);
        return true;
    }

    // The opener chooses the key rings in the contract that the agent copies. With a key ring that is not ours, we have
    // no case for the trade, and the agent's node ignores our error if that key ring has another signature key. So only
    // the trader can act, by opening a dispute.
    private void onPeerDisputeNotForThisTrader(String tradeId) {
        boolean isOpenTrade = tradeManager.getTradeById(tradeId).isPresent();
        if (isOpenTrade &&
                findDispute(tradeId, pubKeyRing.hashCode()).isEmpty() &&
                !tradeIdsOfRefusedPeerDisputes.contains(tradeId)) {
            tradeIdsOfRefusedPeerDisputes.add(tradeId);
        }
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Suspended dispute agent, see docs/specifications/dispute/suspended-dispute-agents.md
    ///////////////////////////////////////////////////////////////////////////////////////////

    /**
     * @return whether the agent of the trade is banned, so that the node of the trader does not deal with them
     */
    public boolean isAgentSuspended(Trade trade) {
        return !pubKeyRing.equals(getExpectedAgentPubKeyRing(trade)) && isAgentBanned(getAgentNodeAddress(trade));
    }

    @Override
    protected boolean holdMessage(DecryptedMessageWithPubKey message) {
        // Only the trade tells who its agent is. A message of anybody else is left to the checks of its handler.
        boolean isOfSuspendedAgent = findTrade(HeldAgentMessageService.toSupportMessage(message).getTradeId())
                .filter(this::isAgentSuspended)
                .map(this::getExpectedAgentPubKeyRing)
                .filter(agent -> agent.getSignaturePubKey().equals(message.getSignaturePubKey()))
                .isPresent();
        if (isOfSuspendedAgent) {
            SupportMessage supportMessage = HeldAgentMessageService.toSupportMessage(message);
            log.warn("The {} of a suspended dispute agent waits. tradeId={}, uid={}",
                    supportMessage.getClass().getSimpleName(), supportMessage.getTradeId(), supportMessage.getUid());
            heldAgentMessageService.add(message);
            addTradeIdOfHeldMessage(supportMessage.getTradeId());
        }
        return isOfSuspendedAgent;
    }

    @Override
    protected void applyHeldMessages() {
        for (DecryptedMessageWithPubKey message : heldAgentMessageService.getMessages(getSupportType())) {
            SupportMessage supportMessage = HeldAgentMessageService.toSupportMessage(message);
            Optional<Trade> trade = findTrade(supportMessage.getTradeId());
            if (trade.filter(this::isAgentSuspended).isPresent()) {
                addTradeIdOfHeldMessage(supportMessage.getTradeId());
                continue;
            }

            heldAgentMessageService.remove(message);
            tradeIdsOfHeldMessages.remove(supportMessage.getTradeId());
            // The traders have completed the trade meanwhile. Opening the dispute now would move it back to the open trades.
            if (supportMessage instanceof PeerOpenedDisputeMessage && trade.filter(Trade::isPayoutPublished).isPresent()) {
                log.info("We drop a dispute which waited, as the trade is completed. tradeId={}",
                        supportMessage.getTradeId());
                continue;
            }
            try {
                onSupportMessage(supportMessage, message.getSignaturePubKey());
            } catch (RuntimeException e) {
                log.warn("Failed to apply {}", supportMessage.getClass().getSimpleName(), e);
            }
        }
    }

    private void addTradeIdOfHeldMessage(String tradeId) {
        if (!tradeIdsOfHeldMessages.contains(tradeId)) {
            tradeIdsOfHeldMessages.add(tradeId);
        }
    }

    @Override
    public Optional<String> findReasonNotToSend(String tradeId) {
        return findTrade(tradeId)
                .filter(this::isAgentSuspended)
                .map(trade -> Res.get("support.agentSuspended"));
    }

    @Override
    public ChatMessage sendChatMessage(ChatMessage message) {
        Optional<String> reasonNotToSend = findReasonNotToSend(message.getTradeId());
        if (reasonNotToSend.isPresent()) {
            log.warn("We do not send a chat message to a suspended dispute agent. tradeId={}", message.getTradeId());
            UserThread.runAfter(() -> message.setSendMessageError(reasonNotToSend.get()), 1);
            return message;
        }
        return super.sendChatMessage(message);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Send message

    ///////////////////////////////////////////////////////////////////////////////////////////

    public void sendOpenNewDisputeMessage(Dispute dispute,
                                          boolean reOpen,
                                          ResultHandler resultHandler,
                                          FaultHandler faultHandler) {
        T disputeList = getDisputeList();
        if (disputeList == null) {
            log.warn("disputes is null");
            return;
        }

        Optional<String> reasonNotToSend = findReasonNotToSend(dispute.getTradeId());
        if (reasonNotToSend.isPresent()) {
            log.warn("We do not open a dispute with a suspended dispute agent. tradeId={}", dispute.getTradeId());
            faultHandler.handleFault(reasonNotToSend.get(), new IllegalStateException("The dispute agent is suspended"));
            return;
        }

        if (disputeList.contains(dispute)) {
            String msg = "We got a dispute msg what we have already stored. TradeId = " + dispute.getTradeId();
            log.warn(msg);
            faultHandler.handleFault(msg, new DisputeAlreadyOpenException());
            return;
        }

        Optional<Dispute> storedDisputeOptional = findDispute(dispute);
        if (storedDisputeOptional.isEmpty() || reOpen) {
            String disputeInfo = getDisputeInfo(dispute);
            String disputeMessage = getDisputeIntroForDisputeCreator(disputeInfo);
            String sysMsg = dispute.isSupportTicket() ?
                    Res.get("support.youOpenedTicket", disputeInfo, Version.VERSION)
                    : disputeMessage;

            String message = Res.get("support.systemMsg", sysMsg);
            ChatMessage chatMessage = new ChatMessage(
                    getSupportType(),
                    dispute.getTradeId(),
                    pubKeyRing.hashCode(),
                    false,
                    message,
                    p2PService.getAddress());
            chatMessage.setSystemMessage(true);
            dispute.addAndPersistChatMessage(chatMessage);
            if (!reOpen) {
                disputeList.add(dispute);
            } else {
                // ACKs are resolved against retained chat messages, not the transient reopening payload.
                storedDisputeOptional.ifPresent(stored -> stored.addAndPersistChatMessage(chatMessage));
            }

            NodeAddress agentNodeAddress = getAgentNodeAddress(dispute);
            if (agentNodeAddress == null) {
                return;
            }

            OpenNewDisputeMessage openNewDisputeMessage = new OpenNewDisputeMessage(dispute,
                    p2PService.getAddress(),
                    UUID.randomUUID().toString(),
                    getSupportType());

            log.info("Send {} to peer {}. tradeId={}, openNewDisputeMessage.uid={}, chatMessage.uid={}",
                    openNewDisputeMessage.getClass().getSimpleName(),
                    agentNodeAddress,
                    openNewDisputeMessage.getTradeId(),
                    openNewDisputeMessage.getUid(),
                    chatMessage.getUid());

            recordPendingMessage(openNewDisputeMessage.getClass().getSimpleName());
            mailboxMessageService.sendEncryptedMailboxMessage(agentNodeAddress,
                    dispute.getAgentPubKeyRing(),
                    openNewDisputeMessage,
                    new SendMailboxMessageListener() {
                        @Override
                        public void onArrived() {
                            log.info("{} arrived at peer {}. tradeId={}, openNewDisputeMessage.uid={}, " +
                                            "chatMessage.uid={}",
                                    openNewDisputeMessage.getClass().getSimpleName(), agentNodeAddress,
                                    openNewDisputeMessage.getTradeId(), openNewDisputeMessage.getUid(),
                                    chatMessage.getUid());

                            clearPendingMessage();
                            // We use the chatMessage wrapped inside the openNewDisputeMessage for
                            // the state, as that is displayed to the user and we only persist that msg
                            chatMessage.setArrived(true);
                            requestPersistence();
                            resultHandler.handleResult();
                        }

                        @Override
                        public void onStoredInMailbox() {
                            log.info("{} stored in mailbox for peer {}. tradeId={}, openNewDisputeMessage.uid={}, " +
                                            "chatMessage.uid={}",
                                    openNewDisputeMessage.getClass().getSimpleName(), agentNodeAddress,
                                    openNewDisputeMessage.getTradeId(), openNewDisputeMessage.getUid(),
                                    chatMessage.getUid());

                            clearPendingMessage();
                            // We use the chatMessage wrapped inside the openNewDisputeMessage for
                            // the state, as that is displayed to the user and we only persist that msg
                            chatMessage.setStoredInMailbox(true);
                            requestPersistence();
                            resultHandler.handleResult();
                        }

                        @Override
                        public void onFault(String errorMessage) {
                            log.error("{} failed: Peer {}. tradeId={}, openNewDisputeMessage.uid={}, " +
                                            "chatMessage.uid={}, errorMessage={}",
                                    openNewDisputeMessage.getClass().getSimpleName(), agentNodeAddress,
                                    openNewDisputeMessage.getTradeId(), openNewDisputeMessage.getUid(),
                                    chatMessage.getUid(), errorMessage);

                            clearPendingMessage();
                            // We use the chatMessage wrapped inside the openNewDisputeMessage for
                            // the state, as that is displayed to the user and we only persist that msg
                            chatMessage.setSendMessageError(errorMessage);
                            requestPersistence();
                            faultHandler.handleFault("Sending dispute message failed: " +
                                    errorMessage, new DisputeMessageDeliveryFailedException());
                        }
                    }
            );
        } else {
            String msg = "We got a dispute already open for that trade and trading peer.\n" +
                    "TradeId = " + dispute.getTradeId();
            log.warn(msg);
            faultHandler.handleFault(msg, new DisputeAlreadyOpenException());
        }
        requestPersistence();
    }

    // Dispute agent sends that to trading peer when he received openDispute request
    private void sendPeerOpenedDisputeMessage(Dispute disputeFromOpener,
                                              Contract contractFromOpener,
                                              PubKeyRing pubKeyRing) {
        // We delay a bit for sending the message to the peer to allow that a openDispute message from the peer is
        // being used as the valid msg. If dispute agent was offline and both peer requested we want to see the correct
        // message and not skip the system message of the peer as it would be the case if we have created the system msg
        // from the code below.
        UserThread.runAfter(() -> doSendPeerOpenedDisputeMessage(disputeFromOpener,
                        contractFromOpener,
                        pubKeyRing),
                100, TimeUnit.MILLISECONDS);
    }

    private void doSendPeerOpenedDisputeMessage(Dispute disputeFromOpener,
                                                Contract contractFromOpener,
                                                PubKeyRing pubKeyRing) {
        T disputeList = getDisputeList();
        if (disputeList == null) {
            log.warn("disputes is null");
            return;
        }

        Dispute dispute = new Dispute(new Date().getTime(),
                disputeFromOpener.getTradeId(),
                pubKeyRing.hashCode(),
                !disputeFromOpener.isDisputeOpenerIsBuyer(),
                !disputeFromOpener.isDisputeOpenerIsMaker(),
                pubKeyRing,
                disputeFromOpener.getTradeDate().getTime(),
                disputeFromOpener.getTradePeriodEnd().getTime(),
                contractFromOpener,
                disputeFromOpener.getContractHash(),
                disputeFromOpener.getDepositTxSerialized(),
                disputeFromOpener.getPayoutTxSerialized(),
                disputeFromOpener.getDepositTxId(),
                disputeFromOpener.getPayoutTxId(),
                disputeFromOpener.getContractAsJson(),
                disputeFromOpener.getMakerContractSignature(),
                disputeFromOpener.getTakerContractSignature(),
                disputeFromOpener.getAgentPubKeyRing(),
                disputeFromOpener.isSupportTicket(),
                disputeFromOpener.getSupportType());
        dispute.setExtraDataMap(disputeFromOpener.getExtraDataMap());
        dispute.setDelayedPayoutTxId(disputeFromOpener.getDelayedPayoutTxId());
        dispute.setDonationAddressOfDelayedPayoutTx(disputeFromOpener.getDonationAddressOfDelayedPayoutTx());
        dispute.setBurningManSelectionHeight(disputeFromOpener.getBurningManSelectionHeight());
        dispute.setTradeTxFee(disputeFromOpener.getTradeTxFee());
        dispute.setRefundClaimSignature(disputeFromOpener.getRefundClaimSignature());
        dispute.setRefundClaimOpeningDate(disputeFromOpener.getRefundClaimOpeningDate());

        Optional<Dispute> storedDisputeOptional = findDispute(dispute);

        // Valid case if both have opened a dispute and agent was not online.
        if (storedDisputeOptional.isPresent()) {
            log.info("We got a dispute already open for that trade and trading peer. TradeId = {}", dispute.getTradeId());
            return;
        }

        String disputeInfo = getDisputeInfo(dispute);
        String disputeMessage = getDisputeIntroForPeer(disputeInfo);
        String sysMsg = dispute.isSupportTicket() ?
                Res.get("support.peerOpenedTicket", disputeInfo, Version.VERSION)
                : disputeMessage;
        ChatMessage chatMessage = new ChatMessage(
                getSupportType(),
                dispute.getTradeId(),
                pubKeyRing.hashCode(),
                false,
                Res.get("support.systemMsg", sysMsg),
                p2PService.getAddress());
        chatMessage.setSystemMessage(true);
        dispute.addAndPersistChatMessage(chatMessage);

        disputeList.add(dispute);
        sendDisputeOpeningMsg(dispute);
    }

    public void sendDisputeOpeningMsg(Dispute dispute) {
        // We mirrored dispute already!
        ChatMessage chatMessage = dispute.getChatMessages().get(0);
        Contract contract = dispute.getContract();
        PubKeyRing peersPubKeyRing = dispute.isDisputeOpenerIsBuyer() ? contract.getBuyerPubKeyRing() : contract.getSellerPubKeyRing();
        NodeAddress peersNodeAddress = dispute.isDisputeOpenerIsBuyer() ? contract.getBuyerNodeAddress() : contract.getSellerNodeAddress();
        PeerOpenedDisputeMessage peerOpenedDisputeMessage = new PeerOpenedDisputeMessage(dispute,
                p2PService.getAddress(),
                UUID.randomUUID().toString(),
                getSupportType());

        log.info("Send {} to peer {}. tradeId={}, peerOpenedDisputeMessage.uid={}, chatMessage.uid={}",
                peerOpenedDisputeMessage.getClass().getSimpleName(), peersNodeAddress,
                peerOpenedDisputeMessage.getTradeId(), peerOpenedDisputeMessage.getUid(),
                chatMessage.getUid());

        recordPendingMessage(peerOpenedDisputeMessage.getClass().getSimpleName());
        mailboxMessageService.sendEncryptedMailboxMessage(peersNodeAddress,
                peersPubKeyRing,
                peerOpenedDisputeMessage,
                new SendMailboxMessageListener() {
                    @Override
                    public void onArrived() {
                        log.info("{} arrived at peer {}. tradeId={}, peerOpenedDisputeMessage.uid={}, " +
                                        "chatMessage.uid={}",
                                peerOpenedDisputeMessage.getClass().getSimpleName(), peersNodeAddress,
                                peerOpenedDisputeMessage.getTradeId(), peerOpenedDisputeMessage.getUid(),
                                chatMessage.getUid());

                        clearPendingMessage();
                        // We use the chatMessage wrapped inside the peerOpenedDisputeMessage for
                        // the state, as that is displayed to the user and we only persist that msg
                        chatMessage.setArrived(true);
                        requestPersistence();
                    }

                    @Override
                    public void onStoredInMailbox() {
                        log.info("{} stored in mailbox for peer {}. tradeId={}, peerOpenedDisputeMessage.uid={}, " +
                                        "chatMessage.uid={}",
                                peerOpenedDisputeMessage.getClass().getSimpleName(), peersNodeAddress,
                                peerOpenedDisputeMessage.getTradeId(), peerOpenedDisputeMessage.getUid(),
                                chatMessage.getUid());

                        clearPendingMessage();
                        // We use the chatMessage wrapped inside the peerOpenedDisputeMessage for
                        // the state, as that is displayed to the user and we only persist that msg
                        chatMessage.setStoredInMailbox(true);
                        requestPersistence();
                    }

                    @Override
                    public void onFault(String errorMessage) {
                        log.error("{} failed: Peer {}. tradeId={}, peerOpenedDisputeMessage.uid={}, " +
                                        "chatMessage.uid={}, errorMessage={}",
                                peerOpenedDisputeMessage.getClass().getSimpleName(), peersNodeAddress,
                                peerOpenedDisputeMessage.getTradeId(), peerOpenedDisputeMessage.getUid(),
                                chatMessage.getUid(), errorMessage);

                        clearPendingMessage();
                        // We use the chatMessage wrapped inside the peerOpenedDisputeMessage for
                        // the state, as that is displayed to the user and we only persist that msg
                        chatMessage.setSendMessageError(errorMessage);
                        requestPersistence();
                    }
                }
        );
        addPriceInfoMessage(dispute, 0);
        requestPersistence();
    }

    // dispute agent send result to trader
    public void sendDisputeResultMessage(DisputeResult disputeResult, Dispute dispute, String summaryText) {
        T disputeList = getDisputeList();
        if (disputeList == null) {
            log.warn("disputes is null");
            return;
        }

        ChatMessage chatMessage = new ChatMessage(
                getSupportType(),
                dispute.getTradeId(),
                dispute.getTraderPubKeyRing().hashCode(),
                false,
                summaryText,
                p2PService.getAddress());

        disputeResult.setChatMessage(chatMessage);
        dispute.addAndPersistChatMessage(chatMessage);

        NodeAddress peersNodeAddress;
        Contract contract = dispute.getContract();
        if (contract.getBuyerPubKeyRing().equals(dispute.getTraderPubKeyRing()))
            peersNodeAddress = contract.getBuyerNodeAddress();
        else
            peersNodeAddress = contract.getSellerNodeAddress();
        DisputeResultMessage disputeResultMessage = new DisputeResultMessage(disputeResult,
                p2PService.getAddress(),
                UUID.randomUUID().toString(),
                getSupportType(),
                pubKeyRing.getSignaturePubKey());
        log.info("Send {} to peer {}. tradeId={}, disputeResultMessage.uid={}, chatMessage.uid={}",
                disputeResultMessage.getClass().getSimpleName(), peersNodeAddress, disputeResultMessage.getTradeId(),
                disputeResultMessage.getUid(), chatMessage.getUid());
        recordPendingMessage(disputeResultMessage.getClass().getSimpleName());
        mailboxMessageService.sendEncryptedMailboxMessage(peersNodeAddress,
                dispute.getTraderPubKeyRing(),
                disputeResultMessage,
                new SendMailboxMessageListener() {
                    @Override
                    public void onArrived() {
                        log.info("{} arrived at peer {}. tradeId={}, disputeResultMessage.uid={}, " +
                                        "chatMessage.uid={}",
                                disputeResultMessage.getClass().getSimpleName(), peersNodeAddress,
                                disputeResultMessage.getTradeId(), disputeResultMessage.getUid(),
                                chatMessage.getUid());

                        clearPendingMessage();
                        // We use the chatMessage wrapped inside the disputeResultMessage for
                        // the state, as that is displayed to the user and we only persist that msg
                        chatMessage.setArrived(true);
                        requestPersistence();
                    }

                    @Override
                    public void onStoredInMailbox() {
                        log.info("{} stored in mailbox for peer {}. tradeId={}, disputeResultMessage.uid={}, " +
                                        "chatMessage.uid={}",
                                disputeResultMessage.getClass().getSimpleName(), peersNodeAddress,
                                disputeResultMessage.getTradeId(), disputeResultMessage.getUid(),
                                chatMessage.getUid());

                        clearPendingMessage();
                        // We use the chatMessage wrapped inside the disputeResultMessage for
                        // the state, as that is displayed to the user and we only persist that msg
                        chatMessage.setStoredInMailbox(true);
                        requestPersistence();
                    }

                    @Override
                    public void onFault(String errorMessage) {
                        log.error("{} failed: Peer {}. tradeId={}, disputeResultMessage.uid={}, " +
                                        "chatMessage.uid={}, errorMessage={}",
                                disputeResultMessage.getClass().getSimpleName(), peersNodeAddress,
                                disputeResultMessage.getTradeId(), disputeResultMessage.getUid(),
                                chatMessage.getUid(), errorMessage);

                        clearPendingMessage();
                        // We use the chatMessage wrapped inside the disputeResultMessage for
                        // the state, as that is displayed to the user and we only persist that msg
                        chatMessage.setSendMessageError(errorMessage);
                        requestPersistence();
                    }
                }
        );
        requestPersistence();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Utils

    ///////////////////////////////////////////////////////////////////////////////////////////

    private Tuple2<NodeAddress, PubKeyRing> getNodeAddressPubKeyRingTuple(Dispute dispute) {
        PubKeyRing receiverPubKeyRing = null;
        NodeAddress peerNodeAddress = null;
        if (isTrader(dispute)) {
            receiverPubKeyRing = dispute.getAgentPubKeyRing();
            peerNodeAddress = getAgentNodeAddress(dispute);
        } else if (isAgent(dispute)) {
            receiverPubKeyRing = dispute.getTraderPubKeyRing();
            Contract contract = dispute.getContract();
            if (contract.getBuyerPubKeyRing().equals(receiverPubKeyRing))
                peerNodeAddress = contract.getBuyerNodeAddress();
            else
                peerNodeAddress = contract.getSellerNodeAddress();
        } else {
            log.error("That must not happen. Trader cannot communicate to other trader.");
        }
        return new Tuple2<>(peerNodeAddress, receiverPubKeyRing);
    }

    public boolean isAgent(Dispute dispute) {
        return pubKeyRing.equals(dispute.getAgentPubKeyRing());
    }

    protected boolean isDisputeAgentSignaturePubKeyValid(Dispute dispute,
                                                         PublicKey senderSignaturePubKey,
                                                         String messageClassName) {
        if (dispute == null) {
            log.warn("Ignoring {} because dispute is missing", messageClassName);
            return false;
        }

        Optional<Trade> tradeOptional = findTrade(dispute);
        if (tradeOptional.isPresent()) {
            return isDisputeAgentSignaturePubKeyValid(dispute,
                    tradeOptional.get(),
                    senderSignaturePubKey,
                    messageClassName);
        }

        log.warn("Ignoring {} for trade {} because no local trade record was found to authenticate the dispute agent",
                messageClassName, dispute.getTradeId());
        return false;
    }

    private boolean isDisputeAgentSignaturePubKeyValid(Dispute dispute,
                                                       Trade trade,
                                                       PublicKey senderSignaturePubKey,
                                                       String messageClassName) {
        PubKeyRing expectedAgentPubKeyRing = getExpectedAgentPubKeyRing(trade);
        if (!isSenderSignaturePubKeyExpected(senderSignaturePubKey,
                expectedAgentPubKeyRing,
                messageClassName,
                dispute.getTradeId())) {
            return false;
        }

        if (!expectedAgentPubKeyRing.equals(dispute.getAgentPubKeyRing())) {
            log.warn("Ignoring {} for trade {} because dispute agent pubKeyRing does not match the trade's expected agent",
                    messageClassName, dispute.getTradeId());
            return false;
        }

        return true;
    }

    private boolean isDisputeOpenerSignaturePubKeyValid(Dispute dispute,
                                                        PublicKey senderSignaturePubKey,
                                                        String messageClassName) {
        if (dispute == null) {
            log.warn("Ignoring {} because dispute is missing", messageClassName);
            return false;
        }

        Contract contract = dispute.getContract();
        if (contract == null) {
            log.warn("Ignoring {} for trade {} because dispute contract is missing",
                    messageClassName, dispute.getTradeId());
            return false;
        }

        PubKeyRing expectedOpenerPubKeyRing = dispute.isDisputeOpenerIsBuyer() ?
                contract.getBuyerPubKeyRing() :
                contract.getSellerPubKeyRing();
        if (expectedOpenerPubKeyRing == null) {
            log.warn("Ignoring {} for trade {} because expected opener pubKeyRing is missing",
                    messageClassName, dispute.getTradeId());
            return false;
        }

        if (!isSenderSignaturePubKeyExpected(senderSignaturePubKey,
                expectedOpenerPubKeyRing,
                messageClassName,
                dispute.getTradeId())) {
            return false;
        }

        if (dispute.getTraderPubKeyRing() == null) {
            log.warn("Ignoring {} for trade {} because dispute trader pubKeyRing is missing",
                    messageClassName, dispute.getTradeId());
            return false;
        }

        if (!expectedOpenerPubKeyRing.equals(dispute.getTraderPubKeyRing())) {
            log.warn("Ignoring {} for trade {} because dispute trader pubKeyRing does not match the declared opener",
                    messageClassName, dispute.getTradeId());
            return false;
        }

        return true;
    }

    private Optional<Dispute> findDispute(Dispute dispute) {
        return findDispute(dispute.getTradeId(), dispute.getTraderId());
    }

    protected Optional<Dispute> findDispute(DisputeResult disputeResult) {
        ChatMessage chatMessage = disputeResult.getChatMessage();
        checkNotNull(chatMessage, "chatMessage must not be null");
        return findDispute(disputeResult.getTradeId(), disputeResult.getTraderId());
    }

    private Optional<Dispute> findDispute(ChatMessage message) {
        return findDispute(message.getTradeId(), message.getTraderId());
    }

    protected Optional<Dispute> findDispute(String tradeId, int traderId) {
        T disputeList = getDisputeList();
        if (disputeList == null) {
            log.warn("disputes is null");
            return Optional.empty();
        }
        return disputeList.stream()
                .filter(e -> e.getTradeId().equals(tradeId) && e.getTraderId() == traderId)
                .findAny();
    }

    public Optional<Dispute> findDispute(String tradeId) {
        T disputeList = getDisputeList();
        if (disputeList == null) {
            log.warn("disputes is null");
            return Optional.empty();
        }
        return disputeList.stream()
                .filter(e -> e.getTradeId().equals(tradeId))
                .findAny();
    }

    public Optional<Trade> findTrade(Dispute dispute) {
        return findTrade(dispute.getTradeId());
    }

    private Optional<Trade> findTrade(String tradeId) {
        return tradeManager.getTradeById(tradeId)
                .or(() -> closedTradableManager.getClosedTrades().stream()
                        .filter(e -> e.getId().equals(tradeId))
                        .findFirst())
                .or(() -> failedTradesManager.getTradeById(tradeId));
    }

    private void addMediationResultMessage(Dispute dispute) {
        // In case of refundAgent we add a message with the mediatorsDisputeSummary. Only visible for refundAgent.
        if (dispute.getMediatorsDisputeResult() != null) {
            String mediatorsDisputeResult = Res.get("support.mediatorsDisputeSummary", dispute.getMediatorsDisputeResult());
            ChatMessage mediatorsDisputeResultMessage = new ChatMessage(
                    getSupportType(),
                    dispute.getTradeId(),
                    pubKeyRing.hashCode(),
                    false,
                    mediatorsDisputeResult,
                    p2PService.getAddress());
            mediatorsDisputeResultMessage.setSystemMessage(true);
            dispute.addAndPersistChatMessage(mediatorsDisputeResultMessage);
            requestPersistence();
        }
    }

    // when a mediated trade changes, send a system message informing the mediator, so they can maybe close their ticket.
    public void disputedTradeUpdate(String message, Dispute dispute, boolean close) {
        if (dispute.isClosed()) {
            return;
        }
        ChatMessage chatMessage = new ChatMessage(
                getSupportType(),
                dispute.getTradeId(),
                dispute.getTraderId(),
                true,
                Res.get("support.info.disputedTradeUpdate", message),
                p2PService.getAddress());
        chatMessage.setSystemMessage(true);
        this.sendChatMessage(chatMessage);  // inform the mediator
        if (close) {
            dispute.setIsClosed();              // close the trader's ticket
        }
        requestPersistence();
    }

    // If price was going down between take offer time and open dispute time the buyer has an incentive to
    // not send the payment but to try to make a new trade with the better price. We risks to lose part of the
    // security deposit (in mediation we will always get back 0.003 BTC to keep some incentive to accept mediated
    // proposal). But if gain is larger than this loss he has economically an incentive to default in the trade.
    // We do all those calculations to give a hint to mediators to detect option trades.
    protected void addPriceInfoMessage(Dispute dispute, int counter) {
        if (!priceFeedService.hasPrices()) {
            if (counter < 3) {
                log.info("Price provider has still no data. This is expected at startup. We try again in 10 sec.");
                UserThread.runAfter(() -> addPriceInfoMessage(dispute, counter + 1), 10);
            } else {
                log.warn("Price provider still has no data after 3 repeated requests and 30 seconds delay. We give up.");
            }
            return;
        }

        Contract contract = dispute.getContract();
        OfferPayload offerPayload = contract.getOfferPayload();
        Price priceAtDisputeOpening = getPrice(offerPayload.getCurrencyCode());
        if (priceAtDisputeOpening == null) {
            log.info("Price provider did not provide a price for {}. " +
                            "This is expected if this currency is not supported by the price providers.",
                    offerPayload.getCurrencyCode());
            return;
        }

        // The amount we would get if we do a new trade with current price
        Coin potentialAmountAtDisputeOpening = priceAtDisputeOpening.getAmountByVolume(contract.getTradeVolume());
        Coin buyerSecurityDeposit = Coin.valueOf(offerPayload.getBuyerSecurityDeposit());
        Coin minRefundAtMediatedDispute = Restrictions.getMinRefundAtMediatedDispute(contract.getTradeAmount());
        // minRefundAtMediatedDispute is always larger as buyerSecurityDeposit at mediated payout, we ignore refund agent case here as there it can be 0.
        Coin maxLossSecDeposit = buyerSecurityDeposit.subtract(minRefundAtMediatedDispute);
        Coin tradeAmount = contract.getTradeAmount();
        Coin potentialGain = potentialAmountAtDisputeOpening.subtract(tradeAmount).subtract(maxLossSecDeposit);
        String optionTradeDetails;
        // We don't translate those strings (yet) as it is only displayed to mediators/arbitrators.
        String headline;
        if (potentialGain.isPositive()) {
            headline = "This might be a potential option trade!";
            optionTradeDetails = "\nBTC amount calculated with price at dispute opening: " + potentialAmountAtDisputeOpening.toFriendlyString() +
                    "\nMax loss of security deposit is: " + maxLossSecDeposit.toFriendlyString() +
                    "\nPossible gain from an option trade is: " + potentialGain.toFriendlyString();
        } else {
            headline = "It does not appear to be an option trade.";
            optionTradeDetails = "\nBTC amount calculated with price at dispute opening: " + potentialAmountAtDisputeOpening.toFriendlyString() +
                    "\nMax loss of security deposit is: " + maxLossSecDeposit.toFriendlyString() +
                    "\nPossible loss from an option trade is: " + potentialGain.multiply(-1).toFriendlyString();
        }

        String percentagePriceDetails = offerPayload.isUseMarketBasedPrice() ?
                " (market based price was used: " + offerPayload.getMarketPriceMargin() * 100 + "%)" :
                " (fix price was used)";

        String priceInfoText = "System message: " + headline +
                "\n\nTrade price: " + contract.getTradePrice().toFriendlyString() + percentagePriceDetails +
                "\nTrade amount: " + tradeAmount.toFriendlyString() +
                "\nPrice at dispute opening: " + priceAtDisputeOpening.toFriendlyString() +
                optionTradeDetails;

        // We use the existing msg to copy over the users data
        ChatMessage priceInfoMessage = new ChatMessage(
                getSupportType(),
                dispute.getTradeId(),
                pubKeyRing.hashCode(),
                false,
                priceInfoText,
                p2PService.getAddress());
        priceInfoMessage.setSystemMessage(true);
        dispute.addAndPersistChatMessage(priceInfoMessage);
        requestPersistence();
    }

    @Nullable
    private Price getPrice(String currencyCode) {
        MarketPrice marketPrice = priceFeedService.getMarketPrice(currencyCode);
        if (marketPrice != null && marketPrice.isRecentExternalPriceAvailable()) {
            double marketPriceAsDouble = marketPrice.getPrice();
            try {
                int precision = CurrencyUtil.isCryptoCurrency(currencyCode) ?
                        Altcoin.SMALLEST_UNIT_EXPONENT :
                        Fiat.SMALLEST_UNIT_EXPONENT;
                double scaled = MathUtils.scaleUpByPowerOf10(marketPriceAsDouble, precision);
                long roundedToLong = MathUtils.roundDoubleToLong(scaled);
                return Price.valueOf(currencyCode, roundedToLong);
            } catch (Exception e) {
                log.error("Exception at getPrice / parseToFiat: " + e);
                return null;
            }
        } else {
            return null;
        }
    }

    public boolean hasPendingMessageAtShutdown() {
        if (pendingOutgoingMessage.length() > 0) {
            log.warn("{} has an outgoing message pending: {}", this.getClass().getSimpleName(), pendingOutgoingMessage);
            return true;
        }
        return false;
    }

    private void recordPendingMessage(String className) {
        pendingOutgoingMessage = className;
    }

    private void clearPendingMessage() {
        pendingOutgoingMessage = "";
    }
}
