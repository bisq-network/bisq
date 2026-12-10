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

package bisq.core.dao.governance.bond.unlock;

import bisq.core.btc.exceptions.TransactionVerificationException;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.WalletsManager;
import bisq.core.dao.DaoHardFork;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.TxOutput;
import bisq.core.dao.state.model.blockchain.TxOutputKey;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionInput;
import org.bitcoinj.core.TransactionOutPoint;
import org.bitcoinj.core.TransactionOutput;
import org.bitcoinj.params.MainNetParams;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The DAO parser unlocks only the lockup output which the first input of a tx spends, and only if the first output
 * has its value. Any other spend of a lockup output burns the bond. The BSQ wallet must therefore not sign another tx
 * as unlock tx.
 */
public class UnlockTxServiceTest {
    private static final NetworkParameters PARAMS = MainNetParams.get();
    private static final String LOCKUP_TX_ID = "a1".repeat(32);
    private static final String FEE_INPUT_TX_ID = "b2".repeat(32);
    private static final long LOCKUP_VALUE = 200_000;
    private static final long BTC_CHANGE = 30_000;

    private final BsqWalletService bsqWalletService = mock(BsqWalletService.class);
    private final BtcWalletService btcWalletService = mock(BtcWalletService.class);
    private final DaoStateService daoStateService = mock(DaoStateService.class);
    private UnlockTxService unlockTxService;

    @BeforeEach
    public void setup() {
        TxOutput lockupTxOutput = mock(TxOutput.class);
        when(lockupTxOutput.getTxId()).thenReturn(LOCKUP_TX_ID);
        when(lockupTxOutput.getIndex()).thenReturn(0);
        when(lockupTxOutput.getValue()).thenReturn(LOCKUP_VALUE);
        when(daoStateService.getLockupTxOutput(LOCKUP_TX_ID)).thenReturn(Optional.of(lockupTxOutput));
        when(bsqWalletService.getPreparedUnlockTx(lockupTxOutput)).thenReturn(new Transaction(PARAMS));
        unlockTxService = new UnlockTxService(mock(WalletsManager.class),
                bsqWalletService,
                btcWalletService,
                daoStateService);
    }

    @Test
    public void anUnlockTxWhichSpendsTheLockupOutputWithItsFirstInputToAFirstOutputOfItsValueIsSigned()
            throws Exception {
        Transaction unlockTx = txWithFeeAdded(List.of(input(LOCKUP_TX_ID, 0), input(FEE_INPUT_TX_ID, 1)),
                List.of(LOCKUP_VALUE, BTC_CHANGE));
        when(bsqWalletService.signTxAndVerifyNoDustOutputs(unlockTx)).thenReturn(unlockTx);

        unlockTxService.getMiningFeeAndTxVsize(LOCKUP_TX_ID);

        verify(bsqWalletService).signTxAndVerifyNoDustOutputs(unlockTx);
    }

    @Test
    public void anUnlockTxWhichSpendsTheLockupOutputWithAnotherInputIsNotSigned() throws Exception {
        txWithFeeAdded(List.of(input(FEE_INPUT_TX_ID, 0), input(LOCKUP_TX_ID, 0)),
                List.of(LOCKUP_VALUE, BTC_CHANGE));

        assertNotSigned();
    }

    @Test
    public void anUnlockTxWhoseFirstInputSpendsAnotherOutputOfTheLockupTxIsNotSigned() throws Exception {
        txWithFeeAdded(List.of(input(LOCKUP_TX_ID, 1), input(LOCKUP_TX_ID, 0)),
                List.of(LOCKUP_VALUE, BTC_CHANGE));

        assertNotSigned();
    }

    @Test
    public void anUnlockTxWithoutInputsIsNotSigned() throws Exception {
        txWithFeeAdded(List.of(), List.of(LOCKUP_VALUE, BTC_CHANGE));

        assertNotSigned();
    }

    @Test
    public void anUnlockTxWhoseFirstOutputHasAnotherValueIsNotSigned() throws Exception {
        // The second output has the lockup value, so only the position of the output decides.
        for (long firstOutputValue : List.of(LOCKUP_VALUE - 1, LOCKUP_VALUE + 1, BTC_CHANGE)) {
            txWithFeeAdded(List.of(input(LOCKUP_TX_ID, 0), input(FEE_INPUT_TX_ID, 1)),
                    List.of(firstOutputValue, LOCKUP_VALUE));

            assertNotSigned();
        }
    }

    @Test
    public void anUnlockTxWithoutOutputsIsNotSigned() throws Exception {
        txWithFeeAdded(List.of(input(LOCKUP_TX_ID, 0), input(FEE_INPUT_TX_ID, 1)), List.of());

        assertNotSigned();
    }

    @Test
    public void belowTheActivationHeightAnUnlockTxWithABsqFeeInputIsNotSigned() throws Exception {
        // That BSQ would make the tx invalid and burn the bond
        when(daoStateService.getChainHeight()).thenReturn(DaoHardFork.getUnlockInputRuleActivationHeight() - 2);
        holdsBsqOutput(FEE_INPUT_TX_ID, 1);
        txWithFeeAdded(List.of(input(LOCKUP_TX_ID, 0), input(FEE_INPUT_TX_ID, 1)),
                List.of(LOCKUP_VALUE, BTC_CHANGE));

        assertNotSigned();
    }

    @Test
    public void fromTheActivationHeightOnAnUnlockTxWithABsqFeeInputIsSigned() throws Exception {
        // The next block is at the activation height, where only that BSQ is burnt
        when(daoStateService.getChainHeight()).thenReturn(DaoHardFork.getUnlockInputRuleActivationHeight() - 1);
        holdsBsqOutput(FEE_INPUT_TX_ID, 1);
        Transaction unlockTx = txWithFeeAdded(List.of(input(LOCKUP_TX_ID, 0), input(FEE_INPUT_TX_ID, 1)),
                List.of(LOCKUP_VALUE, BTC_CHANGE));
        when(bsqWalletService.signTxAndVerifyNoDustOutputs(unlockTx)).thenReturn(unlockTx);

        unlockTxService.getMiningFeeAndTxVsize(LOCKUP_TX_ID);

        verify(bsqWalletService).signTxAndVerifyNoDustOutputs(unlockTx);
    }

    @Test
    public void belowTheActivationHeightOnlyTheFeeInputsAreCheckedForBsq() throws Exception {
        when(daoStateService.getChainHeight()).thenReturn(DaoHardFork.getUnlockInputRuleActivationHeight() - 2);
        holdsBsqOutput(LOCKUP_TX_ID, 0);
        holdsBsqOutput(FEE_INPUT_TX_ID, 0);
        Transaction unlockTx = txWithFeeAdded(List.of(input(LOCKUP_TX_ID, 0), input(FEE_INPUT_TX_ID, 1)),
                List.of(LOCKUP_VALUE, BTC_CHANGE));
        when(bsqWalletService.signTxAndVerifyNoDustOutputs(unlockTx)).thenReturn(unlockTx);

        unlockTxService.getMiningFeeAndTxVsize(LOCKUP_TX_ID);

        verify(bsqWalletService).signTxAndVerifyNoDustOutputs(unlockTx);
    }

    private void holdsBsqOutput(String txId, int index) {
        when(daoStateService.getUnspentTxOutput(new TxOutputKey(txId, index)))
                .thenReturn(Optional.of(mock(TxOutput.class)));
    }

    private void assertNotSigned() throws Exception {
        assertThrows(TransactionVerificationException.class,
                () -> unlockTxService.getMiningFeeAndTxVsize(LOCKUP_TX_ID));

        verify(bsqWalletService, never()).signTxAndVerifyNoDustOutputs(any());
    }

    // The tx which the BTC wallet returns after it added its inputs for the miner fee and its change output
    private Transaction txWithFeeAdded(List<TransactionOutPoint> outPoints, List<Long> outputValues)
            throws Exception {
        Transaction tx = new Transaction(PARAMS);
        for (TransactionOutPoint outPoint : outPoints) {
            tx.addInput(new TransactionInput(PARAMS, tx, new byte[]{}, outPoint));
        }
        for (long outputValue : outputValues) {
            tx.addOutput(new TransactionOutput(PARAMS, tx, Coin.valueOf(outputValue), new byte[]{}));
        }
        when(btcWalletService.completePreparedBsqTx(any(), isNull(), any())).thenReturn(tx);
        return tx;
    }

    private static TransactionOutPoint input(String txId, int index) {
        return new TransactionOutPoint(PARAMS, index, Sha256Hash.wrap(txId));
    }
}
