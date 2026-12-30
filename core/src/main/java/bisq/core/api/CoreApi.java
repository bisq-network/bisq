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

package bisq.core.api;

import bisq.core.api.model.AddressBalanceInfo;
import bisq.core.api.model.BalancesInfo;
import bisq.core.api.model.SecurityAdvisoryStatus;
import bisq.core.api.model.TxFeeRateInfo;
import bisq.core.dao.governance.bond.role.BondedRole;
import bisq.core.dao.governance.myvote.MyVote;
import bisq.core.dao.state.model.governance.Ballot;
import bisq.core.dao.state.model.governance.BondedRoleType;
import bisq.core.dao.state.model.governance.Cycle;
import bisq.core.dao.state.model.governance.EvaluatedProposal;
import bisq.core.dao.state.model.governance.Proposal;
import bisq.core.btc.wallet.TxBroadcaster;
import bisq.core.monetary.Price;
import bisq.core.offer.Offer;
import bisq.core.offer.OpenOffer;
import bisq.core.payment.PaymentAccount;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.trade.bisq_v1.TradeResultHandler;
import bisq.core.trade.model.Tradable;
import bisq.core.trade.model.TradeModel;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.model.bsq_swap.BsqSwapTrade;
import bisq.core.trade.statistics.TradeStatisticsManager;

import bisq.common.app.Version;
import bisq.common.config.Config;
import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.handlers.ExceptionHandler;
import bisq.common.handlers.ResultHandler;
import bisq.common.util.Tuple2;

import bisq.proto.grpc.GetTradesRequest;

import org.bitcoinj.core.Transaction;

import javax.inject.Inject;
import javax.inject.Singleton;

import com.google.common.util.concurrent.FutureCallback;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

import static bisq.proto.grpc.EditOfferRequest.EditType;

/**
 * Provides high level interface to functionality of core Bisq features.
 * E.g. useful for different APIs to access data of different domains of Bisq.
 */
@Singleton
@Slf4j
public class CoreApi {

    @Getter
    private final Config config;
    private final CoreDaoService coreDaoService;
    private final CoreDisputeAgentsService coreDisputeAgentsService;
    private final CoreHelpService coreHelpService;
    private final CoreSecurityAdvisoriesService coreSecurityAdvisoriesService;
    private final CoreOffersService coreOffersService;
    private final CorePaymentAccountsService paymentAccountsService;
    private final CorePriceService corePriceService;
    private final CoreTradesService coreTradesService;
    private final CoreWalletsService walletsService;
    private final TradeStatisticsManager tradeStatisticsManager;

    @Inject
    public CoreApi(Config config,
                   CoreDaoService coreDaoService,
                   CoreDisputeAgentsService coreDisputeAgentsService,
                   CoreHelpService coreHelpService,
                   CoreSecurityAdvisoriesService coreSecurityAdvisoriesService,
                   CoreOffersService coreOffersService,
                   CorePaymentAccountsService paymentAccountsService,
                   CorePriceService corePriceService,
                   CoreTradesService coreTradesService,
                   CoreWalletsService walletsService,
                   TradeStatisticsManager tradeStatisticsManager) {
        this.config = config;
        this.coreDaoService = coreDaoService;
        this.coreDisputeAgentsService = coreDisputeAgentsService;
        this.coreHelpService = coreHelpService;
        this.coreSecurityAdvisoriesService = coreSecurityAdvisoriesService;
        this.coreOffersService = coreOffersService;
        this.paymentAccountsService = paymentAccountsService;
        this.coreTradesService = coreTradesService;
        this.corePriceService = corePriceService;
        this.walletsService = walletsService;
        this.tradeStatisticsManager = tradeStatisticsManager;
    }

    @SuppressWarnings("SameReturnValue")
    public String getVersion() {
        return Version.VERSION;
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Dispute Agents
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void registerDisputeAgent(String disputeAgentType, String registrationKey) {
        coreDisputeAgentsService.registerDisputeAgent(disputeAgentType, registrationKey);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Help
    ///////////////////////////////////////////////////////////////////////////////////////////

    public String getMethodHelp(String methodName) {
        return coreHelpService.getMethodHelp(methodName);
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Security Advisories
    ///////////////////////////////////////////////////////////////////////////////////////////

    public SecurityAdvisoryStatus getSecurityAdvisoryStatus() {
        return coreSecurityAdvisoriesService.getSecurityAdvisoryStatus();
    }

    public void answerSecurityAdvisory(String type, String id, boolean accept) {
        coreSecurityAdvisoriesService.answerSecurityAdvisory(type, id, accept);
    }

    public void withdrawSecurityAdvisoryAnswers() {
        coreSecurityAdvisoriesService.withdrawSecurityAdvisoryAnswers();
    }

    public void setBanListChoice(boolean accept) {
        coreSecurityAdvisoriesService.setBanListChoice(accept);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Offers
    ///////////////////////////////////////////////////////////////////////////////////////////

    public Offer getBsqSwapOffer(String id) {
        return coreOffersService.getBsqSwapOffer(id);
    }

    public Offer getOffer(String id) {
        return coreOffersService.getOffer(id);
    }

    public Offer getOffer(String id, String payloadHash) {
        return coreOffersService.getOffer(id, payloadHash);
    }

    // A request for an offer whose price the node does not know gets the answer of a take of the offer
    public void verifyOfferHasPrice(Offer offer) {
        TakeOfferPreconditions.verifyOfferHasPrice(offer);
    }

    public Offer getBsqSwapOffer(String id, String payloadHash) {
        return coreOffersService.getBsqSwapOffer(id, payloadHash);
    }

    public Optional<Offer> findAvailableOffer(String id) {
        return coreOffersService.findAvailableOffer(id);
    }

    public Optional<OpenOffer> findMyOpenOffer(String id) {
        return coreOffersService.findMyOpenOffer(id);
    }

    public OpenOffer getMyOffer(String id) {
        return coreOffersService.getMyOffer(id);
    }

    public Offer getMyBsqSwapOffer(String id) {
        return coreOffersService.getMyBsqSwapOffer(id);
    }

    public List<Offer> getBsqSwapOffers(String direction) {
        return coreOffersService.getBsqSwapOffers(direction);
    }

    public List<Offer> getOffers(String direction, String currencyCode) {
        return coreOffersService.getOffers(direction, currencyCode);
    }

    public List<OpenOffer> getMyOffers(String direction, String currencyCode) {
        return coreOffersService.getMyOffers(direction, currencyCode);
    }

    public List<Offer> getMyBsqSwapOffers(String direction) {
        return coreOffersService.getMyBsqSwapOffers(direction);
    }

    public OpenOffer getMyOpenBsqSwapOffer(String id) {
        return coreOffersService.getMyOpenBsqSwapOffer(id);
    }

    public void createAndPlaceBsqSwapOffer(String directionAsString,
                                           long amountAsLong,
                                           long minAmountAsLong,
                                           String priceAsString,
                                           Consumer<Offer> resultHandler,
                                           Consumer<String> errorHandler) {
        coreOffersService.createAndPlaceBsqSwapOffer(directionAsString,
                amountAsLong,
                minAmountAsLong,
                priceAsString,
                resultHandler,
                errorHandler);
    }

    public void createAndPlaceOffer(String currencyCode,
                                    String directionAsString,
                                    String price,
                                    boolean useMarketBasedPrice,
                                    double marketPriceMargin,
                                    long amountAsLong,
                                    long minAmountAsLong,
                                    double buyerSecurityDepositPct,
                                    String triggerPrice,
                                    String paymentAccountId,
                                    String makerFeeCurrencyCode,
                                    Consumer<Offer> resultHandler,
                                    Consumer<String> errorHandler) {
        coreOffersService.createAndPlaceOffer(currencyCode,
                directionAsString,
                useMarketBasedPrice ? "0" : price,
                useMarketBasedPrice,
                marketPriceMargin,
                amountAsLong,
                minAmountAsLong,
                buyerSecurityDepositPct,
                triggerPrice,
                paymentAccountId,
                makerFeeCurrencyCode,
                resultHandler,
                errorHandler);
    }

    public void editOffer(String offerId,
                          String price,
                          boolean useMarketBasedPrice,
                          double marketPriceMargin,
                          String triggerPrice,
                          int enable,
                          EditType editType,
                          Runnable resultHandler,
                          Consumer<String> errorHandler) {
        coreOffersService.editOffer(offerId,
                price,
                useMarketBasedPrice,
                marketPriceMargin,
                triggerPrice,
                enable,
                editType,
                resultHandler,
                errorHandler);
    }

    public void cancelOffer(String id, Runnable resultHandler, Consumer<String> errorHandler) {
        coreOffersService.cancelOffer(id, resultHandler, errorHandler);
    }

    public boolean isMyOffer(Offer offer) {
        return coreOffersService.isMyOffer(offer);
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // PaymentAccounts
    ///////////////////////////////////////////////////////////////////////////////////////////

    public PaymentAccount createPaymentAccount(String jsonString) {
        return paymentAccountsService.createPaymentAccount(jsonString);
    }

    public Set<PaymentAccount> getPaymentAccounts() {
        return paymentAccountsService.getPaymentAccounts();
    }

    public List<PaymentMethod> getFiatPaymentMethods() {
        return paymentAccountsService.getFiatPaymentMethods();
    }

    public String getPaymentAccountForm(String paymentMethodId) {
        return paymentAccountsService.getPaymentAccountFormAsString(paymentMethodId);
    }

    public PaymentAccount createCryptoCurrencyPaymentAccount(String accountName,
                                                             String currencyCode,
                                                             String address,
                                                             boolean tradeInstant) {
        return paymentAccountsService.createCryptoCurrencyPaymentAccount(accountName,
                currencyCode,
                address,
                tradeInstant);
    }

    public List<PaymentMethod> getCryptoCurrencyPaymentMethods() {
        return paymentAccountsService.getCryptoCurrencyPaymentMethods();
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Prices
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void getMarketPrice(String currencyCode, Consumer<Double> resultHandler) {
        corePriceService.getMarketPrice(currencyCode, resultHandler);
    }

    public Tuple2<Price, Price> getAverageBsqTradePrice(int days) {
        return corePriceService.getAverageBsqTradePrice(days);
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Trades
    ///////////////////////////////////////////////////////////////////////////////////////////

    // Both take methods take the offer which the caller has looked up with getOffer(id, payloadHash) and has used for
    // the defaults of the request, so that a take cannot get another offer with the same ID
    public void takeBsqSwapOffer(Offer bsqSwapOffer,
                                 long intendedTradeAmount,
                                 TradeResultHandler<BsqSwapTrade> tradeResultHandler,
                                 ErrorMessageHandler errorMessageHandler) {
        coreTradesService.takeBsqSwapOffer(bsqSwapOffer,
                intendedTradeAmount,
                tradeResultHandler,
                errorMessageHandler);
    }

    public void takeOffer(Offer offer,
                          String paymentAccountId,
                          String takerFeeCurrencyCode,
                          long intendedTradeAmount,
                          BooleanSupplier isClientWaiting,
                          Consumer<Trade> resultHandler,
                          ErrorMessageHandler errorMessageHandler,
                          ExceptionHandler exceptionHandler) {
        coreTradesService.takeOffer(offer,
                paymentAccountId,
                takerFeeCurrencyCode,
                intendedTradeAmount,
                isClientWaiting,
                resultHandler,
                errorMessageHandler,
                exceptionHandler);
    }

    public void confirmPaymentStarted(String tradeId, @Nullable String txId, @Nullable String txKey) {
        coreTradesService.confirmPaymentStarted(tradeId, txId, txKey);
    }

    public void confirmPaymentReceived(String tradeId) {
        coreTradesService.confirmPaymentReceived(tradeId);
    }

    public void closeTrade(String tradeId) {
        coreTradesService.closeTrade(tradeId);
    }

    public void withdrawFunds(String tradeId, String address, String memo) {
        coreTradesService.withdrawFunds(tradeId, address, memo);
    }

    public TradeModel getTradeModel(String tradeId) {
        return coreTradesService.getTradeModel(tradeId);
    }

    public List<TradeModel> getOpenTrades() {
        return coreTradesService.getOpenTrades();
    }

    public List<TradeModel> getTradeHistory(GetTradesRequest.Category category) {
        return coreTradesService.getTradeHistory(category);
    }

    public String getTradeRole(TradeModel tradeModel) {
        return coreTradesService.getTradeRole(tradeModel);
    }

    public void failTrade(String tradeId) {
        coreTradesService.failTrade(tradeId);
    }

    public void unFailTrade(String tradeId) {
        coreTradesService.unFailTrade(tradeId);
    }

    public List<OpenOffer> getCanceledOpenOffers() {
        return coreTradesService.getCanceledOpenOffers();
    }

    public String getClosedTradeStateAsString(Tradable tradable) {
        return coreTradesService.getClosedTradeStateAsString(tradable);
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Wallets
    ///////////////////////////////////////////////////////////////////////////////////////////

    public String getNetworkName() {
        return walletsService.getNetworkName();
    }

    public boolean isDaoStateReadyAndInSync() {
        return walletsService.isDaoStateReadyAndInSync();
    }

    public boolean isChainHeightSyncedWithinTolerance() {
        return walletsService.isChainHeightSyncedWithinTolerance();
    }

    public int getBestChainHeight() {
        return walletsService.getBestChainHeight();
    }

    public BalancesInfo getBalances(String currencyCode) {
        return walletsService.getBalances(currencyCode);
    }

    public long getAddressBalance(String addressString) {
        return walletsService.getAddressBalance(addressString);
    }

    public AddressBalanceInfo getAddressBalanceInfo(String addressString) {
        return walletsService.getAddressBalanceInfo(addressString);
    }

    public List<AddressBalanceInfo> getFundingAddresses(boolean onlyFunded) {
        return walletsService.getFundingAddresses(onlyFunded);
    }

    public String getUnusedBsqAddress() {
        return walletsService.getUnusedBsqAddress();
    }

    public void sendBsq(String address,
                        String amount,
                        String txFeeRate,
                        TxBroadcaster.Callback callback) {
        walletsService.sendBsq(address, amount, txFeeRate, callback);
    }

    public void sendBtc(String address,
                        String amount,
                        String txFeeRate,
                        String memo,
                        FutureCallback<Transaction> callback) {
        walletsService.sendBtc(address, amount, txFeeRate, memo, callback);
    }

    public boolean verifyBsqSentToAddress(String address, String amount) {
        return walletsService.verifyBsqSentToAddress(address, amount);
    }

    public void setTxFeeRatePreference(long txFeeRate) {
        walletsService.setTxFeeRatePreference(txFeeRate);
    }

    public void unsetTxFeeRatePreference() {
        walletsService.unsetTxFeeRatePreference();
    }

    public TxFeeRateInfo getMostRecentTxFeeRateInfo() {
        return walletsService.getMostRecentTxFeeRateInfo();
    }

    public Set<Transaction> getTransactions() {
        return walletsService.getTransactions();
    }

    public Transaction getTransaction(String txId) {
        return walletsService.getTransaction(txId);
    }

    public int getTransactionConfirmations(String txId) {
        return walletsService.getTransactionConfirmations(txId);
    }

    public void setWalletPassword(String password, String newPassword) {
        walletsService.setWalletPassword(password, newPassword);
    }

    public void lockWallet() {
        walletsService.lockWallet();
    }

    public void unlockWallet(String password, long timeout) {
        walletsService.unlockWallet(password, timeout);
    }

    public void removeWalletPassword(String password) {
        walletsService.removeWalletPassword(password);
    }

    public int getNumConfirmationsForMostRecentTransaction(String addressString) {
        return walletsService.getNumConfirmationsForMostRecentTransaction(addressString);
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // DAO
    ///////////////////////////////////////////////////////////////////////////////////////////

    public CoreDaoService.CycleSnapshot getDaoCycleSnapshot() {
        return coreDaoService.getCycleSnapshot();
    }

    public List<Cycle> getDaoCycles() {
        return coreDaoService.getCycles();
    }

    public int getDaoCycleIndex(Cycle cycle) {
        return coreDaoService.getCycleIndex(cycle);
    }

    public List<Proposal> getDaoActiveOrMyUnconfirmedProposals() {
        return coreDaoService.getActiveOrMyUnconfirmedProposals();
    }

    public List<Proposal> getDaoMyProposals() {
        return coreDaoService.getMyProposals();
    }

    public List<Proposal> getDaoAllValidatedProposals() {
        return coreDaoService.getAllValidatedProposals();
    }

    public List<Proposal> getDaoProposalsForCycle(int cycleIndex) {
        return coreDaoService.getProposalsForCycle(cycleIndex);
    }

    public List<Ballot> getDaoBallots() {
        return coreDaoService.getBallots();
    }

    public List<MyVote> getDaoMyVotes() {
        return coreDaoService.getMyVotes();
    }

    public List<EvaluatedProposal> getDaoVoteResults(int cycleIndex) {
        return coreDaoService.getVoteResults(cycleIndex);
    }

    public List<BondedRole> getDaoBondedRoles() {
        return coreDaoService.getBondedRoles();
    }

    public long getDaoRequiredBond(BondedRoleType bondedRoleType) {
        return coreDaoService.getRequiredBond(bondedRoleType);
    }

    public String getDaoParamValue(String paramName) {
        return coreDaoService.getParamValue(paramName);
    }

    public void daoCreateCompensationProposal(String name, String link, long requestedBsqSats,
                                              String burningManReceiverAddress,
                                              Consumer<Proposal> resultHandler,
                                              ErrorMessageHandler errorMessageHandler) {
        coreDaoService.createCompensationProposal(name, link, requestedBsqSats, burningManReceiverAddress,
                resultHandler, errorMessageHandler);
    }

    public void daoCreateReimbursementProposal(String name, String link, long requestedBsqSats,
                                               Consumer<Proposal> resultHandler,
                                               ErrorMessageHandler errorMessageHandler) {
        coreDaoService.createReimbursementProposal(name, link, requestedBsqSats, resultHandler, errorMessageHandler);
    }

    public void daoCreateChangeParamProposal(String name, String link, String paramName, String paramValue,
                                             Consumer<Proposal> resultHandler,
                                             ErrorMessageHandler errorMessageHandler) {
        coreDaoService.createChangeParamProposal(name, link, paramName, paramValue, resultHandler, errorMessageHandler);
    }

    public void daoCreateBondedRoleProposal(String bondedRoleTypeName, String name, String link,
                                            Consumer<Proposal> resultHandler,
                                            ErrorMessageHandler errorMessageHandler) {
        coreDaoService.createBondedRoleProposal(bondedRoleTypeName, name, link, resultHandler, errorMessageHandler);
    }

    public void daoCreateConfiscateBondProposal(String name, String link, String lockupTxId,
                                                Consumer<Proposal> resultHandler,
                                                ErrorMessageHandler errorMessageHandler) {
        coreDaoService.createConfiscateBondProposal(name, link, lockupTxId, resultHandler, errorMessageHandler);
    }

    public void daoCreateGenericProposal(String name, String link,
                                         Consumer<Proposal> resultHandler,
                                         ErrorMessageHandler errorMessageHandler) {
        coreDaoService.createGenericProposal(name, link, resultHandler, errorMessageHandler);
    }

    public void daoCreateRemoveAssetProposal(String name, String link, String assetCode,
                                             Consumer<Proposal> resultHandler,
                                             ErrorMessageHandler errorMessageHandler) {
        coreDaoService.createRemoveAssetProposal(name, link, assetCode, resultHandler, errorMessageHandler);
    }

    public void daoSetVote(String proposalTxId, String vote) {
        coreDaoService.setVote(proposalTxId, vote);
    }

    public void daoPublishBlindVote(long stakeSats,
                                    Consumer<String> resultHandler,
                                    ErrorMessageHandler errorMessageHandler) {
        coreDaoService.publishBlindVote(stakeSats, resultHandler, errorMessageHandler);
    }

    public String daoGetRawTransactionHex(String txId) {
        return coreDaoService.getRawTransactionHex(txId);
    }
}
