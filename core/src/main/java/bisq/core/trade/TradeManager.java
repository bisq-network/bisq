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

import bisq.core.btc.exceptions.AddressEntryException;
import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.dao.burningman.DelayedPayoutTxReceiverService;
import bisq.core.locale.Res;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferDirection;
import bisq.core.offer.OfferFilterService;
import bisq.core.offer.OpenOffer;
import bisq.core.offer.OpenOfferManager;
import bisq.core.offer.TradeKind;
import bisq.core.offer.availability.OfferAvailabilityModel;
import bisq.core.payment.PaymentAccount;
import bisq.core.proto.persistable.CorePersistenceProtoResolver;
import bisq.core.provider.fee.FeeService;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.support.dispute.mediation.mediator.MediatorManager;
import bisq.core.trade.bisq_v1.DumpDelayedPayoutTx;
import bisq.core.trade.bisq_v1.FailedTradesManager;
import bisq.core.trade.bisq_v1.SellerDepositTxService;
import bisq.core.trade.bisq_v1.TradeResultHandler;
import bisq.core.trade.bisq_v1.TradeUtil;
import bisq.core.trade.bsq_swap.BsqSwapTakeOfferRequestVerification;
import bisq.core.trade.bsq_swap.BsqSwapTradeManager;
import bisq.core.trade.model.Tradable;
import bisq.core.trade.model.TradableList;
import bisq.core.trade.model.TradeModel;
import bisq.core.trade.model.bisq_v1.BuyerAsMakerTrade;
import bisq.core.trade.model.bisq_v1.BuyerAsTakerTrade;
import bisq.core.trade.model.bisq_v1.SellerAsMakerTrade;
import bisq.core.trade.model.bisq_v1.SellerAsTakerTrade;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.model.bsq_swap.BsqSwapBuyerAsMakerTrade;
import bisq.core.trade.model.bsq_swap.BsqSwapBuyerAsTakerTrade;
import bisq.core.trade.model.bsq_swap.BsqSwapSellerAsMakerTrade;
import bisq.core.trade.model.bsq_swap.BsqSwapSellerAsTakerTrade;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.TradeProtocol;
import bisq.core.trade.protocol.TradeProtocolFactory;
import bisq.core.trade.protocol.bisq_v1.DisputeProtocol;
import bisq.core.trade.protocol.bisq_v1.MakerProtocol;
import bisq.core.trade.protocol.bisq_v1.TakerProtocol;
import bisq.core.trade.protocol.bisq_v1.messages.InputsForDepositTxRequest;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.protocol.bsq_swap.BsqSwapMakerProtocol;
import bisq.core.trade.protocol.bsq_swap.messages.BsqSwapRequest;
import bisq.core.trade.protocol.bsq_swap.messages.BuyersBsqSwapRequest;
import bisq.core.trade.protocol.bsq_swap.messages.SellersBsqSwapRequest;
import bisq.core.trade.protocol.bsq_swap.model.BsqSwapProtocolModel;
import bisq.core.trade.statistics.ReferralIdService;
import bisq.core.trade.statistics.TradeStatisticsManager;
import bisq.core.trade.validation.exceptions.TradeTxException;
import bisq.core.user.User;

import bisq.network.p2p.BootstrapListener;
import bisq.network.p2p.DecryptedDirectMessageListener;
import bisq.network.p2p.DecryptedMessageWithPubKey;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;
import bisq.network.p2p.network.TorNetworkNode;

import bisq.common.ClockWatcher;
import bisq.common.app.DevEnv;
import bisq.common.config.Config;
import bisq.common.crypto.KeyRing;
import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.handlers.FaultHandler;
import bisq.common.handlers.ResultHandler;
import bisq.common.persistence.PersistenceManager;
import bisq.common.proto.network.NetworkEnvelope;
import bisq.common.proto.persistable.PersistedDataHost;

import org.bitcoinj.core.AddressFormatException;
import org.bitcoinj.core.Coin;
import org.bitcoinj.core.InsufficientMoneyException;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionConfidence;

import javax.inject.Inject;
import javax.inject.Named;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.util.concurrent.FutureCallback;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.LongProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleLongProperty;

import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;

import org.bouncycastle.crypto.params.KeyParameter;

import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import lombok.Getter;
import lombok.Setter;

import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;

import static bisq.core.trade.validation.InputsForDepositTxRequestValidation.checkInputsForDepositTxRequest;
import static bisq.core.trade.validation.MinerFeeValidation.MIN_TRADE_TX_FEE_SAT;
import static bisq.core.trade.validation.MinerFeeValidation.checkOwnTradeTxFeeIsInTolerance;
import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;

public class TradeManager implements PersistedDataHost, DecryptedDirectMessageListener {
    private static final Logger log = LoggerFactory.getLogger(TradeManager.class);

    private final User user;
    @Getter
    private final KeyRing keyRing;
    private final BtcWalletService btcWalletService;
    private final BsqWalletService bsqWalletService;
    private final OpenOfferManager openOfferManager;
    private final OfferFilterService offerFilterService;
    private final ClosedTradableManager closedTradableManager;
    private final BsqSwapTradeManager bsqSwapTradeManager;
    private final FailedTradesManager failedTradesManager;
    private final P2PService p2PService;
    private final PriceFeedService priceFeedService;
    private final DelayedPayoutTxReceiverService delayedPayoutTxReceiverService;
    private final TradeStatisticsManager tradeStatisticsManager;
    private final TradeUtil tradeUtil;
    private final MediatorManager mediatorManager;
    private final Provider provider;
    private final ClockWatcher clockWatcher;

    // We use uid for that map not the trade ID
    private final Map<String, TradeProtocol> tradeProtocolByTradeUid = new HashMap<>();

    // We maintain a map with trade (offer) ID to reset a pending trade protocol for the same offer.
    // Pending trade protocol could happen in edge cases when an early error did not cause a removal of the
    // offer and the same peer takes the offer later again. Usually it is prevented for the taker to take again after a
    // failure but that is only based on failed trades state and it can be that either the taker deletes the failed trades
    // file or it was not persisted. Such rare cases could lead to a pending protocol and when taker takes again the
    // offer the message listener from the old pending protocol gets invoked and processes the messages based on
    // potentially outdated model data (e.g. old inputs).
    private final Map<String, TradeProtocol> pendingTradeProtocolByTradeId = new HashMap<>();

    private final PersistenceManager<TradableList<Trade>> persistenceManager;
    private final TradableList<Trade> tradableList = new TradableList<>();
    @Getter
    private final BooleanProperty persistedTradesInitialized = new SimpleBooleanProperty();
    @Setter
    @Nullable
    private ErrorMessageHandler takeOfferRequestErrorMessageHandler;
    @Getter
    private final LongProperty numPendingTrades = new SimpleLongProperty();
    private final ReferralIdService referralIdService;
    private final CorePersistenceProtoResolver corePersistenceProtoResolver;
    private final DumpDelayedPayoutTx dumpDelayedPayoutTx;
    @Getter
    private final SellerDepositTxService sellerDepositTxService = new SellerDepositTxService();
    @Getter
    private final boolean allowFaultyDelayedTxs;


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor

    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    public TradeManager(User user,
                        KeyRing keyRing,
                        BtcWalletService btcWalletService,
                        BsqWalletService bsqWalletService,
                        OpenOfferManager openOfferManager,
                        OfferFilterService offerFilterService,
                        ClosedTradableManager closedTradableManager,
                        BsqSwapTradeManager bsqSwapTradeManager,
                        FailedTradesManager failedTradesManager,
                        P2PService p2PService,
                        PriceFeedService priceFeedService,
                        DelayedPayoutTxReceiverService delayedPayoutTxReceiverService,
                        TradeStatisticsManager tradeStatisticsManager,
                        TradeUtil tradeUtil,
                        MediatorManager mediatorManager,
                        Provider provider,
                        ClockWatcher clockWatcher,
                        PersistenceManager<TradableList<Trade>> persistenceManager,
                        ReferralIdService referralIdService,
                        CorePersistenceProtoResolver corePersistenceProtoResolver,
                        DumpDelayedPayoutTx dumpDelayedPayoutTx,
                        @Named(Config.ALLOW_FAULTY_DELAYED_TXS) boolean allowFaultyDelayedTxs) {
        this.user = user;
        this.keyRing = keyRing;
        this.btcWalletService = btcWalletService;
        this.bsqWalletService = bsqWalletService;
        this.openOfferManager = openOfferManager;
        this.offerFilterService = offerFilterService;
        this.closedTradableManager = closedTradableManager;
        this.bsqSwapTradeManager = bsqSwapTradeManager;
        this.failedTradesManager = failedTradesManager;
        this.p2PService = p2PService;
        this.priceFeedService = priceFeedService;
        this.delayedPayoutTxReceiverService = delayedPayoutTxReceiverService;
        this.tradeStatisticsManager = tradeStatisticsManager;
        this.tradeUtil = tradeUtil;
        this.mediatorManager = mediatorManager;
        this.provider = provider;
        this.clockWatcher = clockWatcher;
        this.referralIdService = referralIdService;
        this.corePersistenceProtoResolver = corePersistenceProtoResolver;
        this.dumpDelayedPayoutTx = dumpDelayedPayoutTx;
        this.allowFaultyDelayedTxs = allowFaultyDelayedTxs;
        this.persistenceManager = persistenceManager;

        this.persistenceManager.initialize(tradableList, "PendingTrades", PersistenceManager.Source.PRIVATE);

        p2PService.addDecryptedDirectMessageListener(this);

        failedTradesManager.setUnFailTradeCallback(this::unFailTrade);
        openOfferManager.setTakeOfferHandshakePending(this::isTakeOfferHandshakePending);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // PersistedDataHost

    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public void readPersisted(Runnable completeHandler) {
        persistenceManager.readPersisted(persisted -> {
                    tradableList.setAll(persisted.getList());
                    tradableList.stream()
                            .filter(trade -> trade.getOffer() != null)
                            .forEach(trade -> trade.getOffer().setPriceFeedService(priceFeedService));
                    dumpDelayedPayoutTx.maybeDumpDelayedPayoutTxs(tradableList, "delayed_payout_txs_pending");
                    completeHandler.run();
                },
                completeHandler);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // DecryptedDirectMessageListener

    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public void onDirectMessage(DecryptedMessageWithPubKey message, NodeAddress peer) {
        NetworkEnvelope networkEnvelope = message.getNetworkEnvelope();
        if (networkEnvelope instanceof InputsForDepositTxRequest) {
            handleTakeOfferRequest(peer, (InputsForDepositTxRequest) networkEnvelope);
        } else if (networkEnvelope instanceof BsqSwapRequest) {
            handleBsqSwapRequest(peer, (BsqSwapRequest) networkEnvelope);
        }
    }

    // The maker received a TakeOfferRequest
    private void handleTakeOfferRequest(NodeAddress peer, InputsForDepositTxRequest inputsForDepositTxRequest) {
        String tradeId = inputsForDepositTxRequest.getTradeId();
        log.info("Received inputsForDepositTxRequest from {} with tradeId {} and uid {}",
                peer, tradeId, inputsForDepositTxRequest.getUid());


        // tradeId is same as offerId
        Optional<OpenOffer> openOfferOptional = openOfferManager.getOpenOfferById(tradeId);
        if (openOfferOptional.isEmpty()) {
            log.warn("OpenOffer with offerId {} not found", tradeId);
            return;
        }
        OpenOffer openOffer = openOfferOptional.get();
        if (openOffer.getState() != OpenOffer.State.AVAILABLE) {
            log.info("OpenOffer with offerId {} is not available", tradeId);
            return;
        }
        // The reservation of the offer ends earlier than the handshake of the request which reserved it. The taker of
        // that request may already have published its taker fee tx. A trade for another request would get the same
        // trade ID, and the protocol of the first trade would be reset.
        if (isTakeOfferHandshakePending(tradeId)) {
            log.warn("We ignore the take offer request for offerId {} as the handshake of an earlier take offer " +
                    "request for that offer is still pending", tradeId);
            return;
        }
        Offer offer = openOffer.getOffer();
        if (!offer.isMyOffer(keyRing)) {
            log.info("Offer must be mine");
            return;
        }

        try {
            NodeAddress senderNodeAddress = inputsForDepositTxRequest.getSenderNodeAddress();
            if (!senderNodeAddress.equals(peer)) {
                log.info("Node address not matching. senderNodeAddress={}, peer={}", senderNodeAddress, peer);
                return;
            }

            // We check all relevant data of the request to fail early if anything is wrong.
            // Later in the MakerProcessesInputsForDepositTxRequest we use the specific checks per field.
            // We prefer that redundancy to avoid risks that a validation is missed.
            FeeService feeService = provider.getFeeService();
            checkInputsForDepositTxRequest(inputsForDepositTxRequest,
                    offer,
                    user,
                    btcWalletService,
                    priceFeedService,
                    delayedPayoutTxReceiverService,
                    feeService);
        } catch (RuntimeException e) {
            log.warn("Received invalid InputsForDepositTxRequest for tradeId {} from peer {}. Error={}",
                    tradeId,
                    peer,
                    e.toString());
            return;
        }

        openOfferManager.reserveOpenOffer(openOffer);

        Coin txFee = inputsForDepositTxRequest.getTxFeeAsCoin();
        Coin takeOfferFee = inputsForDepositTxRequest.getTakerFeeAsCoin();

        boolean currencyForTakerFeeBtc = inputsForDepositTxRequest.isCurrencyForTakerFeeBtc();
        String uid = UUID.randomUUID().toString();
        Trade trade;
        if (offer.isBuyOffer()) {
            trade = new BuyerAsMakerTrade(offer,
                    txFee,
                    takeOfferFee,
                    currencyForTakerFeeBtc,
                    null,
                    openOffer.getMediatorNodeAddress(),
                    openOffer.getRefundAgentNodeAddress(),
                    btcWalletService,
                    getNewProcessModel(offer),
                    uid);
        } else {
            trade = new SellerAsMakerTrade(offer,
                    txFee,
                    takeOfferFee,
                    currencyForTakerFeeBtc,
                    null,
                    openOffer.getMediatorNodeAddress(),
                    openOffer.getRefundAgentNodeAddress(),
                    btcWalletService,
                    getNewProcessModel(offer),
                    uid);
        }

        TradeProtocol tradeProtocol = createTradeProtocol(trade);

        initTradeAndProtocol(trade, tradeProtocol);

        ((MakerProtocol) tradeProtocol).handleTakeOfferRequest(inputsForDepositTxRequest, peer, errorMessage -> {
            // Free the offer immediately on failure so a retry does not have to wait for the RESERVED timeout.
            openOfferManager.unreserveOpenOffer(openOffer);
            if (takeOfferRequestErrorMessageHandler != null)
                takeOfferRequestErrorMessageHandler.handleErrorMessage(errorMessage);
        });

        requestPersistence();
    }

    private void handleBsqSwapRequest(NodeAddress peer, BsqSwapRequest request) {
        if (!BsqSwapTakeOfferRequestVerification.isValid(openOfferManager, provider.getFeeService(), keyRing, peer, request)) {
            return;
        }

        Optional<OpenOffer> openOfferOptional = openOfferManager.getOpenOfferById(request.getTradeId());
        checkArgument(openOfferOptional.isPresent());
        OpenOffer openOffer = openOfferOptional.get();
        Offer offer = openOffer.getOffer();
        openOfferManager.reserveOpenOffer(openOffer);

        BsqSwapTrade bsqSwapTrade;
        Coin amount = Coin.valueOf(request.getTradeAmount());
        BsqSwapProtocolModel bsqSwapProtocolModel = new BsqSwapProtocolModel(keyRing.getPubKeyRing());
        if (request instanceof BuyersBsqSwapRequest) {
            checkArgument(offer.isSellOffer(),
                    "offer is expected to be a sell offer at handleBsqSwapRequest");
            bsqSwapTrade = new BsqSwapSellerAsMakerTrade(
                    offer,
                    amount,
                    request.getTradeDate(),
                    request.getSenderNodeAddress(),
                    request.getTxFeePerVbyte(),
                    request.getMakerFee(),
                    request.getTakerFee(),
                    bsqSwapProtocolModel);
        } else {
            checkArgument(request instanceof SellersBsqSwapRequest);
            checkArgument(offer.isBuyOffer(),
                    "offer is expected to be a buy offer at handleBsqSwapRequest");
            bsqSwapTrade = new BsqSwapBuyerAsMakerTrade(
                    offer,
                    amount,
                    request.getTradeDate(),
                    request.getSenderNodeAddress(),
                    request.getTxFeePerVbyte(),
                    request.getMakerFee(),
                    request.getTakerFee(),
                    bsqSwapProtocolModel);
        }

        TradeProtocol tradeProtocol = createTradeProtocol(bsqSwapTrade);
        initTradeAndProtocol(bsqSwapTrade, tradeProtocol);

        ((BsqSwapMakerProtocol) tradeProtocol).handleTakeOfferRequest(request,
                peer,
                errorMessage -> {
                    if (takeOfferRequestErrorMessageHandler != null)
                        takeOfferRequestErrorMessageHandler.handleErrorMessage(
                                errorMessage + Res.get("notification.bsqSwap.resyncHelp",
                                        Res.get("setting.preferences.dao.resyncFromResources.label"),
                                        Res.get("navigation.settings.dao")));
                });

        requestPersistence();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Lifecycle

    ///////////////////////////////////////////////////////////////////////////////////////////

    public void onAllServicesInitialized() {
        if (p2PService.isBootstrapped()) {
            initPersistedTrades();
        } else {
            p2PService.addP2PServiceListener(new BootstrapListener() {
                @Override
                public void onDataReceived() {
                    initPersistedTrades();
                }
            });
        }

        getObservableList().addListener((ListChangeListener<Trade>) change -> onTradesChanged());
        onTradesChanged();

        btcWalletService.getAddressEntriesForAvailableBalanceStream()
                .filter(addressEntry -> addressEntry.getOfferId() != null)
                .forEach(addressEntry -> {
                    log.warn("Swapping pending OFFER_FUNDING entries at startup. offerId={}", addressEntry.getOfferId());
                    btcWalletService.swapTradeEntryToAvailableEntry(addressEntry.getOfferId(), AddressEntry.Context.OFFER_FUNDING);
                });
    }

    public TradeProtocol getTradeProtocol(TradeModel trade) {
        String uid = trade.getUid();
        if (tradeProtocolByTradeUid.containsKey(uid)) {
            return tradeProtocolByTradeUid.get(uid);
        } else {
            TradeProtocol tradeProtocol = TradeProtocolFactory.getNewTradeProtocol(trade);
            TradeProtocol prev = tradeProtocolByTradeUid.put(uid, tradeProtocol);
            if (prev != null) {
                log.error("We had already an entry with uid {}", trade.getUid());
            }

            TradeProtocol pending = pendingTradeProtocolByTradeId.put(trade.getId(), tradeProtocol);
            if (pending != null) {
                pending.reset();
            }

            return tradeProtocol;
        }
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Init pending trade

    ///////////////////////////////////////////////////////////////////////////////////////////

    private void initPersistedTrades() {
        Set<Trade> toRemove = new HashSet<>();
        tradableList.forEach(tradeModel -> {
            boolean valid = initPersistedTrade(tradeModel);
            if (!valid) {
                toRemove.add(tradeModel);
            }
        });
        toRemove.forEach(tradableList::remove);
        if (!toRemove.isEmpty()) {
            requestPersistence();
        }

        provider.getFilterPolicyService().addListener(this::onPolicyChanged);
        persistedTradesInitialized.set(true);
        failedTradesManager.getTrades().forEach(this::watchDepositOfFailedTrade);

        // We do not include failed trades as they should not be counted anyway in the trade statistics
        Set<TradeModel> allTrades = new HashSet<>(closedTradableManager.getClosedTrades());
        allTrades.addAll(bsqSwapTradeManager.getBsqSwapTrades());
        allTrades.addAll(tradableList.getList());
        String referralId = referralIdService.getOptionalReferralId().orElse(null);
        boolean isTorNetworkNode = p2PService.getNetworkNode() instanceof TorNetworkNode;
        tradeStatisticsManager.maybeRepublishTradeStatistics(allTrades, referralId, isTorNetworkNode);
    }

    private void onPolicyChanged() {
        // The steps which continue can remove a trade from the list
        for (Trade trade : List.copyOf(tradableList.getList())) {
            if (getTradeProtocol(trade) instanceof DisputeProtocol disputeProtocol) {
                try {
                    disputeProtocol.onPolicyChanged();
                } catch (RuntimeException e) {
                    log.error("Continuing the trade after a hold failed. tradeId={}", trade.getId(), e);
                }
            }
        }
    }

    private boolean initPersistedTrade(TradeModel tradeModel) {
        if (tradeModel instanceof BsqSwapTrade && !tradeModel.isCompleted()) {
            // We do not keep pending or failed BsqSwap trades in our list and
            // do not process them at restart.
            // We remove the trade from the list after iterations in initPersistedTrades
            return false;
        }
        initTradeAndProtocol(tradeModel, getTradeProtocol(tradeModel));

        if (tradeModel instanceof Trade) {
            ((Trade) tradeModel).updateDepositTxFromWallet();
        }
        requestPersistence();
        return true;
    }

    private void initTradeAndProtocol(TradeModel tradeModel, TradeProtocol tradeProtocol) {
        tradeProtocol.initialize(provider, this, tradeModel.getOffer());
        tradeModel.initialize(provider);
        requestPersistence();
    }

    public void requestPersistence() {
        persistenceManager.requestPersistence();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Take offer

    ///////////////////////////////////////////////////////////////////////////////////////////

    public void checkOfferAvailability(Offer offer,
                                       boolean isTakerApiUser,
                                       ResultHandler resultHandler,
                                       ErrorMessageHandler errorMessageHandler) {
        if (isUnconfirmedTransactionsLimitHit()) {
            String errorMessage = Res.get("shared.unconfirmedTransactionsLimitReached");
            errorMessageHandler.handleErrorMessage(errorMessage);
            log.warn(errorMessage);
            return;
        }

        checkAvailability(offer, getOfferAvailabilityModel(offer, isTakerApiUser), resultHandler, errorMessageHandler);
    }

    // While the limit is hit the user cannot take an offer
    public boolean isUnconfirmedTransactionsLimitHit() {
        return btcWalletService.isUnconfirmedTransactionsLimitHit() ||
                bsqWalletService.isUnconfirmedTransactionsLimitHit();
    }

    // Every take path asks through here, so the maker's answer is recorded once for all of
    // them: USER_IGNORED closes the maker's other offers to us as well, AVAILABLE reopens
    // them. The answer is on the offer when either handler runs.
    private void checkAvailability(Offer offer,
                                   OfferAvailabilityModel model,
                                   ResultHandler resultHandler,
                                   ErrorMessageHandler errorMessageHandler) {
        offer.checkOfferAvailability(model,
                () -> {
                    offerFilterService.onAvailabilityAnswer(offer, offer.getAvailabilityResult());
                    resultHandler.handleResult();
                },
                errorMessage -> {
                    offerFilterService.onAvailabilityAnswer(offer, offer.getAvailabilityResult());
                    errorMessageHandler.handleErrorMessage(errorMessage);
                });
    }

    // First we check if offer is still available then we create the trade with the protocol
    public void onTakeOffer(Coin amount,
                            Coin txFee,
                            Coin takerFee,
                            boolean isCurrencyForTakerFeeBtc,
                            long tradePrice,
                            Coin fundsNeededForTrade,
                            Offer offer,
                            String paymentAccountId,
                            boolean useSavingsWallet,
                            boolean isTakerApiUser,
                            TradeResultHandler<Trade> tradeResultHandler,
                            ErrorMessageHandler errorMessageHandler) {

        checkArgument(!wasOfferAlreadyUsedInTrade(offer.getId()));

        // Makers drop a request with a trade tx fee outside their tolerance without a reply.
        // Compatibility with v1.10.11 and earlier: we use the tolerance of these makers, see
        // MinerFeeValidation.MAX_OWN_FEE_DEVIATION_FACTOR.
        try {
            checkOwnTradeTxFeeIsInTolerance(txFee, provider.getFeeService());
        } catch (IllegalArgumentException e) {
            log.warn("Trade tx fee {} would not be accepted by the maker. {}", txFee.value, e.getMessage());
            errorMessageHandler.handleErrorMessage(Res.get(isAboveTradeTxFeeRange(txFee) ?
                    "takeOffer.failed.tradeTxFeeTooHigh" :
                    "takeOffer.failed.tradeTxFeeTooLow"));
            return;
        }

        OfferAvailabilityModel model = getOfferAvailabilityModel(offer, isTakerApiUser);
        takeOfferIfAvailable(offer,
                model,
                () -> {
                    Trade trade;
                    if (offer.isBuyOffer()) {
                        trade = new SellerAsTakerTrade(offer,
                                amount,
                                txFee,
                                takerFee,
                                isCurrencyForTakerFeeBtc,
                                tradePrice,
                                model.getPeerNodeAddress(),
                                model.getSelectedArbitrator(),
                                model.getSelectedMediator(),
                                model.getSelectedRefundAgent(),
                                btcWalletService,
                                getNewProcessModel(offer),
                                UUID.randomUUID().toString());
                    } else {
                        trade = new BuyerAsTakerTrade(offer,
                                amount,
                                txFee,
                                takerFee,
                                isCurrencyForTakerFeeBtc,
                                tradePrice,
                                model.getPeerNodeAddress(),
                                model.getSelectedArbitrator(),
                                model.getSelectedMediator(),
                                model.getSelectedRefundAgent(),
                                btcWalletService,
                                getNewProcessModel(offer),
                                UUID.randomUUID().toString());
                    }
                    trade.getProcessModel().setUseSavingsWallet(useSavingsWallet);
                    trade.getProcessModel().setFundsNeededForTradeAsLong(fundsNeededForTrade.value);
                    trade.setTakerPaymentAccountId(paymentAccountId);
                    return trade;
                },
                tradeResultHandler,
                errorMessageHandler);

        requestPersistence();
    }

    // Above the range, a fragmented wallet or a dropped fee rate is the cause. Below it, including the absolute
    // minimum, the fee rate has risen or is very low.
    private boolean isAboveTradeTxFeeRange(Coin txFee) {
        Coin txFeePerVbyte = provider.getFeeService().getTxFeePerVbyte();
        return txFee.value >= MIN_TRADE_TX_FEE_SAT &&
                txFeePerVbyte.isPositive() &&
                txFee.isGreaterThan(TradeFeeFactory.getTradeTxFee(txFeePerVbyte));
    }

    public void onTakeBsqSwapOffer(Offer offer,
                                   Coin amount,
                                   long txFeePerVbyte,
                                   long makerFee,
                                   long takerFee,
                                   boolean isTakerApiUser,
                                   TradeResultHandler<BsqSwapTrade> tradeResultHandler,
                                   ErrorMessageHandler errorMessageHandler) {

        checkArgument(!wasOfferAlreadyUsedInTrade(offer.getId()));

        OfferAvailabilityModel model = getOfferAvailabilityModel(offer, isTakerApiUser);
        takeOfferIfAvailable(offer,
                model,
                () -> {
                    NodeAddress peerNodeAddress = model.getPeerNodeAddress();
                    BsqSwapProtocolModel bsqSwapProtocolModel = new BsqSwapProtocolModel(keyRing.getPubKeyRing());
                    if (offer.isBuyOffer()) {
                        return new BsqSwapSellerAsTakerTrade(
                                offer,
                                amount,
                                peerNodeAddress,
                                txFeePerVbyte,
                                makerFee,
                                takerFee,
                                bsqSwapProtocolModel);
                    } else {
                        return new BsqSwapBuyerAsTakerTrade(
                                offer,
                                amount,
                                peerNodeAddress,
                                txFeePerVbyte,
                                makerFee,
                                takerFee,
                                bsqSwapProtocolModel);
                    }
                },
                tradeResultHandler,
                errorMessageHandler);

        requestPersistence();
    }

    // Asks the maker whether the offer is available. If it is, creates the trade with newTrade and starts it.
    private <T extends TradeModel> void takeOfferIfAvailable(Offer offer,
                                                             OfferAvailabilityModel model,
                                                             Supplier<T> newTrade,
                                                             TradeResultHandler<T> tradeResultHandler,
                                                             ErrorMessageHandler errorMessageHandler) {
        TradeProtocol protocolAtStartOfTake = pendingTradeProtocolByTradeId.get(offer.getId());
        checkAvailability(offer, model,
                () -> {
                    if (offer.getState() != Offer.State.AVAILABLE) {
                        return;
                    }

                    // The caller checked before the maker was asked that the offer was not used in a trade. Another
                    // take of the offer can have created a trade while this one waited for the answer. A second
                    // trade with the ID of the offer would reset the protocol of the first one.
                    if (hasTradeSinceStartOfTake(offer.getId(), protocolAtStartOfTake) ||
                            wasOfferAlreadyUsedInTrade(offer.getId())) {
                        log.warn("No trade is created for offer {}. The offer was used in a trade while the maker " +
                                "was asked.", offer.getId());
                        errorMessageHandler.handleErrorMessage(Res.get("offerbook.warning.offerWasAlreadyUsedInTrade"));
                        return;
                    }

                    // The first step of the trade would fail, and the offer could not be taken again
                    if (!offer.isBsqSwapOffer() && !areSelectedDisputeAgentsAccepted(model)) {
                        log.warn("No trade is created for offer {}. The maker has selected the mediator {} and the " +
                                        "refund agent {}, and this node does not accept both.",
                                offer.getId(), model.getSelectedMediator(), model.getSelectedRefundAgent());
                        errorMessageHandler.handleErrorMessage(Res.get("takeOffer.failed.disputeAgentNotAccepted"));
                        return;
                    }

                    // The callers checked before the maker was asked that new trades are not stopped. A stop can
                    // have begun since. The first step of the trade would fail, and a Bisq v1 offer could not be
                    // taken again.
                    Optional<String> stopReason = openOfferManager.getNewTradeStopReason(TradeKind.of(offer));
                    if (stopReason.isPresent()) {
                        log.warn("No trade is created for offer {}. New trades have stopped while the maker was asked.",
                                offer.getId());
                        errorMessageHandler.handleErrorMessage(stopReason.get());
                        return;
                    }

                    T trade = newTrade.get();
                    TradeProtocol tradeProtocol = createTradeProtocol(trade);
                    initTradeAndProtocol(trade, tradeProtocol);
                    ((TakerProtocol) tradeProtocol).onTakeOffer();
                    tradeResultHandler.handleResult(trade);
                    requestPersistence();
                },
                errorMessageHandler);
    }

    // The two nodes can apply different bans of dispute agents, as each user decides about the security advisories
    private boolean areSelectedDisputeAgentsAccepted(OfferAvailabilityModel model) {
        return user.getAcceptedMediatorByAddress(model.getSelectedMediator()) != null &&
                provider.getRefundAgentManager()
                        .getDisputeAgentByNodeAddress(model.getSelectedRefundAgent())
                        .isPresent();
    }

    // Every new trade replaces the trade protocol of its offer. So the trade of another take shows by a protocol
    // other than the one at the start of this take, also if the trade is in no list yet: a node stores a BSQ swap
    // trade when the swap has completed.
    private boolean hasTradeSinceStartOfTake(String offerId, @Nullable TradeProtocol protocolAtStartOfTake) {
        return pendingTradeProtocolByTradeId.get(offerId) != protocolAtStartOfTake;
    }

    private TradeProtocol createTradeProtocol(TradeModel tradeModel) {
        TradeProtocol tradeProtocol = TradeProtocolFactory.getNewTradeProtocol(tradeModel);
        TradeProtocol prev = tradeProtocolByTradeUid.put(tradeModel.getUid(), tradeProtocol);
        if (prev != null) {
            log.error("We had already an entry with uid {}", tradeModel.getUid());
        }
        if (tradeModel instanceof Trade) {
            tradableList.add((Trade) tradeModel);
        }

        TradeProtocol pending = pendingTradeProtocolByTradeId.put(tradeModel.getId(), tradeProtocol);
        if (pending != null) {
            pending.reset();
        }

        // For BsqTrades we only store the trade at completion

        return tradeProtocol;
    }

    private ProcessModel getNewProcessModel(Offer offer) {
        return new ProcessModel(checkNotNull(offer).getId(),
                provider.getUser().getAccountId(),
                provider.getKeyRing().getPubKeyRing());
    }

    private OfferAvailabilityModel getOfferAvailabilityModel(Offer offer, boolean isTakerApiUser) {
        return new OfferAvailabilityModel(
                offer,
                keyRing.getPubKeyRing(),
                p2PService,
                user,
                mediatorManager,
                tradeStatisticsManager,
                provider.getDelayedPayoutTxReceiverService(),
                isTakerApiUser);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Complete trade

    ///////////////////////////////////////////////////////////////////////////////////////////

    // At most one of resultHandler and faultHandler is invoked, resultHandler once the withdraw
    // tx is committed to the wallet, faultHandler when that commit failed with one of the checked
    // exceptions; an unchecked failure before the commit propagates to the caller as the single
    // outcome. A broadcast failure reported after the commit is a notification about an already
    // completed withdrawal and goes to broadcastFailureHandler; the tx remains in the wallet as
    // pending and is handed to the broadcaster again at startup.
    public void onWithdrawRequest(String toAddress,
                                  Coin amount,
                                  Coin fee,
                                  @Nullable KeyParameter aesKey,
                                  Trade trade,
                                  @Nullable String memo,
                                  ResultHandler resultHandler,
                                  FaultHandler faultHandler,
                                  FaultHandler broadcastFailureHandler) {
        String fromAddress = btcWalletService.getOrCreateAddressEntry(trade.getId(),
                AddressEntry.Context.TRADE_PAYOUT).getAddressString();
        FutureCallback<Transaction> callback = new FutureCallback<>() {
            @Override
            public void onSuccess(@javax.annotation.Nullable Transaction transaction) {
                if (transaction != null) {
                    log.debug("onWithdraw onSuccess tx ID: {}", transaction.getTxId().toString());
                } else {
                    log.error("onWithdraw transaction is null");
                }
            }

            @Override
            public void onFailure(@NotNull Throwable t) {
                log.error("Withdraw tx broadcast failed for trade {}", trade.getShortId(), t);
                broadcastFailureHandler.handleFault("The withdraw tx could not be broadcast. The trade was " +
                        "completed and the tx remains in the wallet as pending.", t);
            }
        };
        try {
            btcWalletService.sendFunds(fromAddress, toAddress, amount, fee, aesKey,
                    AddressEntry.Context.TRADE_PAYOUT, memo, callback);
        } catch (AddressFormatException | InsufficientMoneyException | AddressEntryException e) {
            log.error("An exception occurred at requestWithdraw.", e);
            faultHandler.handleFault("An exception occurred at requestWithdraw.", e);
            return;
        }

        // sendFunds has committed the tx to the wallet at this point, so we do
        // not gate the trade completion on the broadcastComplete future. That
        // future only completes once connected peers announce the tx back to
        // us, which over Tor can take a long time or never happen, leaving the
        // trade in open trades although the funds were sent. A still pending
        // tx is handed to the broadcaster again at startup and sendFunds also
        // publishes it via mempool nodes.
        trade.setState(Trade.State.WITHDRAW_COMPLETED);
        onTradeCompleted(trade);
        getTradeProtocol(trade).onWithdrawCompleted();
        requestPersistence();
        resultHandler.handleResult();
    }

    // If trade was completed (closed without fault but might be closed by a dispute) we move it to the closed trades
    public void onTradeCompleted(Trade trade) {
        removeTrade(trade);
        trade.endHoldPeriod(System.currentTimeMillis());
        closedTradableManager.add(trade);

        // TODO The address entry should have been removed already. Check and if its the case remove that.
        btcWalletService.resetAddressEntriesForPendingTrade(trade.getId());
        requestPersistence();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Dispute

    ///////////////////////////////////////////////////////////////////////////////////////////

    public void closeDisputedTrade(String tradeId, Trade.DisputeState disputeState) {
        getTradeById(tradeId).ifPresent(trade -> {
            trade.setDisputeState(disputeState);
            checkNotNull(trade.getContract(), "Trade contract must not be null");
            trade.setState(trade.getContract().isMyRoleBuyer(keyRing.getPubKeyRing()) ?
                    Trade.State.BUYER_RECEIVED_PAYOUT_TX_PUBLISHED_MSG :        // buyer to trade step 4
                    Trade.State.SELLER_SAW_ARRIVED_PAYOUT_TX_PUBLISHED_MSG);    // seller to trade step 4
            btcWalletService.swapTradeEntryToAvailableEntry(trade.getId(), AddressEntry.Context.TRADE_PAYOUT);
            requestPersistence();
        });
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Trade period state

    ///////////////////////////////////////////////////////////////////////////////////////////

    public void applyTradePeriodState() {
        updateTradePeriodState();
        clockWatcher.addListener(new ClockWatcher.Listener() {
            @Override
            public void onSecondTick() {
                if (DevEnv.isDevMode()) {
                    updateTradePeriodState();
                }
            }

            @Override
            public void onMinuteTick() {
                updateTradePeriodState();
            }
        });
    }

    private void updateTradePeriodState() {
        getObservableList().forEach(trade -> {
            if (!trade.isPayoutPublished()) {
                Date maxTradePeriodDate = trade.getMaxTradePeriodDate();
                Date halfTradePeriodDate = trade.getHalfTradePeriodDate();
                if (DevEnv.isDevMode()) {
                    TransactionConfidence confidenceForTxId = btcWalletService.getConfidenceForTxId(trade.getDepositTxId());
                    if (confidenceForTxId != null && confidenceForTxId.getDepthInBlocks() > 4) {
                        trade.setTradePeriodState(Trade.TradePeriodState.TRADE_PERIOD_OVER);
                    }
                }
                if (maxTradePeriodDate != null && halfTradePeriodDate != null) {
                    Date now = new Date();
                    if (now.after(maxTradePeriodDate)) {
                        trade.setTradePeriodState(Trade.TradePeriodState.TRADE_PERIOD_OVER);
                        requestPersistence();
                    } else if (now.after(halfTradePeriodDate)) {
                        trade.setTradePeriodState(Trade.TradePeriodState.SECOND_HALF);
                        requestPersistence();
                    }
                }
            }
        });
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Failed trade handling

    ///////////////////////////////////////////////////////////////////////////////////////////

    // If trade is in already in critical state (if taker role: taker fee; both roles: after deposit published)
    // we move the trade to failedTradesManager
    public void onMoveInvalidTradeToFailedTrades(Trade trade) {
        removeTrade(trade);
        trade.endHoldPeriod(System.currentTimeMillis());
        failedTradesManager.add(trade);
    }

    public void addTradeToPendingTrades(Trade trade) {
        if (!trade.isInitialized()) {
            initPersistedTrade(trade);
        }
        addTrade(trade);
        // The hold can have begun or ended meanwhile
        ((DisputeProtocol) getTradeProtocol(trade)).onPolicyChanged();
    }

    // The buyer gets the complete deposit tx before the seller publishes it, so it can publish it also after the user of
    // the seller has given up the trade
    private void watchDepositOfFailedTrade(Trade trade) {
        ProcessModel processModel = trade.getProcessModel();
        if (processModel.getFinalizedDepositTx() == null) {
            return;
        }
        try {
            processModel.applyTransient(provider, this, trade.getOffer());
            Transaction depositTx = btcWalletService.getTransaction(processModel.getDepositTx().getTxId());
            boolean isPaidOut = depositTx != null && !depositTx.getOutput(0).isAvailableForSpending();
            if (!isPaidOut) {
                sellerDepositTxService.watchFinalizedDepositTx(trade);
            }
        } catch (RuntimeException e) {
            log.error("Watching the deposit tx of a failed trade failed. tradeId={}", trade.getId(), e);
        }
    }

    /**
     * Once its deposit is published, a trade has bitcoin locked and can get a payment, a payout or a dispute, for which
     * it has to be among the open trades.
     */
    public void reopenIfFailed(Trade trade) {
        // Not by its ID, as an earlier attempt to take the same offer has the same one
        if (failedTradesManager.getObservableList().contains(trade)) {
            log.info("The deposit tx of the failed trade {} is published, so we move it back to the open trades",
                    trade.getId());
            failedTradesManager.removeTrade(trade);
            addTradeToPendingTrades(trade);
        }
    }

    public Stream<Trade> getTradesStreamWithFundsLockedIn() {
        return getObservableList().stream().filter(Trade::isFundsLockedIn);
    }

    public Set<String> getSetOfFailedOrClosedTradeIdsFromLockedInFunds() throws TradeTxException {
        AtomicReference<TradeTxException> tradeTxException = new AtomicReference<>();
        Set<String> tradesIdSet = getTradesStreamWithFundsLockedIn()
                .filter(Trade::hasFailed)
                .map(Trade::getId)
                .collect(Collectors.toSet());
        tradesIdSet.addAll(failedTradesManager.getTradesStreamWithFundsLockedIn()
                .filter(trade -> trade.getDepositTx() != null)
                .map(trade -> {
                    log.warn("We found a failed trade with locked up funds. " +
                            "That should never happen. trade ID=" + trade.getId());
                    return trade.getId();
                })
                .collect(Collectors.toSet()));
        tradesIdSet.addAll(closedTradableManager.getTradesStreamWithFundsLockedIn()
                .map(trade -> {
                    Transaction depositTx = trade.getDepositTx();
                    if (depositTx != null) {
                        TransactionConfidence confidence = btcWalletService.getConfidenceForTxId(depositTx.getTxId().toString());
                        if (confidence != null && confidence.getConfidenceType() != TransactionConfidence.ConfidenceType.BUILDING) {
                            tradeTxException.set(new TradeTxException(Res.get("error.closedTradeWithUnconfirmedDepositTx", trade.getShortId())));
                        } else {
                            log.warn("We found a closed trade with locked up funds. " +
                                    "That should never happen. trade ID=" + trade.getId());
                        }
                    } else {
                        tradeTxException.set(new TradeTxException(Res.get("error.closedTradeWithNoDepositTx", trade.getShortId())));
                    }
                    return trade.getId();
                })
                .collect(Collectors.toSet()));

        if (tradeTxException.get() != null)
            throw tradeTxException.get();

        return tradesIdSet;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // BsqSwapTradeManager delegates

    ///////////////////////////////////////////////////////////////////////////////////////////

    public void onBsqSwapTradeCompleted(BsqSwapTrade bsqSwapTrade) {
        bsqSwapTradeManager.onTradeCompleted(bsqSwapTrade);
    }

    public Optional<BsqSwapTrade> findBsqSwapTradeById(String tradeId) {
        return bsqSwapTradeManager.findBsqSwapTradeById(tradeId);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Getters, Utils

    ///////////////////////////////////////////////////////////////////////////////////////////

    public ObservableList<Trade> getObservableList() {
        return tradableList.getObservableList();
    }

    public BooleanProperty persistedTradesInitializedProperty() {
        return persistedTradesInitialized;
    }

    public boolean isMyOffer(Offer offer) {
        return offer.isMyOffer(keyRing);
    }

    public boolean wasOfferAlreadyUsedInTrade(String offerId) {
        Stream<Tradable> combinedStream = Stream.concat(getPendingAndBsqSwapTrades(),
                failedTradesManager.getObservableList().stream());

        combinedStream = Stream.concat(combinedStream,
                closedTradableManager.getObservableList().stream());

        return combinedStream.anyMatch(t -> t.getOffer().getId().equals(offerId)) ||
                isOfferUsedInBsqSwapWhichHasNotFailed(offerId);
    }

    // A node stores a BSQ swap trade when the swap has completed. Until then the trade protocol of the swap shows
    // that the offer is used, unless the swap has failed.
    private boolean isOfferUsedInBsqSwapWhichHasNotFailed(String offerId) {
        TradeProtocol tradeProtocol = pendingTradeProtocolByTradeId.get(offerId);
        return tradeProtocol != null &&
                tradeProtocol.getTradeModel() instanceof BsqSwapTrade &&
                !((BsqSwapTrade) tradeProtocol.getTradeModel()).hasFailed();
    }

    // We have started a trade for a take offer request of that offer and still wait for the taker's next message,
    // with which we remove the offer: the trade has no error, and the timeout of the handshake has not passed since
    // the request. A trade which failed or timed out stays in the list, so a trade for the offer must not block the
    // offer for longer than that. A request later than now means that the clock was set back. Up to the timeout later,
    // the handshake stays pending, as the timer of the protocol need not follow the clock (it does not on the
    // desktop). A request even later does not count, as it would otherwise block the offer for as long as the clock
    // was set back.
    public boolean isTakeOfferHandshakePending(String offerId) {
        long timeout = TimeUnit.SECONDS.toMillis(MakerProtocol.TAKE_OFFER_HANDSHAKE_TIMEOUT_SEC);
        long now = now();
        return tradableList.stream()
                .filter(trade -> trade.getId().equals(offerId))
                .anyMatch(trade -> {
                    long age = now - trade.getTakeOfferDate();
                    return !trade.hasFailed() && -timeout < age && age < timeout;
                });
    }

    @VisibleForTesting
    protected long now() {
        return System.currentTimeMillis();
    }

    public boolean isBuyer(Offer offer) {
        // If I am the maker, we use the OfferDirection, otherwise the mirrored direction
        if (isMyOffer(offer))
            return offer.isBuyOffer();
        else
            return offer.getDirection() == OfferDirection.SELL;
    }

    public Optional<TradeModel> getTradeModelById(String tradeId) {
        return getPendingAndBsqSwapTrades()
                .filter(tradeModel -> tradeModel.getId().equals(tradeId))
                .findFirst();
    }

    public Optional<Trade> getTradeById(String tradeId) {
        return getTradeModelById(tradeId)
                .filter(tradeModel -> tradeModel instanceof Trade)
                .map(tradeModel -> (Trade) tradeModel);
    }

    public List<Trade> getTrades() {
        return Collections.unmodifiableList(getObservableList());
    }

    private void removeTrade(Trade trade) {
        if (tradableList.remove(trade)) {
            requestPersistence();
        }
    }

    private void addTrade(Trade trade) {
        if (tradableList.add(trade)) {
            requestPersistence();
        }
    }

    private Stream<TradeModel> getPendingAndBsqSwapTrades() {
        return Stream.concat(tradableList.stream(),
                bsqSwapTradeManager.getObservableList().stream());
    }

    // TODO Remove once tradableList is refactored to a final field
    //  (part of the persistence refactor PR)
    private void onTradesChanged() {
        this.numPendingTrades.set(getObservableList().size());
    }

    // If trade still has funds locked up it might come back from failed trades
    // Aborts unfailing if the address entries needed are not available
    private boolean unFailTrade(Trade trade) {
        if (!recoverAddresses(trade)) {
            log.warn("Failed to recover address during unFail trade");
            return false;
        }

        initPersistedTrade(trade);

        if (!tradableList.contains(trade)) {
            tradableList.add(trade);
        }
        // The hold can have begun or ended while the trade was outside open trades
        ((DisputeProtocol) getTradeProtocol(trade)).onPolicyChanged();
        return true;
    }

    // The trade is added to pending trades if the associated address entries are AVAILABLE and
    // the relevant entries are changed, otherwise it's not added and no address entries are changed
    private boolean recoverAddresses(Trade trade) {
        // Find addresses associated with this trade.
        var entries = tradeUtil.getAvailableAddresses(trade);
        if (entries == null)
            return false;

        btcWalletService.recoverAddressEntry(trade.getId(), entries.first,
                AddressEntry.Context.MULTI_SIG);
        btcWalletService.recoverAddressEntry(trade.getId(), entries.second,
                AddressEntry.Context.TRADE_PAYOUT);
        return true;
    }

    public PaymentAccount cloneAccount(PaymentAccount paymentAccount) {
        return Objects.requireNonNull(PaymentAccount.fromProto(paymentAccount.toProtoMessage(), corePersistenceProtoResolver));
    }
}
