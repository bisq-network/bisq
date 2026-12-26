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

package bisq.core.trade.txproof.xmr;

import bisq.core.btc.setup.WalletsSetup;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.support.dispute.mediation.MediationManager;
import bisq.core.support.dispute.refund.RefundManager;
import bisq.core.trade.ClosedTradableManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.FailedTradesManager;
import bisq.core.trade.model.Tradable;
import bisq.core.trade.model.bisq_v1.SellerTrade;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.SellerProtocol;
import bisq.core.trade.txproof.AssetTxProofResult;
import bisq.core.trade.txproof.AssetTxProofService;
import bisq.core.user.AutoConfirmSettings;
import bisq.core.user.Preferences;
import bisq.core.xmr.knaccc.monero.crypto.CryptoUtil;

import bisq.network.Socks5ProxyProvider;
import bisq.network.p2p.BootstrapListener;
import bisq.network.p2p.P2PService;

import bisq.common.app.DevEnv;
import bisq.common.config.Config;

import javax.inject.Named;

import javax.inject.Inject;
import javax.inject.Singleton;

import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.monadic.MonadicBinding;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ChangeListener;

import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import lombok.extern.slf4j.Slf4j;

import static com.google.common.base.Preconditions.checkNotNull;

/**
 * Entry point for clients to request tx proof and trigger auto-confirm if all conditions
 * are met.
 */
@Slf4j
@Singleton
public class XmrTxProofService implements AssetTxProofService {
    private final FilterPolicyService filterPolicyService;
    private final Preferences preferences;
    private final TradeManager tradeManager;
    private final ClosedTradableManager closedTradableManager;
    private final FailedTradesManager failedTradesManager;
    private final MediationManager mediationManager;
    private final RefundManager refundManager;
    private final P2PService p2PService;
    private final WalletsSetup walletsSetup;
    private final Socks5ProxyProvider socks5ProxyProvider;
    private final boolean allowLanForHttpRequests;
    private final boolean allowClearnetHttpRequests;
    private final Map<String, XmrTxProofRequestsPerTrade> servicesByTradeId = new HashMap<>();
    // Trades whose proof has succeeded during a hold
    private final Set<SellerTrade> tradesOnHold = new HashSet<>();
    private AutoConfirmSettings autoConfirmSettings;
    private final Map<String, ChangeListener<Trade.State>> tradeStateListenerMap = new HashMap<>();
    private ChangeListener<Number> btcPeersListener, btcBlockListener;
    private BootstrapListener bootstrapListener;
    private MonadicBinding<Boolean> p2pNetworkAndWalletReady;
    private ChangeListener<Boolean> p2pNetworkAndWalletReadyListener;


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor
    ///////////////////////////////////////////////////////////////////////////////////////////

    @SuppressWarnings("WeakerAccess")
    @Inject
    public XmrTxProofService(FilterPolicyService filterPolicyService,
                             Preferences preferences,
                             TradeManager tradeManager,
                             ClosedTradableManager closedTradableManager,
                             FailedTradesManager failedTradesManager,
                             MediationManager mediationManager,
                             RefundManager refundManager,
                             P2PService p2PService,
                             WalletsSetup walletsSetup,
                             Socks5ProxyProvider socks5ProxyProvider,
                             @Named(Config.ALLOW_LAN_FOR_HTTP_REQUESTS) boolean allowLanForHttpRequests,
                             @Named(Config.ALLOW_CLEARNET_HTTP_REQUESTS) boolean allowClearnetHttpRequests) {
        this.filterPolicyService = filterPolicyService;
        this.preferences = preferences;
        this.tradeManager = tradeManager;
        this.closedTradableManager = closedTradableManager;
        this.failedTradesManager = failedTradesManager;
        this.mediationManager = mediationManager;
        this.refundManager = refundManager;
        this.p2PService = p2PService;
        this.walletsSetup = walletsSetup;
        this.socks5ProxyProvider = socks5ProxyProvider;
        this.allowLanForHttpRequests = allowLanForHttpRequests;
        this.allowClearnetHttpRequests = allowClearnetHttpRequests;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // API
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public void onAllServicesInitialized() {
        // As we might trigger the payout tx we want to be sure that we are well connected to the Bitcoin network.
        // onAllServicesInitialized is called once we have received the initial data but we want to have our
        // hidden service published and upDatedDataResponse received before we start.
        BooleanProperty isP2pBootstrapped = isP2pBootstrapped();
        BooleanProperty hasSufficientBtcPeers = hasSufficientBtcPeers();
        BooleanProperty isBtcBlockDownloadComplete = isBtcBlockDownloadComplete();
        if (isP2pBootstrapped.get() && hasSufficientBtcPeers.get() && isBtcBlockDownloadComplete.get()) {
            onP2pNetworkAndWalletReady();
        } else {
            p2pNetworkAndWalletReady = EasyBind.combine(isP2pBootstrapped, hasSufficientBtcPeers, isBtcBlockDownloadComplete,
                    (bootstrapped, sufficientPeers, downloadComplete) ->
                            bootstrapped && sufficientPeers && downloadComplete);

            p2pNetworkAndWalletReadyListener = (observable, oldValue, newValue) -> {
                if (newValue) {
                    onP2pNetworkAndWalletReady();
                }
            };
            p2pNetworkAndWalletReady.subscribe(p2pNetworkAndWalletReadyListener);
        }
    }

    @Override
    public void shutDown() {
        servicesByTradeId.values().forEach(XmrTxProofRequestsPerTrade::terminate);
        servicesByTradeId.clear();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Private
    ///////////////////////////////////////////////////////////////////////////////////////////

    private void onP2pNetworkAndWalletReady() {
        if (p2pNetworkAndWalletReady != null) {
            p2pNetworkAndWalletReady.removeListener(p2pNetworkAndWalletReadyListener);
            p2pNetworkAndWalletReady = null;
            p2pNetworkAndWalletReadyListener = null;
        }

        if (preferences.findAutoConfirmSettings("XMR").isEmpty()) {
            log.error("AutoConfirmSettings is not present");
            return;
        }
        autoConfirmSettings = preferences.findAutoConfirmSettings("XMR").get();

        // We register a listener to stop running services. For new trades we check anyway in the trade validation
        filterPolicyService.addListener(() -> {
            if (isAutoConfDisabledByFilter()) {
                servicesByTradeId.values().stream().map(XmrTxProofRequestsPerTrade::getTrade).forEach(trade ->
                        trade.setAssetTxProofResult(AssetTxProofResult.FEATURE_DISABLED
                                .details(Res.get("portfolio.pending.autoConf.state.stopped"))));
                tradesOnHold.stream()
                        .filter(trade -> trade.getHold().isPresent())
                        .forEach(trade -> trade.setAssetTxProofResult(AssetTxProofResult.FEATURE_DISABLED
                                .details(Res.get("portfolio.pending.autoConf.state.stopped"))));
                tradeManager.requestPersistence();
                shutDown();
            }
            requestAgainAfterHold();
        });

        // We listen on open trades added and removed (e.g. moved to failed or closed trades)
        ObservableList<Trade> tradableList = tradeManager.getObservableList();
        tradableList.addListener((ListChangeListener<Tradable>) c -> {
            while (c.next()) {
                if (c.wasRemoved()) {
                    removeTrades(c.getRemoved());
                }
                if (c.wasAdded()) {
                    processTrades(c.getAddedSubList());
                }
            }
        });

        // Process existing trades
        processTrades(tradableList);
    }

    private void processTrades(List<? extends Tradable> trades) {
        trades.stream()
                .filter(trade -> trade instanceof SellerTrade)
                .map(trade -> (SellerTrade) trade)
                .filter(this::isXmrTrade)
                .filter(trade -> !trade.isFiatReceived()) // Phase name is from the time when it was fiat only. Means counter currency (XMR) received.
                .forEach(this::processTradeOrAddListener);
    }

    // Basic requirements are fulfilled.
    // We process further if we are in the expected state or register a listener
    private void processTradeOrAddListener(SellerTrade trade) {
        if (isExpectedTradeState(trade.getTradeState())) {
            startRequestsIfValid(trade);
        } else {
            // We are expecting SELLER_RECEIVED_FIAT_PAYMENT_INITIATED_MSG in the future, so listen on changes
            ChangeListener<Trade.State> tradeStateListener = (observable, oldValue, newValue) -> {
                if (isExpectedTradeState(newValue)) {
                    ChangeListener<Trade.State> listener = tradeStateListenerMap.remove(trade.getId());
                    if (listener != null) {
                        trade.stateProperty().removeListener(listener);
                    }

                    startRequestsIfValid(trade);
                }
            };
            tradeStateListenerMap.put(trade.getId(), tradeStateListener);
            trade.stateProperty().addListener(tradeStateListener);
        }
    }

    private void removeTrades(List<? extends Tradable> removed) {
        for (Tradable tradable : removed) {
            if (tradable instanceof SellerTrade trade) {
                tradesOnHold.remove(trade);
                XmrTxProofRequestsPerTrade service = servicesByTradeId.remove(trade.getId());
                if (service != null) {
                    service.terminate();
                }
                ChangeListener<Trade.State> listener = tradeStateListenerMap.remove(trade.getId());
                if (listener != null) {
                    trade.stateProperty().removeListener(listener);
                }
            }
        }
    }

    // The trade can have changed during the hold, and the auto-confirmation can be stopped or turned off, so all checks
    // are done again
    private void requestAgainAfterHold() {
        List<SellerTrade> trades = tradesOnHold.stream().filter(trade -> trade.getHold().isEmpty()).toList();
        trades.forEach(tradesOnHold::remove);
        trades.stream()
                .filter(trade -> tradeManager.getObservableList().contains(trade))
                .filter(trade -> isExpectedTradeState(trade.getTradeState()))
                .forEach(this::startRequestsIfValid);
    }

    private void startRequestsIfValid(SellerTrade trade) {
        String txHash = trade.getCounterCurrencyTxId();
        String txKey = trade.getCounterCurrencyExtraData();

        if (is32BitHexStringInValid(txHash) || is32BitHexStringInValid(txKey)) {
            trade.setAssetTxProofResult(AssetTxProofResult.INVALID_DATA.details(Res.get("portfolio.pending.autoConf.state.txKeyOrTxIdInvalid")));
            tradeManager.requestPersistence();
            return;
        }

        String canonicalTxKey = CryptoUtil.toCanonicalTxKey(txKey);
        if (!txKey.equals(canonicalTxKey)) {
            log.error("Provided txKey is not in canonical form. txKey={}, canonicalTxKey={}", txKey, canonicalTxKey);
            trade.setAssetTxProofResult(AssetTxProofResult.INVALID_DATA.details(Res.get("portfolio.pending.autoConf.state.txKeyOrTxIdInvalid")));
            tradeManager.requestPersistence();
            return;
        }

        if (isAutoConfDisabledByFilter()) {
            trade.setAssetTxProofResult(AssetTxProofResult.FEATURE_DISABLED
                    .details(Res.get("portfolio.pending.autoConf.state.stopped")));
            tradeManager.requestPersistence();
            return;
        }

        if (wasTxKeyReUsed(trade, tradeManager.getObservableList())) {
            trade.setAssetTxProofResult(AssetTxProofResult.INVALID_DATA
                    .details(Res.get("portfolio.pending.autoConf.state.xmr.txKeyReused")));
            tradeManager.requestPersistence();
            return;
        }

        startRequests(trade);
    }

    private void startRequests(SellerTrade trade) {
        XmrTxProofRequestsPerTrade service = new XmrTxProofRequestsPerTrade(socks5ProxyProvider,
                trade,
                autoConfirmSettings,
                mediationManager,
                filterPolicyService,
                refundManager,
                allowLanForHttpRequests,
                allowClearnetHttpRequests);
        servicesByTradeId.put(trade.getId(), service);
        service.requestFromAllServices(
                assetTxProofResult -> {
                    if (!tradeManager.getObservableList().contains(trade)) {
                        servicesByTradeId.remove(trade.getId());
                        return;
                    }
                    if (assetTxProofResult == AssetTxProofResult.COMPLETED && trade.getHold().isPresent()) {
                        log.info("We auto-confirm trade {} only after its hold has ended", trade.getShortId());
                        tradesOnHold.add(trade);
                        servicesByTradeId.remove(trade.getId());
                        return;
                    }

                    trade.setAssetTxProofResult(assetTxProofResult);

                    if (assetTxProofResult == AssetTxProofResult.COMPLETED) {
                        log.info("###########################################################################################");
                        log.info("We auto-confirm trade {} as our all our services for the tx proof completed successfully", trade.getShortId());
                        log.info("###########################################################################################");

                        ((SellerProtocol) tradeManager.getTradeProtocol(trade)).onPaymentReceived(() -> {
                        }, errorMessage -> {
                        });
                    }

                    if (assetTxProofResult.isTerminal()) {
                        servicesByTradeId.remove(trade.getId());
                    }

                    tradeManager.requestPersistence();
                },
                (errorMessage, throwable) -> {
                    log.error(errorMessage);
                });
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Startup checks
    ///////////////////////////////////////////////////////////////////////////////////////////

    private BooleanProperty isBtcBlockDownloadComplete() {
        BooleanProperty result = new SimpleBooleanProperty();
        if (walletsSetup.isDownloadComplete()) {
            result.set(true);
        } else {
            btcBlockListener = (observable, oldValue, newValue) -> {
                if (walletsSetup.isDownloadComplete()) {
                    walletsSetup.downloadPercentageProperty().removeListener(btcBlockListener);
                    result.set(true);
                }
            };
            walletsSetup.downloadPercentageProperty().addListener(btcBlockListener);
        }
        return result;
    }

    private BooleanProperty hasSufficientBtcPeers() {
        BooleanProperty result = new SimpleBooleanProperty();
        if (walletsSetup.hasSufficientPeersForBroadcast()) {
            result.set(true);
        } else {
            btcPeersListener = (observable, oldValue, newValue) -> {
                if (walletsSetup.hasSufficientPeersForBroadcast()) {
                    walletsSetup.numPeersProperty().removeListener(btcPeersListener);
                    result.set(true);
                }
            };
            walletsSetup.numPeersProperty().addListener(btcPeersListener);
        }
        return result;
    }

    private BooleanProperty isP2pBootstrapped() {
        BooleanProperty result = new SimpleBooleanProperty();
        if (p2PService.isBootstrapped()) {
            result.set(true);
        } else {
            bootstrapListener = new BootstrapListener() {
                @Override
                public void onDataReceived() {
                    p2PService.removeP2PServiceListener(bootstrapListener);
                    result.set(true);
                }
            };
            p2PService.addP2PServiceListener(bootstrapListener);
        }
        return result;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Validation
    ///////////////////////////////////////////////////////////////////////////////////////////

    private boolean isXmrTrade(Trade trade) {
        return (checkNotNull(trade.getOffer()).getCurrencyCode().equals("XMR"));
    }

    private boolean isExpectedTradeState(Trade.State newValue) {
        return newValue == Trade.State.SELLER_RECEIVED_FIAT_PAYMENT_INITIATED_MSG;
    }

    static boolean is32BitHexStringInValid(String hexString) {
        if (hexString == null || hexString.isEmpty() || !hexString.matches("[a-fA-F0-9]{64}")) {
            log.warn("Invalid hexString: {}", hexString);
            return true;
        }

        return false;
    }

    private boolean isAutoConfDisabledByFilter() {
        return filterPolicyService.isAutoConfDisabled();
    }

    private boolean wasTxKeyReUsed(Trade trade, List<Trade> activeTrades) {
        // For dev testing we reuse test data, so we ignore that check
        if (DevEnv.isDevMode()) {
            return false;
        }

        // We need to prevent that a user tries to scam by reusing a txKey and txHash of a previous XMR trade with
        // the same user (same address) and same amount.
        // We check additionally to the txKey also the txHash though different
        // txKey is not possible to get a valid result at proof.
        Stream<Trade> failedAndOpenTrades = Stream.concat(
                activeTrades.stream(),
                failedTradesManager.getObservableList().stream());
        Stream<Trade> closedTrades = closedTradableManager.getObservableList().stream()
                .filter(tradable -> tradable instanceof Trade)
                .map(tradable -> (Trade) tradable);
        Stream<Trade> allTrades = Stream.concat(failedAndOpenTrades, closedTrades);
        String tradeTxKey = trade.getCounterCurrencyExtraData();
        String tradeTxHash = trade.getCounterCurrencyTxId();
        return allTrades
                .filter(t -> !t.getId().equals(trade.getId())) // ignore same trade
                .anyMatch(t -> {
                    String txKey = t.getCounterCurrencyExtraData();
                    String txHash = t.getCounterCurrencyTxId();
                    if (txKey == null || txHash == null) {
                        return false;
                    }

                    boolean alreadyUsed = txKey.equalsIgnoreCase(tradeTxKey);
                    if (alreadyUsed) {
                        log.warn("Peer used the XMR tx key already at another trade with trade ID {}. " +
                                "This might be a scam attempt.", t.getId());
                        return alreadyUsed;
                    }
                    alreadyUsed = txHash.equalsIgnoreCase(tradeTxHash);
                    if (alreadyUsed) {
                        log.warn("Peer used the XMR tx ID already at another trade with trade ID {}. " +
                                "This might be a scam attempt.", t.getId());
                    }
                    return alreadyUsed;
                });
    }
}
