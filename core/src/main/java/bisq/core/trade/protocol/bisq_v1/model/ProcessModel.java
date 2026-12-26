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

package bisq.core.trade.protocol.bisq_v1.model;

import bisq.core.account.witness.AccountAgeWitnessService;
import bisq.core.btc.model.RawTransactionInput;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.TradeWalletService;
import bisq.core.dao.DaoFacade;
import bisq.core.dao.burningman.BtcFeeReceiverService;
import bisq.core.dao.burningman.DelayedPayoutTxReceiverService;
import bisq.core.filter.FilterManager;
import bisq.core.filter.FilterPolicyService;
import bisq.core.network.MessageState;
import bisq.core.offer.Offer;
import bisq.core.offer.OpenOfferManager;
import bisq.core.payment.PaymentAccount;
import bisq.core.payment.payload.PaymentAccountPayload;
import bisq.core.proto.CoreProtoResolver;
import bisq.core.provider.fee.FeeService;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.support.dispute.mediation.mediator.MediatorManager;
import bisq.core.support.dispute.refund.refundagent.RefundAgentManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.MakerTrade;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.ProtocolModel;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.TradeMessage;
import bisq.core.trade.statistics.ReferralIdService;
import bisq.core.trade.statistics.TradeStatisticsManager;
import bisq.core.user.User;

import bisq.network.p2p.AckMessage;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;

import bisq.common.Timer;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.PubKeyRing;
import bisq.common.proto.ProtoUtil;

import com.google.protobuf.ByteString;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.Transaction;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ChangeListener;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

// Fields marked as transient are only used during protocol execution which are based on directMessages so we do not
// persist them.

/**
 * This is the base model for the trade protocol. It is persisted with the trade (non transient fields).
 * It uses the {@link Provider} for access to domain services.
 */

@Getter
@Slf4j
public class ProcessModel implements ProtocolModel<TradingPeer> {
    // Transient/Immutable (net set in constructor so they are not final, but at init)
    @Nullable
    @Getter
    transient private Provider provider;
    transient private TradeManager tradeManager;
    transient private Offer offer;

    // Transient/Mutable
    transient private Transaction takeOfferFeeTx;
    @Setter
    transient private TradeMessage tradeMessage;

    // Added in v1.2.0
    @Setter
    @Nullable
    transient private byte[] delayedPayoutTxSignature;
    @Setter
    @Nullable
    transient private Transaction preparedDelayedPayoutTx;

    // Added in v1.4.0
    // MessageState of the last message sent from the seller to the buyer in the take offer process.
    // It is used only in a task which would not be executed after restart, so no need to persist it.
    @Setter
    transient private ObjectProperty<MessageState> depositTxMessageStateProperty = new SimpleObjectProperty<>(MessageState.UNDEFINED);

    // depositTx is not set for maker as buyer. A finalized seller deposit can be restored from
    // finalizedDepositTx while fiat publication is deferred.
    @Nullable
    transient private Transaction depositTx;
    // The seller can reach deposit publication from overlapping task runners, for instance from the startup
    // recovery and from a stored buyer account reveal delivered shortly afterwards. The trade phase only advances
    // in the broadcast callback, so it cannot express that a broadcast is pending. We keep publication
    // single-flight until the callback ran. The flag is transient so a restart can retry publication.
    @Getter(AccessLevel.NONE)
    transient private boolean depositTxBroadcastPending;
    @Getter(AccessLevel.NONE)
    transient private boolean depositTxWatcherRegistered;
    @Getter(AccessLevel.NONE)
    transient private int paymentStartedAttemptId;
    @Nullable
    @Getter(AccessLevel.NONE)
    transient private Timer paymentStartedResendTimer;
    @Nullable
    @Getter(AccessLevel.NONE)
    transient private ChangeListener<MessageState> paymentStartedAckListener;
    @Getter(AccessLevel.NONE)
    transient private final BooleanProperty sellerPaymentAccountScreenedProperty = new SimpleBooleanProperty();

    // Persistable Immutable
    private final String offerId;
    private final PubKeyRing pubKeyRing;

    // Persistable Mutable
    private TradingPeer tradingPeer;
    @Nullable
    @Setter
    private String takeOfferFeeTxId;
    @Nullable
    @Setter
    private byte[] payoutTxSignature;
    @Nullable
    @Setter
    private byte[] preparedDepositTx;
    @Nullable
    @Setter
    private List<RawTransactionInput> rawTransactionInputs;
    @Setter
    private boolean useSavingsWallet;
    @Setter
    private long fundsNeededForTradeAsLong;
    @Nullable
    @Setter
    private byte[] myMultiSigPubKey;
    // that is used to store temp. the peers address when we get an incoming message before the message is verified.
    // After successful verified we copy that over to the trade.tradingPeerAddress
    @Nullable
    @Setter
    private NodeAddress tempTradingPeerNodeAddress;

    // Added in v.1.1.6
    @Nullable
    @Setter
    private byte[] mediatedPayoutTxSignature;
    @Setter
    private long buyerPayoutAmountFromMediation;
    @Setter
    private long sellerPayoutAmountFromMediation;

    // Was changed at v1.9.2 from immutable to mutable
    @Setter
    private String accountId;

    // Was added at v1.9.2
    @Setter
    @Nullable
    private PaymentAccount paymentAccount;


    // We want to indicate the user the state of the message delivery of the
    // CounterCurrencyTransferStartedMessage. As well we do an automatic re-send in case it was not ACKed yet.
    // To enable that even after restart we persist the state.
    @Setter
    private ObjectProperty<MessageState> paymentStartedMessageStateProperty = new SimpleObjectProperty<>(MessageState.UNDEFINED);

    // Added in v 1.9.7
    @Setter
    @Getter
    private int burningManSelectionHeight;
    @Setter
    @Getter
    private int burningManAddressListVersion;
    @Setter
    @Getter
    private boolean buyerPaymentAccountValidated;
    @Setter
    @Getter
    private boolean depositTxAndDelayedPayoutTxMessageDelivered;
    @Nullable
    private byte[] finalizedDepositTx;

    public ProcessModel(String offerId, String accountId, PubKeyRing pubKeyRing) {
        this(offerId, accountId, pubKeyRing, new TradingPeer());
    }

    public ProcessModel(String offerId, String accountId, PubKeyRing pubKeyRing, TradingPeer tradingPeer) {
        this.offerId = offerId;
        this.accountId = accountId;
        this.pubKeyRing = pubKeyRing;
        // If tradingPeer was null in persisted data from some error cases we set a new one to not cause nullPointers
        this.tradingPeer = tradingPeer != null ? tradingPeer : new TradingPeer();
    }

    public void applyTransient(Provider provider, TradeManager tradeManager, Offer offer) {
        this.offer = offer;
        this.provider = provider;
        this.tradeManager = tradeManager;
    }

    public void applyPaymentAccount(Trade trade) {
        paymentAccount = trade instanceof MakerTrade ?
                getUser().getPaymentAccount(offer.getMakerPaymentAccountId()) :
                getUser().getPaymentAccount(trade.getTakerPaymentAccountId());
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // PROTO BUFFER
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public protobuf.ProcessModel toProtoMessage() {
        protobuf.ProcessModel.Builder builder = protobuf.ProcessModel.newBuilder()
                .setTradingPeer((protobuf.TradingPeer) tradingPeer.toProtoMessage())
                .setOfferId(offerId)
                .setAccountId(accountId)
                .setPubKeyRing(pubKeyRing.toProtoMessage())
                .setUseSavingsWallet(useSavingsWallet)
                .setFundsNeededForTradeAsLong(fundsNeededForTradeAsLong)
                .setPaymentStartedMessageState(paymentStartedMessageStateProperty.get().name())
                .setBuyerPayoutAmountFromMediation(buyerPayoutAmountFromMediation)
                .setSellerPayoutAmountFromMediation(sellerPayoutAmountFromMediation)
                .setBurningManSelectionHeight(burningManSelectionHeight)
                .setBurningManAddressListVersion(burningManAddressListVersion)
                .setBuyerPaymentAccountValidated(buyerPaymentAccountValidated)
                .setDepositTxAndDelayedPayoutTxMessageDelivered(depositTxAndDelayedPayoutTxMessageDelivered);

        Optional.ofNullable(takeOfferFeeTxId).ifPresent(builder::setTakeOfferFeeTxId);
        Optional.ofNullable(payoutTxSignature).ifPresent(e -> builder.setPayoutTxSignature(ByteString.copyFrom(payoutTxSignature)));
        Optional.ofNullable(preparedDepositTx).ifPresent(e -> builder.setPreparedDepositTx(ByteString.copyFrom(preparedDepositTx)));
        Optional.ofNullable(rawTransactionInputs).ifPresent(e -> builder.addAllRawTransactionInputs(
                ProtoUtil.collectionToProto(rawTransactionInputs, protobuf.RawTransactionInput.class)));
        Optional.ofNullable(myMultiSigPubKey).ifPresent(e -> builder.setMyMultiSigPubKey(ByteString.copyFrom(myMultiSigPubKey)));
        Optional.ofNullable(tempTradingPeerNodeAddress).ifPresent(e -> builder.setTempTradingPeerNodeAddress(tempTradingPeerNodeAddress.toProtoMessage()));
        Optional.ofNullable(mediatedPayoutTxSignature).ifPresent(e -> builder.setMediatedPayoutTxSignature(ByteString.copyFrom(e)));
        Optional.ofNullable(paymentAccount).ifPresent(e -> builder.setPaymentAccount(e.toProtoMessage()));
        Optional.ofNullable(finalizedDepositTx).ifPresent(e -> builder.setFinalizedDepositTx(ByteString.copyFrom(e)));

        return builder.build();
    }

    public static ProcessModel fromProto(protobuf.ProcessModel proto, CoreProtoResolver coreProtoResolver) {
        TradingPeer tradingPeer = TradingPeer.fromProto(proto.getTradingPeer(), coreProtoResolver);
        PubKeyRing pubKeyRing = PubKeyRing.fromProto(proto.getPubKeyRing());
        ProcessModel processModel = new ProcessModel(proto.getOfferId(), proto.getAccountId(), pubKeyRing, tradingPeer);
        processModel.setUseSavingsWallet(proto.getUseSavingsWallet());
        processModel.setFundsNeededForTradeAsLong(proto.getFundsNeededForTradeAsLong());
        processModel.setBuyerPayoutAmountFromMediation(proto.getBuyerPayoutAmountFromMediation());
        processModel.setSellerPayoutAmountFromMediation(proto.getSellerPayoutAmountFromMediation());

        // nullable
        processModel.setTakeOfferFeeTxId(ProtoUtil.stringOrNullFromProto(proto.getTakeOfferFeeTxId()));
        processModel.setPayoutTxSignature(ProtoUtil.byteArrayOrNullFromProto(proto.getPayoutTxSignature()));
        processModel.setPreparedDepositTx(ProtoUtil.byteArrayOrNullFromProto(proto.getPreparedDepositTx()));
        List<RawTransactionInput> rawTransactionInputs = proto.getRawTransactionInputsList().isEmpty() ?
                null : proto.getRawTransactionInputsList().stream()
                .map(RawTransactionInput::fromProto).collect(Collectors.toList());
        processModel.setRawTransactionInputs(rawTransactionInputs);
        processModel.setMyMultiSigPubKey(ProtoUtil.byteArrayOrNullFromProto(proto.getMyMultiSigPubKey()));
        processModel.setTempTradingPeerNodeAddress(proto.hasTempTradingPeerNodeAddress() ? NodeAddress.fromProto(proto.getTempTradingPeerNodeAddress()) : null);
        processModel.setMediatedPayoutTxSignature(ProtoUtil.byteArrayOrNullFromProto(proto.getMediatedPayoutTxSignature()));

        String paymentStartedMessageStateString = ProtoUtil.stringOrNullFromProto(proto.getPaymentStartedMessageState());
        MessageState paymentStartedMessageState = ProtoUtil.enumFromProto(MessageState.class, paymentStartedMessageStateString);
        processModel.setPaymentStartedMessageState(paymentStartedMessageState);
        processModel.setBurningManSelectionHeight(proto.getBurningManSelectionHeight());
        processModel.setBurningManAddressListVersion(proto.getBurningManAddressListVersion());
        processModel.setBuyerPaymentAccountValidated(proto.getBuyerPaymentAccountValidated());
        processModel.setDepositTxAndDelayedPayoutTxMessageDelivered(
                proto.getDepositTxAndDelayedPayoutTxMessageDelivered());
        processModel.finalizedDepositTx = ProtoUtil.byteArrayOrNullFromProto(proto.getFinalizedDepositTx());

        if (proto.hasPaymentAccount()) {
            processModel.setPaymentAccount(PaymentAccount.fromProto(proto.getPaymentAccount(), coreProtoResolver));
        }
        return processModel;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // API
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public void onComplete() {
    }

    @Override
    public TradingPeer getTradePeer() {
        return tradingPeer;
    }

    public void setTakeOfferFeeTx(Transaction takeOfferFeeTx) {
        this.takeOfferFeeTx = takeOfferFeeTx;
        takeOfferFeeTxId = takeOfferFeeTx.getTxId().toString();
    }

    @Nullable
    public Transaction getDepositTx() {
        if (depositTx == null && finalizedDepositTx != null) {
            depositTx = getBtcWalletService().getTxFromSerializedTx(finalizedDepositTx);
        }
        return depositTx;
    }

    public void setDepositTx(@Nullable Transaction depositTx) {
        this.depositTx = depositTx;
    }

    public void setFinalizedDepositTx(Transaction depositTx) {
        this.depositTx = depositTx;
        finalizedDepositTx = depositTx.bitcoinSerialize();
    }

    public synchronized boolean tryStartDepositTxBroadcast() {
        if (depositTxBroadcastPending) {
            return false;
        }

        depositTxBroadcastPending = true;
        return true;
    }

    public synchronized void finishDepositTxBroadcast() {
        depositTxBroadcastPending = false;
    }

    public synchronized boolean isDepositTxBroadcastPending() {
        return depositTxBroadcastPending;
    }

    public synchronized boolean tryStartDepositTxWatcher() {
        if (depositTxWatcherRegistered) {
            return false;
        }
        depositTxWatcherRegistered = true;
        return true;
    }

    public synchronized void finishDepositTxWatcher() {
        depositTxWatcherRegistered = false;
    }

    public synchronized int startPaymentStartedAttempt() {
        stopPaymentStartedResendTimer();
        removePaymentStartedAckListener();
        return ++paymentStartedAttemptId;
    }

    public synchronized boolean isCurrentPaymentStartedAttempt(int attemptId) {
        return attemptId != 0 && attemptId == paymentStartedAttemptId;
    }

    public synchronized void setPaymentStartedResendTimer(int attemptId, Timer newTimer) {
        if (!isCurrentPaymentStartedAttempt(attemptId)) {
            newTimer.stop();
            return;
        }
        stopPaymentStartedResendTimer();
        paymentStartedResendTimer = newTimer;
    }

    public synchronized void stopPaymentStartedResendTimer(int attemptId) {
        if (isCurrentPaymentStartedAttempt(attemptId)) {
            stopPaymentStartedResendTimer();
        }
    }

    public synchronized void replacePaymentStartedAckListener(int attemptId,
                                                              @Nullable ChangeListener<MessageState> newListener) {
        if (!isCurrentPaymentStartedAttempt(attemptId)) {
            return;
        }
        removePaymentStartedAckListener();
        paymentStartedAckListener = newListener;
        if (newListener != null) {
            paymentStartedMessageStateProperty.addListener(newListener);
        }
    }

    public synchronized void clearPaymentStartedAttempt(int attemptId) {
        if (isCurrentPaymentStartedAttempt(attemptId)) {
            stopPaymentStartedResendTimer();
            removePaymentStartedAckListener();
        }
    }

    private void stopPaymentStartedResendTimer() {
        if (paymentStartedResendTimer != null) {
            paymentStartedResendTimer.stop();
            paymentStartedResendTimer = null;
        }
    }

    private void removePaymentStartedAckListener() {
        if (paymentStartedAckListener != null) {
            paymentStartedMessageStateProperty.removeListener(paymentStartedAckListener);
            paymentStartedAckListener = null;
        }
    }

    public BooleanProperty sellerPaymentAccountScreenedProperty() {
        return sellerPaymentAccountScreenedProperty;
    }

    public boolean isSellerPaymentAccountScreened() {
        return sellerPaymentAccountScreenedProperty.get();
    }

    public void setSellerPaymentAccountScreened(boolean screened) {
        sellerPaymentAccountScreenedProperty.set(screened);
    }

    @Nullable
    public PaymentAccountPayload getPaymentAccountPayload(Trade trade) {
        if (paymentAccount == null) {
            // Persisted trades pre v 1.9.2 have no paymentAccount set, so it will be null.
            // We do not need to persist it (though it would not hurt as well).
            applyPaymentAccount(trade);
        }

        return paymentAccount.getPaymentAccountPayload();
    }

    public Coin getFundsNeededForTrade() {
        return Coin.valueOf(fundsNeededForTradeAsLong);
    }

    public Transaction resolveTakeOfferFeeTx(Trade trade) {
        if (takeOfferFeeTx == null) {
            if (!trade.isCurrencyForTakerFeeBtc())
                takeOfferFeeTx = getBsqWalletService().getTransaction(takeOfferFeeTxId);
            else
                takeOfferFeeTx = getBtcWalletService().getTransaction(takeOfferFeeTxId);
        }
        return takeOfferFeeTx;
    }

    @Override
    public NodeAddress getMyNodeAddress() {
        return getP2PService().getAddress();
    }

    public void setPaymentStartedAckMessage(AckMessage ackMessage) {
        MessageState messageState = ackMessage.isSuccess() ?
                MessageState.ACKNOWLEDGED :
                MessageState.FAILED;
        setPaymentStartedMessageState(messageState);
    }

    public void setPaymentStartedMessageState(MessageState paymentStartedMessageStateProperty) {
        this.paymentStartedMessageStateProperty.set(paymentStartedMessageStateProperty);
        if (tradeManager != null) {
            tradeManager.requestPersistence();
        }
    }

    public void setDepositTxSentAckMessage(AckMessage ackMessage) {
        MessageState messageState = ackMessage.isSuccess() ?
                MessageState.ACKNOWLEDGED :
                MessageState.FAILED;
        setDepositTxMessageState(messageState);
    }

    public void setDepositTxMessageState(MessageState messageState) {
        this.depositTxMessageStateProperty.set(messageState);
        if (tradeManager != null) {
            tradeManager.requestPersistence();
        }
    }

    public boolean maybeClearSensitiveData() {
        boolean changed = false;
        if (tradingPeer.getPaymentAccountPayload() != null || tradingPeer.getContractAsJson() != null) {
            // If tradingPeer was null in persisted data from some error cases we set a new one to not cause nullPointers
            this.tradingPeer = new TradingPeer();
            buyerPaymentAccountValidated = false;
            changed = true;
        }
        return changed;
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Delegates
    ///////////////////////////////////////////////////////////////////////////////////////////

    public BtcWalletService getBtcWalletService() {
        return provider.getBtcWalletService();
    }

    public AccountAgeWitnessService getAccountAgeWitnessService() {
        return provider.getAccountAgeWitnessService();
    }

    public P2PService getP2PService() {
        return provider.getP2PService();
    }

    public BsqWalletService getBsqWalletService() {
        return provider.getBsqWalletService();
    }

    public TradeWalletService getTradeWalletService() {
        return provider.getTradeWalletService();
    }

    public BtcFeeReceiverService getBtcFeeReceiverService() {
        return provider.getBtcFeeReceiverService();
    }

    public DelayedPayoutTxReceiverService getDelayedPayoutTxReceiverService() {
        return provider.getDelayedPayoutTxReceiverService();
    }

    public User getUser() {
        return provider.getUser();
    }

    public OpenOfferManager getOpenOfferManager() {
        return provider.getOpenOfferManager();
    }

    public ReferralIdService getReferralIdService() {
        return provider.getReferralIdService();
    }

    public FilterManager getFilterManager() {
        return provider.getFilterManager();
    }

    public FilterPolicyService getFilterPolicyService() {
        return provider.getFilterPolicyService();
    }

    public TradeStatisticsManager getTradeStatisticsManager() {
        return provider.getTradeStatisticsManager();
    }

    public MediatorManager getMediatorManager() {
        return provider.getMediatorManager();
    }

    public RefundAgentManager getRefundAgentManager() {
        return provider.getRefundAgentManager();
    }

    public KeyRing getKeyRing() {
        return provider.getKeyRing();
    }

    public DaoFacade getDaoFacade() {
        return provider.getDaoFacade();
    }

    public FeeService getFeeService() {
        return provider.getFeeService();
    }

    public PriceFeedService getPriceFeedService() {
        return provider.getPriceFeedService();
    }
}
