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

package bisq.core.btc.wallet;

import bisq.core.btc.TxFeeEstimationService;
import bisq.core.btc.exceptions.TransactionVerificationException;
import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.model.AddressEntryList;
import bisq.core.btc.setup.WalletsSetup;
import bisq.core.provider.fee.FeeService;
import bisq.core.user.Preferences;

import bisq.common.persistence.PersistenceManager;

import org.bitcoinj.core.Address;
import org.bitcoinj.core.BlockChain;
import org.bitcoinj.core.Coin;
import org.bitcoinj.core.Context;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.InsufficientMoneyException;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.SegwitAddress;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionConfidence;
import org.bitcoinj.core.TransactionOutput;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.script.Script;
import org.bitcoinj.script.ScriptBuilder;
import org.bitcoinj.wallet.Wallet;
import org.bitcoinj.wallet.WalletTransaction;

import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The BTC wallet adds BTC inputs to the BSQ inputs of a prepared tx. It selects and signs no output which the caller
 * excludes. See docs/specifications/dao/btc-inputs-of-bsq-transactions.md.
 */
class BtcInputsOfBsqTxTest {
    private static final NetworkParameters PARAMS = MainNetParams.get();
    private static final Coin FEE_PER_VBYTE = Coin.valueOf(10);
    private static final Coin TRADE_TX_FEE = Coin.valueOf(5_000);
    private static final Coin RESERVED_FUNDS_FOR_OFFER = Coin.valueOf(200_000);
    private static final Coin EXCLUDED_VALUE = Coin.valueOf(5_000_000);
    private static final Coin OTHER_VALUE = Coin.valueOf(1_000_000);
    private static final byte[] OP_RETURN_DATA = new byte[22];

    enum Builder {
        SEND_BSQ,
        BURN_BSQ,
        BLIND_VOTE,
        TRADE_FEE_FROM_SAVINGS_WALLET,
        TRADE_FEE_FROM_FUNDING_ADDRESS
    }

    private Wallet wallet;
    private Address fundingAddress;
    private BtcWalletService btcWalletService;
    private TradeWalletService tradeWalletService;
    private FeeService feeService;
    // The BSQ wallet signs the BSQ input after the BTC wallet has added and signed the BTC inputs
    private Transaction bsqFundingTx;

    @BeforeEach
    void setUp() {
        // Wallet creation needs a context of PARAMS on the thread, and another test may leave a RegTest one
        Context.propagate(new Context(PARAMS));
        wallet = Wallet.createDeterministic(PARAMS, Script.ScriptType.P2WPKH);
        fundingAddress = wallet.freshReceiveAddress();
        WalletsSetup walletsSetup = mock(WalletsSetup.class);
        when(walletsSetup.getBtcWallet()).thenReturn(wallet);
        when(walletsSetup.getParams()).thenReturn(PARAMS);
        when(walletsSetup.getChain()).thenReturn(mock(BlockChain.class));
        when(walletsSetup.getAddressesByContext(AddressEntry.Context.AVAILABLE)).thenReturn(Set.of(fundingAddress));
        feeService = mock(FeeService.class);
        when(feeService.getTxFeePerVbyte()).thenReturn(FEE_PER_VBYTE);
        @SuppressWarnings("unchecked")
        PersistenceManager<AddressEntryList> persistenceManager = mock(PersistenceManager.class);
        btcWalletService = new BtcWalletService(walletsSetup, new AddressEntryList(persistenceManager),
                mock(Preferences.class), feeService);
        tradeWalletService = new TradeWalletService(walletsSetup, mock(Preferences.class));
        ArgumentCaptor<Runnable> setupCompletedHandlers = ArgumentCaptor.forClass(Runnable.class);
        verify(walletsSetup, times(2)).addSetupCompletedHandler(setupCompletedHandlers.capture());
        setupCompletedHandlers.getAllValues().forEach(Runnable::run);

        bsqFundingTx = tx(Coin.valueOf(50_000), SegwitAddress.fromKey(PARAMS, new ECKey()));
    }

    @ParameterizedTest
    @EnumSource(Builder.class)
    void selectsNoExcludedOutput(Builder builder) throws Exception {
        Transaction excluded = addToWallet(tx(EXCLUDED_VALUE, fundingAddress), 1_000);
        Transaction other = addToWallet(tx(OTHER_VALUE, fundingAddress), 6);
        // Without the exclusion the coin selection prefers the older and larger output
        assertTrue(spentWalletTxIds(complete(builder, output -> false)).contains(excluded.getTxId()));

        Transaction tx = complete(builder, output -> output.getParentTransaction() == excluded);

        assertEquals(Set.of(other.getTxId()), spentWalletTxIds(tx));
    }

    @ParameterizedTest
    @EnumSource(Builder.class)
    void explainsMissingFundsIfOnlyExcludedOutputsCouldPay(Builder builder) {
        Transaction excluded = addToWallet(tx(EXCLUDED_VALUE, fundingAddress), 1_000);

        InsufficientMoneyException exception = assertThrows(InsufficientMoneyException.class,
                () -> complete(builder, output -> output.getParentTransaction() == excluded));

        assertTrue(exception.getMessage().contains("uses only BTC of confirmed transactions"),
                exception.getMessage());
    }

    @Test
    void btcOnlyTransferFromTheBsqWalletCanPayItsFeeWithPendingBtc() throws Exception {
        Transaction prepared = new Transaction(PARAMS);
        prepared.addInput(bsqFundingTx.getOutput(0));
        prepared.addOutput(bsqFundingTx.getOutput(0).getValue(), wallet.freshReceiveAddress());

        InsufficientMoneyException shortage = assertThrows(InsufficientMoneyException.class,
                () -> btcWalletService.completePreparedSendBtcTx(prepared, null));
        assertTrue(shortage.missing.isPositive());
        assertFalse(shortage.getMessage().contains("confirmed"));

        Transaction pending = tx(OTHER_VALUE, fundingAddress);
        pending.getConfidence().setSource(TransactionConfidence.Source.SELF);
        pending.getConfidence().setConfidenceType(TransactionConfidence.ConfidenceType.PENDING);
        wallet.addWalletTransaction(new WalletTransaction(WalletTransaction.Pool.PENDING, pending));
        Transaction completed = btcWalletService.completePreparedSendBtcTx(prepared, null);
        assertEquals(Set.of(pending.getTxId()), spentWalletTxIds(completed));
    }

    @ParameterizedTest
    @EnumSource(Builder.class)
    void signsNoOutputWhichIsExcludedBeforeSigning(Builder builder) {
        addToWallet(tx(OTHER_VALUE, fundingAddress), 6);

        assertThrows(TransactionVerificationException.class,
                () -> complete(builder, output -> isAskedBeforeSigning()));
    }

    @Test
    void checkBeforeSigningSkipsTheBsqInputs() {
        Transaction other = addToWallet(tx(OTHER_VALUE, fundingAddress), 6);
        Transaction tx = new Transaction(PARAMS);
        tx.addInput(bsqFundingTx.getOutput(0));
        tx.addInput(other.getOutput(0));
        Predicate<TransactionOutput> isExcluded = output -> output.getParentTransaction() == bsqFundingTx;

        assertDoesNotThrow(() -> WalletService.checkNoExcludedBtcInput(tx, 1, isExcluded));
        assertThrows(TransactionVerificationException.class,
                () -> WalletService.checkNoExcludedBtcInput(tx, 0, isExcluded));
    }

    @Test
    void checkBeforeSigningRefusesBtcInputOfUnknownOutput() {
        Transaction tx = new Transaction(PARAMS);
        tx.addInput(bsqFundingTx.getOutput(0));
        tx.addInput(Sha256Hash.of(new ECKey().getPubKey()), 0, ScriptBuilder.createEmpty());

        assertThrows(TransactionVerificationException.class,
                () -> WalletService.checkNoExcludedBtcInput(tx, 1, output -> false));
    }

    @Test
    void tradeFeeEstimatesUseTheOutputsAvailableForTheFeeCurrency() {
        Transaction large = addToWallet(tx(EXCLUDED_VALUE, fundingAddress), 100);
        for (int i = 0; i < 5; i++) {
            addToWallet(tx(Coin.valueOf(60_000), fundingAddress), 6);
        }
        BsqWalletService bsqWallet = mock(BsqWalletService.class);
        TxFeeEstimationService estimator = new TxFeeEstimationService(feeService, btcWalletService, bsqWallet);
        Coin reserve = RESERVED_FUNDS_FOR_OFFER;
        Coin tradeFee = TRADE_TX_FEE;
        int makerBefore = estimator.getEstimatedFeeAndTxVsizeForMaker(reserve, tradeFee, false).second;
        int takerBefore = estimator.getEstimatedFeeAndTxVsizeForTaker(reserve, tradeFee, false).second;
        int btcBefore = estimator.getEstimatedFeeAndTxVsizeForMaker(reserve, tradeFee, true).second;

        when(bsqWallet.mayCarryBsq(large.getOutput(0))).thenReturn(true);

        assertTrue(estimator.getEstimatedFeeAndTxVsizeForMaker(reserve, tradeFee, false).second > makerBefore);
        assertTrue(estimator.getEstimatedFeeAndTxVsizeForTaker(reserve, tradeFee, false).second > takerBefore);
        assertEquals(btcBefore, estimator.getEstimatedFeeAndTxVsizeForMaker(reserve, tradeFee, true).second);
    }

    // The offer screens count these balances as the funds which a trade fee tx in BSQ can use
    @Test
    void fundingBalancesLeaveOutTheExcludedOutputs() {
        AddressEntry savingsEntry = btcWalletService.getFreshAddressEntry();
        Transaction excludedFunding = addToWallet(tx(EXCLUDED_VALUE, fundingAddress), 1);
        Transaction excludedSavings = addToWallet(tx(EXCLUDED_VALUE, savingsEntry.getAddress()), 1);
        addToWallet(tx(OTHER_VALUE, fundingAddress), 6);
        addToWallet(tx(OTHER_VALUE, savingsEntry.getAddress()), 6);
        Predicate<TransactionOutput> isExcluded = output -> output.getParentTransaction() == excludedFunding ||
                output.getParentTransaction() == excludedSavings;

        assertEquals(EXCLUDED_VALUE.add(OTHER_VALUE), btcWalletService.getBalanceForAddress(fundingAddress));
        assertEquals(OTHER_VALUE, btcWalletService.getBalanceForAddress(fundingAddress, isExcluded));
        assertEquals(EXCLUDED_VALUE.add(OTHER_VALUE), btcWalletService.getSavingWalletBalance());
        assertEquals(OTHER_VALUE, btcWalletService.getSavingWalletBalance(isExcluded));
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Helpers
    ///////////////////////////////////////////////////////////////////////////////////////////

    // Prepares the BSQ part as the BSQ wallet does and lets the BTC wallet add and sign the BTC inputs
    private Transaction complete(Builder builder, Predicate<TransactionOutput> isExcluded) throws Exception {
        Transaction preparedTx = new Transaction(PARAMS);
        preparedTx.addInput(bsqFundingTx.getOutput(0));
        Address bsqAddress = SegwitAddress.fromKey(PARAMS, new ECKey());
        switch (builder) {
            case SEND_BSQ:
                preparedTx.addOutput(Coin.valueOf(30_000), bsqAddress);
                preparedTx.addOutput(Coin.valueOf(20_000), bsqAddress);
                return btcWalletService.completePreparedSendBsqTx(preparedTx, FEE_PER_VBYTE, isExcluded);
            case BURN_BSQ:
                preparedTx.addOutput(Coin.valueOf(49_800), bsqAddress);
                return btcWalletService.completePreparedBurnBsqTx(preparedTx, OP_RETURN_DATA, isExcluded);
            case BLIND_VOTE:
                preparedTx.addOutput(Coin.valueOf(30_000), bsqAddress);
                preparedTx.addOutput(Coin.valueOf(19_800), bsqAddress);
                return btcWalletService.completePreparedBlindVoteTx(preparedTx, OP_RETURN_DATA, isExcluded);
            case TRADE_FEE_FROM_SAVINGS_WALLET:
            case TRADE_FEE_FROM_FUNDING_ADDRESS:
                preparedTx.addOutput(Coin.valueOf(30_000), bsqAddress);
                return tradeWalletService.completeBsqTradingFeeTx(preparedTx,
                        fundingAddress,
                        wallet.freshReceiveAddress(),
                        wallet.freshReceiveAddress(),
                        RESERVED_FUNDS_FOR_OFFER,
                        builder == Builder.TRADE_FEE_FROM_SAVINGS_WALLET,
                        TRADE_TX_FEE,
                        isExcluded);
            default:
                throw new IllegalArgumentException("Unknown builder " + builder);
        }
    }

    // The txs of the wallet which the BTC inputs spend. Input 0 is the BSQ input.
    private static Set<Sha256Hash> spentWalletTxIds(Transaction tx) {
        return tx.getInputs().stream()
                .skip(1)
                .map(input -> input.getOutpoint().getHash())
                .collect(Collectors.toSet());
    }

    // Accepts every output in the coin selection and excludes every output in the check before signing, so that only
    // that check can refuse the tx
    private static boolean isAskedBeforeSigning() {
        return StackWalker.getInstance().walk(frames ->
                frames.anyMatch(frame -> frame.getMethodName().equals("checkNoExcludedBtcInput")));
    }

    // The confidence is looked up by the tx id, so we set it only after the tx is complete
    private Transaction addToWallet(Transaction tx, int depthInBlocks) {
        tx.getConfidence().setAppearedAtChainHeight(100);
        tx.getConfidence().setDepthInBlocks(depthInBlocks);
        wallet.addWalletTransaction(new WalletTransaction(WalletTransaction.Pool.UNSPENT, tx));
        return tx;
    }

    private static Transaction tx(Coin value, Address address) {
        Transaction tx = new Transaction(PARAMS);
        tx.addInput(Sha256Hash.of(new ECKey().getPubKey()), 0, ScriptBuilder.createEmpty());
        tx.addOutput(value, address);
        return tx;
    }
}
