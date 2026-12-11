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

import bisq.core.btc.exceptions.InsufficientBsqException;
import bisq.core.btc.setup.WalletsSetup;
import bisq.core.dao.DaoKillSwitch;
import bisq.core.dao.monitoring.DaoStateMonitoringService;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.TxOutputKey;
import bisq.core.dao.state.unconfirmed.UnconfirmedBsqChangeOutputListService;
import bisq.core.offer.OfferUtil;
import bisq.core.provider.fee.FeeService;
import bisq.core.user.Preferences;
import bisq.core.util.coin.BsqFormatter;

import org.bitcoinj.core.Address;
import org.bitcoinj.core.Coin;
import org.bitcoinj.core.Context;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.InsufficientMoneyException;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionInput;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.script.Script;
import org.bitcoinj.script.ScriptBuilder;
import org.bitcoinj.wallet.Wallet;
import org.bitcoinj.wallet.WalletTransaction;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// A node which pays the trade fee in BSQ requires the BTC for the trade with a credit for the burned BSQ, see rule 4
// of "Offer and wallet" in docs/specifications/offer/take-offer-preconditions.md. The trade fee tx which it then
// builds has to be payable with these BTC, see docs/specifications/trade/bsq-trade-fee-tx.md. The wallets, the
// selection of the BSQ and the builders of the tx are the real ones.
class BsqTradeFeeTxFundingTest {
    private static final NetworkParameters PARAMS = MainNetParams.get();
    private static final Coin SECURITY_DEPOSIT = Coin.valueOf(60_000);
    private static final Coin TX_FEE = Coin.valueOf(2_700);

    private Wallet btcWallet;
    private Wallet bsqWallet;
    private BsqWalletService bsqWalletService;
    private TradeWalletService tradeWalletService;
    private Address fundingAddress;
    private Address reservedForTradeAddress;

    @BeforeEach
    void setUp() {
        // Wallet creation needs a context of PARAMS on the thread, and another test may leave a RegTest one
        Context.propagate(new Context(PARAMS));
        btcWallet = Wallet.createDeterministic(PARAMS, Script.ScriptType.P2WPKH);
        bsqWallet = Wallet.createDeterministic(PARAMS, Script.ScriptType.P2WPKH);
        Preferences preferences = mock(Preferences.class);
        when(preferences.getIgnoreDustThreshold()).thenReturn(600);

        WalletsSetup walletsSetup = mock(WalletsSetup.class);
        when(walletsSetup.getBtcWallet()).thenReturn(btcWallet);
        tradeWalletService = new TradeWalletService(walletsSetup, preferences);
        ArgumentCaptor<Runnable> setupCompletedHandler = ArgumentCaptor.forClass(Runnable.class);
        verify(walletsSetup).addSetupCompletedHandler(setupCompletedHandler.capture());
        setupCompletedHandler.getValue().run();

        // Each output of the BSQ wallet is an unspent BSQ output of the DAO state
        DaoStateService daoStateService = mock(DaoStateService.class);
        when(daoStateService.isTxOutputSpendable(any(TxOutputKey.class))).thenReturn(true);
        DaoStateMonitoringService daoStateMonitoringService = mock(DaoStateMonitoringService.class);
        UnconfirmedBsqChangeOutputListService unconfirmedBsqChangeOutputListService =
                mock(UnconfirmedBsqChangeOutputListService.class);
        BsqCoinSelector bsqCoinSelector = new BsqCoinSelector(daoStateService, daoStateMonitoringService,
                unconfirmedBsqChangeOutputListService);
        WalletsSetup bsqWalletsSetup = mock(WalletsSetup.class);
        when(bsqWalletsSetup.getParams()).thenReturn(PARAMS);
        bsqWalletService = new BsqWalletService(bsqWalletsSetup, bsqCoinSelector,
                mock(NonBsqCoinSelector.class), daoStateService, daoStateMonitoringService,
                unconfirmedBsqChangeOutputListService, preferences, mock(FeeService.class),
                mock(DaoKillSwitch.class), mock(BsqFormatter.class));
        bsqWalletService.wallet = bsqWallet;

        fundingAddress = btcWallet.freshReceiveAddress();
        reservedForTradeAddress = btcWallet.freshReceiveAddress();
    }

    // The BSQ wallet holds an output of exactly the fee, with the most coin age so that the coin selection takes it
    // first, and another output. Or it holds one output which is larger than the fee. In both cases the fee tx has a
    // BSQ change output, and the BTC which the node requires pay for the fee tx. A trade fee above the mining fee of
    // the fee tx is credited up to that mining fee only.
    @ParameterizedTest
    @CsvSource({"1000, true", "2700, true", "5000, true", "1000, false", "2700, false", "5000, false"})
    void theBtcWhichTheNodeRequiresPayForTheFeeTx(long fee, boolean hasBsqOutputOfTheFee) throws Exception {
        Coin tradeFee = Coin.valueOf(fee);
        addBsqOutputs(tradeFee, hasBsqOutputOfTheFee);
        addBtc(requiredBtc(tradeFee));

        Transaction feeTx = createFeeTx(tradeFee);

        assertTrue(feeTx.getOutput(0).isMine(bsqWallet));
        assertEquals(tradeFee, bsqInputValue(feeTx).subtract(feeTx.getOutput(0).getValue()));
        assertEquals(reservedFunds(), feeTx.getOutput(1).getValue());
        assertEquals(reservedForTradeAddress, feeTx.getOutput(1).getScriptPubKey().getToAddress(PARAMS));
    }

    // Up to the mining fee of the fee tx the whole trade fee is credited, so the node requires no more BTC than the
    // fee tx needs
    @ParameterizedTest
    @CsvSource({"1000, true", "2700, true", "1000, false", "2700, false"})
    void aFeeTxIsNotPayableWithOneSatoshiLessThanTheNodeRequires(long fee, boolean hasBsqOutputOfTheFee) {
        Coin tradeFee = Coin.valueOf(fee);
        addBsqOutputs(tradeFee, hasBsqOutputOfTheFee);
        addBtc(requiredBtc(tradeFee).subtract(Coin.SATOSHI));

        InsufficientMoneyException exception = assertThrows(InsufficientMoneyException.class,
                () -> createFeeTx(tradeFee));

        assertEquals(Coin.SATOSHI, exception.missing);
    }

    // A node pays the trade fee in BSQ only if the available BSQ exceed the fee by at least the smallest amount which
    // a BSQ output can hold, see rule 6 of docs/specifications/trade/bsq-trade-fee-tx.md
    @ParameterizedTest
    @CsvSource({"0, false", "545, false", "546, true"})
    void aFeeTxNeedsBsqForTheFeeAndForTheChangeOutput(long bsqAboveTheFee, boolean isBuilt) {
        Coin tradeFee = Coin.valueOf(1_000);
        addBsq(tradeFee.add(Coin.valueOf(bsqAboveTheFee)), 1);

        if (isBuilt) {
            Transaction preparedBsqTx = assertDoesNotThrowInsufficientBsq(tradeFee);
            assertEquals(1, preparedBsqTx.getOutputs().size());
            assertEquals(Coin.valueOf(bsqAboveTheFee), preparedBsqTx.getOutput(0).getValue());
        } else {
            assertThrows(IllegalArgumentException.class, () -> bsqWalletService.getPreparedTradeFeeTx(tradeFee));
        }
    }

    // The deposit tx spends the reserved funds from output 1 of the fee tx
    @Test
    void aFeeTxIsNotCompletedWithoutABsqChangeOutput() {
        Transaction bsqTx = addBsq(Coin.valueOf(1_000), 1);
        Transaction preparedBsqTx = new Transaction(PARAMS);
        preparedBsqTx.addInput(bsqTx.getOutput(0));
        addBtc(requiredBtc(Coin.valueOf(1_000)).multiply(2));

        assertThrows(IllegalArgumentException.class, () -> tradeWalletService.completeBsqTradingFeeTx(preparedBsqTx,
                fundingAddress,
                reservedForTradeAddress,
                btcWallet.freshReceiveAddress(),
                reservedFunds(),
                false,
                TX_FEE,
                output -> false));
    }

    private Transaction createFeeTx(Coin tradeFee) throws Exception {
        Transaction preparedBsqTx = bsqWalletService.getPreparedTradeFeeTx(tradeFee);
        return tradeWalletService.completeBsqTradingFeeTx(preparedBsqTx,
                fundingAddress,
                reservedForTradeAddress,
                btcWallet.freshReceiveAddress(),
                reservedFunds(),
                false,
                TX_FEE,
                output -> false);
    }

    private Transaction assertDoesNotThrowInsufficientBsq(Coin tradeFee) {
        try {
            return bsqWalletService.getPreparedTradeFeeTx(tradeFee);
        } catch (InsufficientBsqException e) {
            throw new AssertionError(e);
        }
    }

    // The BTC which a take of a sell offer requires, as TakeOfferModel calculates them: the security deposit and the
    // mining fees of the fee tx, of the deposit tx and of the payout tx, less the credit for the trade fee in BSQ
    private static Coin requiredBtc(Coin tradeFee) {
        return SECURITY_DEPOSIT.add(OfferUtil.getTakersTotalTxFee(TX_FEE, TX_FEE, TX_FEE, false, tradeFee));
    }

    // The funds which the fee tx reserves for the trade, as TakeOfferModel calculates them for a sell offer: the
    // security deposit and the mining fees of the deposit tx and of the payout tx
    private static Coin reservedFunds() {
        return SECURITY_DEPOSIT.add(TX_FEE).add(TX_FEE);
    }

    private Coin bsqInputValue(Transaction feeTx) {
        return feeTx.getInputs().stream()
                .filter(input -> bsqWallet.getTransaction(input.getOutpoint().getHash()) != null)
                .map(TransactionInput::getValue)
                .reduce(Coin.ZERO, Coin::add);
    }

    private void addBsqOutputs(Coin tradeFee, boolean hasBsqOutputOfTheFee) {
        if (hasBsqOutputOfTheFee) {
            addBsq(tradeFee, 1_000);
            addBsq(Coin.valueOf(2_000), 1);
        } else {
            addBsq(tradeFee.add(Coin.valueOf(10_000)), 1);
        }
    }

    private Transaction addBsq(Coin value, int depthInBlocks) {
        return addToWallet(bsqWallet, tx(value, bsqWallet.freshReceiveAddress()), depthInBlocks);
    }

    private void addBtc(Coin value) {
        addToWallet(btcWallet, tx(value, fundingAddress), 6);
    }

    // The confidence is looked up by the tx id, so we set it only after the tx is complete
    private static Transaction addToWallet(Wallet wallet, Transaction tx, int depthInBlocks) {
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
