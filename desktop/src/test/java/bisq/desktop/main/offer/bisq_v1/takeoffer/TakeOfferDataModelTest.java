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

package bisq.desktop.main.offer.bisq_v1.takeoffer;

import bisq.desktop.Navigation;
import bisq.desktop.main.offer.offerbook.OfferBook;

import bisq.core.account.witness.AccountAgeWitnessService;
import bisq.core.btc.TxFeeEstimationService;
import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferUtil;
import bisq.core.payment.PaymentAccount;
import bisq.core.provider.fee.FeeService;
import bisq.core.provider.mempool.MempoolService;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.trade.TradeManager;
import bisq.core.user.Preferences;
import bisq.core.user.User;

import bisq.network.p2p.P2PService;

import bisq.common.handlers.ErrorMessageHandler;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.TransactionOutput;

import javafx.collections.FXCollections;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static bisq.desktop.maker.OfferMaker.btcUsdOffer;
import static com.natpryce.makeiteasy.MakeItEasy.make;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TakeOfferDataModelTest {
    private TradeManager tradeManager;
    private FilterPolicyService filterPolicyService;
    private ErrorMessageHandler refusalHandler;
    private Offer offer;
    private OfferUtil offerUtil;
    private BsqWalletService bsqWalletService;
    private TakeOfferDataModel dataModel;

    @BeforeEach
    void setUp() {
        Res.setup();
        tradeManager = mock(TradeManager.class);
        filterPolicyService = mock(FilterPolicyService.class);
        refusalHandler = mock(ErrorMessageHandler.class);
        offer = make(btcUsdOffer);

        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        when(btcWalletService.getOrCreateAddressEntry(anyString(), any())).thenReturn(mock(AddressEntry.class));
        FeeService feeService = mock(FeeService.class);
        when(feeService.getTxFeePerVbyte()).thenReturn(Coin.valueOf(10));
        AccountAgeWitnessService accountAgeWitnessService = mock(AccountAgeWitnessService.class);
        when(accountAgeWitnessService.getMyTradeLimit(any(), any(), any())).thenReturn(offer.getAmount().value);
        PaymentAccount paymentAccount = mock(PaymentAccount.class);
        when(paymentAccount.getId()).thenReturn("paymentAccountId");
        offerUtil = mock(OfferUtil.class);
        bsqWalletService = mock(BsqWalletService.class);

        dataModel = spy(new TakeOfferDataModel(tradeManager,
                mock(OfferBook.class),
                offerUtil,
                btcWalletService,
                bsqWalletService,
                mock(User.class),
                feeService,
                mock(MempoolService.class),
                filterPolicyService,
                mock(Preferences.class),
                mock(TxFeeEstimationService.class),
                mock(PriceFeedService.class),
                accountAgeWitnessService,
                mock(Navigation.class),
                mock(P2PService.class)));
        doReturn(FXCollections.observableArrayList(paymentAccount)).when(dataModel).getPossiblePaymentAccounts();
        dataModel.initWithData(offer);
    }

    // The checks before the request end the take offer attempt like the other refusals before a trade exists
    @ParameterizedTest
    @ValueSource(strings = {
            "offerbook.warning.bannedCurrency",
            "offerbook.warning.bannedPaymentMethod",
            "offerbook.warning.offerBanned",
            "offerbook.warning.traderBanned",
            "popup.warning.tradingStopped",
            "offerbook.warning.requireUpdateToNewVersion",
            "offerbook.warning.newTradesPaused",
            "offerbook.warning.offerWasAlreadyUsedInTrade"
    })
    void refusalBeforeTheRequestGoesToTheHandlerAndNotToTheTradeManager(String refusalKey) {
        switch (refusalKey) {
            case "offerbook.warning.bannedCurrency" ->
                    when(filterPolicyService.isCurrencyBanned(offer.getCurrencyCode())).thenReturn(true);
            case "offerbook.warning.bannedPaymentMethod" ->
                    when(filterPolicyService.isPaymentMethodBanned(offer.getPaymentMethod())).thenReturn(true);
            case "offerbook.warning.offerBanned" ->
                    when(filterPolicyService.isOfferIdBanned(offer.getId())).thenReturn(true);
            case "offerbook.warning.traderBanned" ->
                    when(filterPolicyService.isNodeAddressBanned(offer.getMakerNodeAddress())).thenReturn(true);
            case "popup.warning.tradingStopped" -> {
                when(filterPolicyService.isTradingDisabled()).thenReturn(true);
                when(filterPolicyService.isTradingDisabledOnAllVersions()).thenReturn(true);
            }
            case "offerbook.warning.requireUpdateToNewVersion" ->
                    when(filterPolicyService.isTradingDisabled()).thenReturn(true);
            case "offerbook.warning.newTradesPaused" ->
                    when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);
            default -> when(tradeManager.wasOfferAlreadyUsedInTrade(offer.getId())).thenReturn(true);
        }

        dataModel.onTakeOffer(trade -> {
        }, refusalHandler);

        verify(refusalHandler).handleErrorMessage(Res.get(refusalKey));
        verify(tradeManager, never()).onTakeOffer(any(), any(), any(), anyBoolean(), anyLong(), any(), any(), any(),
                anyBoolean(), anyBoolean(), any(), any());
    }

    // With the trade fee in BSQ the BSQ wallet has to be able to pay it. The API applies the same rule.
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theTakerFeeIsValidUnlessBsqIsMissingForIt(boolean isBsqMissing) {
        when(offerUtil.isBsqMissingForTakerFee(offer.getAmount())).thenReturn(isBsqMissing);

        assertEquals(!isBsqMissing, dataModel.isTakerFeeValid());
    }

    // The desktop and the API calculate the mining fees which a taker funds by one rule, see
    // OfferUtil.getTakersTotalTxFee. The mining fee of each of the three transactions is 2120 satoshi here.
    @ParameterizedTest
    @CsvSource({
            "1000, 5360",
            "5000, 4240"
    })
    void aTradeFeeInBsqIsCreditedUpToTheMiningFeeOfTheFeeTransaction(long tradeFeeInBsq, long totalMiningFee) {
        doReturn(Coin.valueOf(tradeFeeInBsq)).when(dataModel).getTakerFee();

        assertEquals(Coin.valueOf(totalMiningFee), dataModel.getTotalTxFee());
    }

    // A refusal that the offer state reports, such as an offline maker, is shown through the offer state alone
    @Test
    void tradeManagerRefusalGoesToTheHandlerUnlessTheOfferStateReportsIt() {
        offer.setState(Offer.State.AVAILABLE);
        dataModel.onTakeOffer(trade -> {
        }, refusalHandler);
        ArgumentCaptor<ErrorMessageHandler> tradeManagerHandler = ArgumentCaptor.forClass(ErrorMessageHandler.class);
        // The fee the desktop states before the funding screen: 10 sat/vbyte * (192 + 233) / 2
        verify(tradeManager).onTakeOffer(eq(offer.getAmount()), eq(Coin.valueOf(2_120)), any(), anyBoolean(),
                anyLong(), any(), eq(offer), eq("paymentAccountId"), anyBoolean(), eq(false), any(),
                tradeManagerHandler.capture());

        offer.setState(Offer.State.MAKER_OFFLINE);
        tradeManagerHandler.getValue().handleErrorMessage("reported by the offer state");
        verify(refusalHandler, never()).handleErrorMessage(anyString());

        offer.setState(Offer.State.AVAILABLE);
        tradeManagerHandler.getValue().handleErrorMessage("refused");
        verify(refusalHandler).handleErrorMessage("refused");
    }

    // The taker fee tx funds the trade, so with a taker fee in BSQ the funded state counts the outputs which it may
    // spend, see docs/specifications/dao/btc-inputs-of-bsq-transactions.md
    @Test
    void fundingLeavesOutOutputsWhichMayCarryBsqOnlyForATakerFeeInBsq() {
        TransactionOutput output = mock(TransactionOutput.class);
        when(bsqWalletService.mayCarryBsq(output)).thenReturn(true);

        when(offerUtil.isCurrencyForTakerFeeBtc(any())).thenReturn(false);
        assertTrue(dataModel.getOutputsExcludedFromFunding().test(output));

        when(offerUtil.isCurrencyForTakerFeeBtc(any())).thenReturn(true);
        assertFalse(dataModel.getOutputsExcludedFromFunding().test(output));
    }

    // The DAO state can make BTC usable for the taker fee tx without any change of the BTC wallet
    @Test
    void fundedStateFollowsTheBalanceUpdatesOfTheBsqWallet() {
        doReturn(false).when(dataModel).canTakeOffer();
        dataModel.activate();
        verify(bsqWalletService).addBsqBalanceListener(dataModel);
        assertFalse(dataModel.getIsBtcWalletFunded().get());

        when(offerUtil.isBalanceSufficient(any(), any())).thenReturn(true);
        dataModel.onUpdateBalances(null, null, null, null, null, null, null);
        assertTrue(dataModel.getIsBtcWalletFunded().get());

        dataModel.deactivate();
        verify(bsqWalletService).removeBsqBalanceListener(dataModel);
    }
}
