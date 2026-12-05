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
package bisq.core.offer.bisq_v1;

import bisq.core.account.witness.AccountAgeWitnessService;
import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.monetary.Price;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferDirection;
import bisq.core.offer.OfferUtil;
import bisq.core.payment.PaymentAccount;
import bisq.core.payment.TradeLimits;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.provider.fee.FeeService;
import bisq.core.provider.price.PriceFeedService;

import org.bitcoinj.core.Address;
import org.bitcoinj.core.Coin;
import org.bitcoinj.core.TransactionOutput;

import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static bisq.core.btc.model.AddressEntry.Context.OFFER_FUNDING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

// The model of an API take uses the amount which the taker asked for, or refuses the take. It reserves no address of
// the wallet. See docs/specifications/offer/take-offer-preconditions.md.
class TakeOfferModelTest {
    private static final String OFFER_ID = "offerId";
    private static final long OFFER_MIN_AMOUNT = 100_000;
    private static final long OFFER_AMOUNT = 1_000_000;
    // The dust limit is 546 satoshi
    private static final long DUST = 545;
    private static final boolean PAY_FEE_IN_BTC = true;

    private AccountAgeWitnessService accountAgeWitnessService;
    private BtcWalletService btcWalletService;
    private BsqWalletService bsqWalletService;
    private OfferUtil offerUtil;
    private PaymentAccount paymentAccount;
    private TakeOfferModel model;

    @BeforeEach
    void setUp() {
        accountAgeWitnessService = mock(AccountAgeWitnessService.class);
        btcWalletService = mock(BtcWalletService.class);
        bsqWalletService = mock(BsqWalletService.class);
        FeeService feeService = mock(FeeService.class);
        offerUtil = mock(OfferUtil.class);
        paymentAccount = mock(PaymentAccount.class);
        when(paymentAccount.getId()).thenReturn("accountId");
        when(feeService.getTxFeePerVbyte()).thenReturn(Coin.valueOf(10));
        when(offerUtil.getTxFeeByVsize(any(), anyInt())).thenReturn(Coin.valueOf(1920));
        when(offerUtil.getTakerFee(anyBoolean(), any())).thenReturn(Coin.valueOf(5000));
        when(offerUtil.getBalanceShortage(any(), any())).thenReturn(Coin.ZERO);
        when(offerUtil.isBalanceSufficient(any(), any())).thenReturn(true);
        when(btcWalletService.getAddressEntry(OFFER_ID, OFFER_FUNDING)).thenReturn(Optional.empty());
        when(btcWalletService.getSavingWalletBalance(any())).thenReturn(Coin.COIN);
        model = new TakeOfferModel(accountAgeWitnessService,
                btcWalletService,
                bsqWalletService,
                feeService,
                offerUtil,
                mock(PriceFeedService.class));
    }

    @Test
    void theFullAmountOfTheOfferIsUsedAtTheTradeLimitOfTheAccount() {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT);

        model.initModel(offer, paymentAccount, OFFER_AMOUNT, true, PAY_FEE_IN_BTC);

        assertEquals(Coin.valueOf(OFFER_AMOUNT), model.getAmount());
        assertTrue(model.isBtcWalletFunded());
    }

    // The trade protocol reserves the addresses when the trade starts. A take which is refused for its funds, or
    // later, leaves no reserved address behind.
    @Test
    void theModelOnlyReadsTheWallet() {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT);
        when(offerUtil.isBalanceSufficient(any(), any())).thenReturn(false);

        model.initModel(offer, paymentAccount, OFFER_AMOUNT, true, PAY_FEE_IN_BTC);

        assertFalse(model.isBtcWalletFunded());
        assertEquals(Coin.COIN, model.getTotalAvailableBalance());
        verify(btcWalletService).getSavingWalletBalance(any());
        verifyNoMoreInteractions(btcWalletService);
    }

    // An API take pays from the savings wallet. Its fee transaction spends from the available addresses only. The
    // wallet can hold an address which is reserved for the offer, from an earlier use of the offer ID. The funds
    // of that address cannot pay for the take, so they do not count. The taker pays 150000 satoshi of security
    // deposit, 3 * 1920 satoshi of mining fees and 5000 satoshi of trade fee here.
    @ParameterizedTest
    @CsvSource({
            "160759, false, 1",
            "160760, true, 0"
    })
    void onlyTheFundsWhichTheFeeTransactionCanSpendAreCounted(long savingWalletBalance,
                                                              boolean isFunded,
                                                              long missing) {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT);
        when(btcWalletService.getSavingWalletBalance(any())).thenReturn(Coin.valueOf(savingWalletBalance));
        stubAddressOfTheOfferWithBalance(Coin.COIN);
        when(offerUtil.isBalanceSufficient(any(), any())).thenCallRealMethod();
        when(offerUtil.getBalanceShortage(any(), any())).thenCallRealMethod();

        model.initModel(offer, paymentAccount, OFFER_AMOUNT, true, PAY_FEE_IN_BTC);

        assertEquals(Coin.valueOf(160_760), model.getTotalToPayAsCoin());
        assertEquals(Coin.valueOf(savingWalletBalance), model.getTotalAvailableBalance());
        assertEquals(isFunded, model.isBtcWalletFunded());
        assertEquals(Coin.valueOf(missing), model.getMissingCoin());
    }

    // The fee transaction of a take with the trade fee in BSQ does not spend an output which may carry BSQ, see
    // docs/specifications/dao/btc-inputs-of-bsq-transactions.md. Such an output does not count for the funds of the
    // take. The wallet holds two outputs of 100000 satoshi here, and one of them may carry BSQ. The taker pays
    // 150000 satoshi of security deposit and the mining fees, and with the trade fee in BTC 5000 satoshi of fee.
    @ParameterizedTest
    @CsvSource({
            "true, 200000, true, 0",
            "false, 100000, false, 53840"
    })
    void withTheTradeFeeInBsqAnOutputWhichMayCarryBsqDoesNotCount(boolean payFeeInBtc,
                                                                 long availableBalance,
                                                                 boolean isFunded,
                                                                 long missing) {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT);
        TransactionOutput outputWhichMayCarryBsq = output(100_000);
        TransactionOutput outputWithoutBsq = output(100_000);
        when(bsqWalletService.mayCarryBsq(outputWhichMayCarryBsq)).thenReturn(true);
        when(btcWalletService.getSavingWalletBalance(any())).thenAnswer(invocation ->
                balanceOf(invocation.getArgument(0), outputWhichMayCarryBsq, outputWithoutBsq));
        when(offerUtil.isBalanceSufficient(any(), any())).thenCallRealMethod();
        when(offerUtil.getBalanceShortage(any(), any())).thenCallRealMethod();

        model.initModel(offer, paymentAccount, OFFER_AMOUNT, true, payFeeInBtc);

        assertEquals(Coin.valueOf(availableBalance), model.getTotalAvailableBalance());
        assertEquals(isFunded, model.isBtcWalletFunded());
        assertEquals(Coin.valueOf(missing), model.getMissingCoin());
    }

    // The API does not use this mode. A take which is not paid from the savings wallet is paid from the address of
    // the offer alone.
    @Test
    void withoutTheSavingsWalletTheFundsOfTheAddressOfTheOfferAreCounted() {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT);
        stubAddressOfTheOfferWithBalance(Coin.valueOf(7));

        model.initModel(offer, paymentAccount, OFFER_AMOUNT, false, PAY_FEE_IN_BTC);

        assertEquals(Coin.valueOf(7), model.getBalance());
        verify(btcWalletService, never()).getSavingWalletBalance(any());
    }

    // The address of the offer counts the same outputs as the savings wallet: the two outputs of 100000 satoshi of
    // the test above, one of which may carry BSQ
    @ParameterizedTest
    @CsvSource({
            "true, 200000",
            "false, 100000"
    })
    void withoutTheSavingsWalletAnOutputWhichMayCarryBsqDoesNotCountForATradeFeeInBsq(boolean payFeeInBtc,
                                                                                    long balance) {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT);
        TransactionOutput outputWhichMayCarryBsq = output(100_000);
        TransactionOutput outputWithoutBsq = output(100_000);
        when(bsqWalletService.mayCarryBsq(outputWhichMayCarryBsq)).thenReturn(true);
        Address address = stubAddressOfTheOfferWithBalance(Coin.ZERO);
        when(btcWalletService.getBalanceForAddress(eq(address), any())).thenAnswer(invocation ->
                balanceOf(invocation.getArgument(1), outputWhichMayCarryBsq, outputWithoutBsq));

        model.initModel(offer, paymentAccount, OFFER_AMOUNT, false, payFeeInBtc);

        assertEquals(Coin.valueOf(balance), model.getBalance());
    }

    // The mining fee of each of the three transactions of a trade is 1920 satoshi here. The taker of a sell offer
    // funds the security deposit of 150000 satoshi and the mining fees. A trade fee in BSQ is not paid in BTC. It is
    // credited up to the mining fee of the fee transaction, by the rule which the desktop uses as well
    // (OfferUtil.getTakersTotalTxFee), so that the API and the desktop require the same funds for a take.
    @ParameterizedTest
    @CsvSource({
            "1000, 4760",
            "5000, 3840"
    })
    void aTradeFeeInBsqIsCreditedUpToTheMiningFeeOfTheFeeTransaction(long tradeFeeInBsq, long totalMiningFee) {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT);
        when(offerUtil.getTakerFee(anyBoolean(), any())).thenReturn(Coin.valueOf(tradeFeeInBsq));

        model.initModel(offer, paymentAccount, OFFER_AMOUNT, true, false);

        assertEquals(Coin.valueOf(totalMiningFee), model.getTotalTxFee());
        assertEquals(Coin.valueOf(150_000 + totalMiningFee), model.getTotalToPayAsCoin());
        verify(offerUtil).isBalanceSufficient(eq(Coin.valueOf(150_000 + totalMiningFee)), any());
    }

    @Test
    void aTradeFeeInBtcIsPaidOnTopOfTheMiningFees() {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT);

        model.initModel(offer, paymentAccount, OFFER_AMOUNT, true, PAY_FEE_IN_BTC);

        assertEquals(Coin.valueOf(3 * 1920), model.getTotalTxFee());
        assertEquals(Coin.valueOf(150_000 + 3 * 1920 + 5000), model.getTotalToPayAsCoin());
    }

    @Test
    void aPartOfTheOfferAmountIsUsedAsAskedFor() {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT);

        model.initModel(offer, paymentAccount, 250_000, true, PAY_FEE_IN_BTC);

        assertEquals(Coin.valueOf(250_000), model.getAmount());
    }

    // The model had reduced such an amount to the trade limit, while the trade was created with the amount asked for
    @Test
    void anAmountAboveTheTradeLimitOfTheAccountIsRefused() {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT - 1);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> model.initModel(offer, paymentAccount, OFFER_AMOUNT, true, PAY_FEE_IN_BTC));

        assertEquals("intended trade amount 0.01 is above the trade limit of 0.00999999 of payment account " +
                "with id 'accountId'", exception.getMessage());
        assertNull(model.getAmount());
        verifyNoInteractions(btcWalletService);
    }

    @Test
    void anAmountOutsideOfTheRangeOfTheOfferIsRefused() {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(Coin.COIN.value);

        assertThrows(IllegalArgumentException.class,
                () -> model.initModel(offer, paymentAccount, OFFER_MIN_AMOUNT - 1, true, PAY_FEE_IN_BTC));
        assertThrows(IllegalArgumentException.class,
                () -> model.initModel(offer, paymentAccount, OFFER_AMOUNT + 1, true, PAY_FEE_IN_BTC));
        assertThrows(IllegalArgumentException.class,
                () -> model.initModel(offer, paymentAccount, 0, true, PAY_FEE_IN_BTC));

        verifyNoInteractions(btcWalletService);
    }

    // The maker drops a take offer request with such an amount without a reply, see
    // docs/specifications/trade/deposit-maker-change.md
    @Test
    void anAmountWhichLeavesADustRemainderOfTheOfferIsRefused() {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> model.initModel(offer, paymentAccount, OFFER_AMOUNT - DUST, true, PAY_FEE_IN_BTC));

        assertTrue(exception.getMessage().startsWith("Trade amount must not leave a dust amount of the offer"),
                exception.getMessage());
        verifyNoInteractions(btcWalletService);
    }

    @Test
    void anAmountWhichLeavesTheDustLimitOfTheOfferIsUsed() {
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, OFFER_AMOUNT);
        setTradeLimit(OFFER_AMOUNT);

        model.initModel(offer, paymentAccount, OFFER_AMOUNT - DUST - 1, true, PAY_FEE_IN_BTC);

        assertEquals(Coin.valueOf(OFFER_AMOUNT - DUST - 1), model.getAmount());
    }

    // An offer of an early version can have an amount above the maximum trade amount
    @Test
    void anAmountAboveTheMaximumTradeAmountIsRefused() {
        long aboveMax = TradeLimits.MAX_TRADE_AMOUNT.value + 1;
        Offer offer = fiatOffer(OFFER_MIN_AMOUNT, aboveMax);
        setTradeLimit(aboveMax);

        assertThrows(IllegalArgumentException.class,
                () -> model.initModel(offer, paymentAccount, aboveMax, true, PAY_FEE_IN_BTC));

        verifyNoInteractions(btcWalletService);
    }

    // An altcoin volume below half of the smallest unit rounds to zero, so that nothing would be paid for the BTC
    @Test
    void anAmountWithAVolumeOfZeroIsRefused() {
        Offer offer = offer(OFFER_MIN_AMOUNT, OFFER_AMOUNT, "XMR", PaymentMethod.BLOCK_CHAINS_ID);
        // 10 million BTC for one XMR: 0.001 BTC buy a hundredth of the smallest XMR unit of a trade
        when(offer.getPrice()).thenReturn(Price.valueOf("XMR", 1_000_000_000_000_000L));
        setTradeLimit(OFFER_AMOUNT);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> model.initModel(offer, paymentAccount, OFFER_MIN_AMOUNT, true, PAY_FEE_IN_BTC));

        assertTrue(exception.getMessage().startsWith("Trade volume must not be zero"), exception.getMessage());
        verifyNoInteractions(btcWalletService);
    }

    private Address stubAddressOfTheOfferWithBalance(Coin balance) {
        Address address = mock(Address.class);
        AddressEntry addressEntry = mock(AddressEntry.class);
        when(addressEntry.getAddress()).thenReturn(address);
        when(btcWalletService.getAddressEntry(OFFER_ID, OFFER_FUNDING)).thenReturn(Optional.of(addressEntry));
        when(btcWalletService.getBalanceForAddress(eq(address), any())).thenReturn(balance);
        return address;
    }

    private static Coin balanceOf(Predicate<TransactionOutput> isExcluded, TransactionOutput... outputs) {
        return Coin.valueOf(Stream.of(outputs)
                .filter(isExcluded.negate())
                .mapToLong(output -> output.getValue().value)
                .sum());
    }

    private static TransactionOutput output(long value) {
        TransactionOutput output = mock(TransactionOutput.class);
        when(output.getValue()).thenReturn(Coin.valueOf(value));
        return output;
    }

    private void setTradeLimit(long tradeLimit) {
        when(accountAgeWitnessService.getMyTradeLimit(any(), any(), any())).thenReturn(tradeLimit);
    }

    private static Offer fiatOffer(long minAmount, long amount) {
        Offer offer = offer(minAmount, amount, "EUR", PaymentMethod.SEPA_ID);
        when(offer.isFiatOffer()).thenReturn(true);
        when(offer.getPrice()).thenReturn(Price.valueOf("EUR", 500_000_000));
        return offer;
    }

    private static Offer offer(long minAmount, long amount, String currencyCode, String paymentMethodId) {
        Offer offer = mock(Offer.class);
        when(offer.getId()).thenReturn(OFFER_ID);
        when(offer.getMinAmount()).thenReturn(Coin.valueOf(minAmount));
        when(offer.getAmount()).thenReturn(Coin.valueOf(amount));
        when(offer.getCurrencyCode()).thenReturn(currencyCode);
        when(offer.getPaymentMethod()).thenReturn(PaymentMethod.getPaymentMethod(paymentMethodId));
        when(offer.getDirection()).thenReturn(OfferDirection.SELL);
        when(offer.getMirroredDirection()).thenReturn(OfferDirection.BUY);
        when(offer.getBuyerSecurityDeposit()).thenReturn(Coin.valueOf(150_000));
        when(offer.getSellerSecurityDeposit()).thenReturn(Coin.valueOf(150_000));
        return offer;
    }
}
