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

package bisq.core.offer.bsq_swap;

import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.dao.DaoFacade;
import bisq.core.dao.state.DaoStateListener;
import bisq.core.dao.state.model.blockchain.Block;
import bisq.core.locale.Res;
import bisq.core.monetary.Price;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferBookService;
import bisq.core.offer.OfferDirection;
import bisq.core.offer.OfferPayloadBase;
import bisq.core.offer.OfferUtil;
import bisq.core.offer.OpenOffer;
import bisq.core.offer.OpenOfferManager;
import bisq.core.offer.TradeKind;
import bisq.core.offer.placeoffer.bsq_swap.PlaceBsqSwapOfferModel;
import bisq.core.offer.placeoffer.bsq_swap.PlaceBsqSwapOfferProtocol;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.provider.fee.FeeService;

import bisq.network.p2p.BootstrapListener;
import bisq.network.p2p.NodeAddress;
import bisq.network.p2p.P2PService;

import bisq.common.UserThread;
import bisq.common.app.Version;
import bisq.common.crypto.ProofOfWorkService;
import bisq.common.crypto.PubKeyRing;
import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.handlers.ResultHandler;

import org.bitcoinj.core.Coin;

import javax.inject.Inject;
import javax.inject.Singleton;

import javafx.collections.ListChangeListener;

import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import lombok.extern.slf4j.Slf4j;

import static com.google.common.base.Preconditions.checkArgument;

@Slf4j
@Singleton
public class OpenBsqSwapOfferService {
    // Nodes do not check the proof of work of BSQ swap offers. The payload of an offer still requires one, so it is
    // minted without difficulty. Older versions accept it as long as the filter has no proof of work settings.
    private static final ProofOfWorkService PROOF_OF_WORK_SERVICE = ProofOfWorkService.forVersion(0).orElseThrow();
    private static final double PROOF_OF_WORK_DIFFICULTY = 0;

    private final OpenOfferManager openOfferManager;
    private final BtcWalletService btcWalletService;
    private final BsqWalletService bsqWalletService;
    private final FeeService feeService;
    private final P2PService p2PService;
    private final DaoFacade daoFacade;
    private final OfferBookService offerBookService;
    private final OfferUtil offerUtil;
    private final PubKeyRing pubKeyRing;

    private final Map<String, OpenBsqSwapOffer> openBsqSwapOffersById = new HashMap<>();
    private final ListChangeListener<OpenOffer> offerListChangeListener;
    private final DaoStateListener daoStateListener;
    private final BootstrapListener bootstrapListener;

    @Inject
    public OpenBsqSwapOfferService(OpenOfferManager openOfferManager,
                                   BtcWalletService btcWalletService,
                                   BsqWalletService bsqWalletService,
                                   FeeService feeService,
                                   P2PService p2PService,
                                   DaoFacade daoFacade,
                                   OfferBookService offerBookService,
                                   OfferUtil offerUtil,
                                   PubKeyRing pubKeyRing) {
        this.openOfferManager = openOfferManager;
        this.btcWalletService = btcWalletService;
        this.bsqWalletService = bsqWalletService;
        this.feeService = feeService;
        this.p2PService = p2PService;
        this.daoFacade = daoFacade;
        this.offerBookService = offerBookService;
        this.offerUtil = offerUtil;
        this.pubKeyRing = pubKeyRing;

        offerListChangeListener = c -> {
            c.next();
            if (c.wasAdded()) {
                onOpenOffersAdded(c.getAddedSubList());
            } else if (c.wasRemoved()) {
                onOpenOffersRemoved(c.getRemoved());
            }
        };
        bootstrapListener = new BootstrapListener() {
            @Override
            public void onDataReceived() {
                onP2PServiceReady();
                p2PService.removeP2PServiceListener(bootstrapListener);
            }
        };
        daoStateListener = new DaoStateListener() {
            @Override
            public void onParseBlockCompleteAfterBatchProcessing(Block block) {
                // The balance gets updated at the same event handler but we do not know which handler
                // gets called first, so we delay here a bit to be sure the balance is set
                UserThread.runAfter(() -> {
                    onDaoReady();
                    daoFacade.removeBsqStateListener(daoStateListener);
                }, 100, TimeUnit.MILLISECONDS);
            }
        };
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // API
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void onAllServicesInitialized() {
        if (p2PService.isBootstrapped()) {
            onP2PServiceReady();
        } else {
            p2PService.addP2PServiceListener(bootstrapListener);
        }
    }

    private void onP2PServiceReady() {
        if (daoFacade.isParseBlockChainComplete()) {
            onDaoReady();
        } else {
            daoFacade.addBsqStateListener(daoStateListener);
        }
    }

    private void onDaoReady() {
        openOfferManager.getObservableList().addListener(offerListChangeListener);
        onOpenOffersAdded(openOfferManager.getObservableList());
    }

    public void shutDown() {
        openOfferManager.getObservableList().removeListener(offerListChangeListener);
        p2PService.removeP2PServiceListener(bootstrapListener);
        daoFacade.removeBsqStateListener(daoStateListener);
    }

    public void requestNewOffer(String offerId,
                                OfferDirection direction,
                                Coin amount,
                                Coin minAmount,
                                Price price,
                                Consumer<Offer> resultHandler,
                                Consumer<String> errorHandler) {
        log.info("offerId={}, \n" +
                        "direction={}, \n" +
                        "price={}, \n" +
                        "amount={}, \n" +
                        "minAmount={}, \n",
                offerId,
                direction,
                price.getValue(),
                amount.value,
                minAmount.value);

        NodeAddress makerAddress = Objects.requireNonNull(p2PService.getAddress());
        offerUtil.validateBasicOfferData(PaymentMethod.BSQ_SWAP, "BSQ");

        PROOF_OF_WORK_SERVICE.mint(offerId, makerAddress.getFullAddress(), PROOF_OF_WORK_DIFFICULTY)
                .whenComplete((proofOfWork, throwable) -> {
                    // We got called from a non user thread...
                    UserThread.execute(() -> {
                        if (throwable != null) {
                            // PoW mint runs on a CompletableFuture executor. Without surfacing
                            // the failure here neither resultHandler nor errorHandler fires
                            // and the gRPC create-offer call would hang forever.
                            log.error("PoW mint failed for {}: {}", offerId, throwable.toString(), throwable);
                            errorHandler.accept("PoW mint failed: " + throwable.getMessage());
                            return;
                        }

                        BsqSwapOfferPayload bsqSwapOfferPayload = new BsqSwapOfferPayload(offerId,
                                new Date().getTime(),
                                makerAddress,
                                pubKeyRing,
                                direction,
                                price.getValue(),
                                amount.getValue(),
                                minAmount.getValue(),
                                proofOfWork,
                                Version.VERSION,
                                Version.TRADE_PROTOCOL_VERSION);
                        resultHandler.accept(new Offer(bsqSwapOfferPayload));
                    });
                });
    }

    public void placeBsqSwapOffer(Offer offer,
                                  Runnable resultHandler,
                                  ErrorMessageHandler errorMessageHandler) {
        checkArgument(offer.isBsqSwapOffer());

        // The trade fee and the trade limit of the offer come from the DAO state
        if (!daoFacade.isDaoStateReadyAndInSync()) {
            String errorMessage = Res.get("popup.warning.daoStateNotReady");
            // The create offer screen shows the error of the offer, not the one of the handler
            offer.setErrorMessage(errorMessage);
            errorMessageHandler.handleErrorMessage(errorMessage);
            return;
        }

        Optional<String> stopReason = openOfferManager.getNewTradeStopReason(TradeKind.BSQ_SWAP);
        if (stopReason.isPresent()) {
            offer.setErrorMessage(stopReason.get());
            errorMessageHandler.handleErrorMessage(stopReason.get());
            return;
        }

        PlaceBsqSwapOfferModel model = new PlaceBsqSwapOfferModel(offer, offerBookService);
        PlaceBsqSwapOfferProtocol protocol = new PlaceBsqSwapOfferProtocol(model,
                () -> {
                    OpenOffer openOffer = new OpenOffer(offer);
                    // Run the per-service ctor synchronously before signalling success so the
                    // gRPC reply reflects whether the offer is fully tracked (wallet listeners
                    // attached, funded-state evaluable). If we let the offerListChangeListener
                    // do this on UserThread after addOpenBsqSwapOffer, a ctor exception (e.g.
                    // "tradeFee must be positive") would be logged by the global uncaught-
                    // exception handler but the gRPC call would still return success on a
                    // broken offer — the contract has to carry the failure to the caller.
                    try {
                        registerOpenBsqSwapOffer(openOffer);
                    } catch (RuntimeException e) {
                        log.error("Failed to register OpenBsqSwapOffer for {}: {}",
                                offer.getId(), e.toString(), e);
                        if (model.isOfferAddedToOfferBook()) {
                            offerBookService.removeOffer(offer.getOfferPayloadBase(),
                                    () -> log.info("Rolled back offer publish after registration failure: {}",
                                            offer.getId()),
                                    err -> log.error("Failed to roll back offer publish for {}: {}",
                                            offer.getId(), err));
                        }
                        errorMessageHandler.handleErrorMessage(
                                "Failed to register open BSQ swap offer: " + e.getMessage());
                        return;
                    }
                    openOfferManager.addOpenBsqSwapOffer(openOffer);
                    resultHandler.run();
                },
                errorMessageHandler
        );
        protocol.placeOffer();
    }

    /**
     * Builds, tracks, and initialises the funded-state of an OpenBsqSwapOffer for
     * a given OpenOffer. Throws if either the ctor or applyFundingState fails; in
     * the applyFundingState failure case the map entry + wallet/fee listeners
     * attached by the ctor are torn down before the exception propagates so a
     * failed register never leaves orphan state behind. Caller decides whether
     * to surface the failure (gRPC create path) or let it propagate to the
     * global UncaughtExceptionHandler (listener path).
     */
    private OpenBsqSwapOffer registerOpenBsqSwapOffer(OpenOffer openOffer) {
        OpenBsqSwapOffer openBsqSwapOffer = new OpenBsqSwapOffer(openOffer,
                this,
                feeService,
                btcWalletService,
                bsqWalletService,
                daoFacade);
        OpenBsqSwapOffer prev = openBsqSwapOffersById.put(openOffer.getId(), openBsqSwapOffer);
        if (prev != null) {
            prev.removeListeners();
        }
        try {
            openBsqSwapOffer.applyFundingState();
        } catch (RuntimeException e) {
            openBsqSwapOffersById.remove(openOffer.getId(), openBsqSwapOffer);
            openBsqSwapOffer.removeListeners();
            throw e;
        }
        return openBsqSwapOffer;
    }

    public void activateOpenOffer(OpenOffer openOffer,
                                  ResultHandler resultHandler,
                                  ErrorMessageHandler errorMessageHandler) {
        openOfferManager.activateOpenOffer(openOffer, resultHandler, errorMessageHandler);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Package scope
    ///////////////////////////////////////////////////////////////////////////////////////////

    void requestPersistence() {
        openOfferManager.requestPersistence();
    }

    void enableBsqSwapOffer(OpenOffer openOffer) {
        offerBookService.addOffer(openOffer.getOffer(),
                () -> {
                    openOffer.setState(OpenOffer.State.AVAILABLE);
                    openOfferManager.requestPersistence();
                    openOfferManager.onOfferPublished();
                    log.info("enableBsqSwapOffer{}", openOffer.getShortId());
                },
                errorMessage -> log.warn("Failed to enableBsqSwapOffer {}", openOffer.getShortId()));
    }

    void disableBsqSwapOffer(OpenOffer openOffer) {
        OfferPayloadBase offerPayloadBase = openOffer.getOffer().getOfferPayloadBase();
        offerBookService.removeOffer(offerPayloadBase,
                () -> log.info("disableBsqSwapOffer {}", openOffer.getShortId()),
                errorMessage -> log.warn("Failed to disableBsqSwapOffer {}", openOffer.getShortId()));
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Handlers
    ///////////////////////////////////////////////////////////////////////////////////////////

    private void onOpenOffersAdded(List<? extends OpenOffer> list) {
        list.stream()
                .filter(openOffer -> openOffer.getOffer().isBsqSwapOffer())
                .filter(openOffer -> !openOffer.isDeactivated())
                .forEach(openOffer -> {
                    if (openBsqSwapOffersById.containsKey(openOffer.getId())) {
                        // Already tracked by placeBsqSwapOffer's synchronous path; skip
                        // to avoid re-running the ctor + leaking wallet listeners.
                        return;
                    }
                    // No gRPC reply pending on this path. Let any failure propagate to
                    // CommonSetup's global UncaughtExceptionHandler. The helper itself
                    // cleans up map/listener state on throw so nothing is orphaned.
                    registerOpenBsqSwapOffer(openOffer);
                });
    }

    private void onOpenOffersRemoved(List<? extends OpenOffer> list) {
        list.stream()
                .filter(openOffer -> openOffer.getOffer().isBsqSwapOffer())
                .map(OpenOffer::getId)
                .forEach(offerId -> {
                    if (openBsqSwapOffersById.containsKey(offerId)) {
                        openBsqSwapOffersById.get(offerId).removeListeners();
                        openBsqSwapOffersById.remove(offerId);
                    }
                });
    }
}
