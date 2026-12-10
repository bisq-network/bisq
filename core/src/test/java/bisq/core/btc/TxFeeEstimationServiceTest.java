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

package bisq.core.btc;

import bisq.core.btc.wallet.BtcWalletService;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.InsufficientMoneyException;
import org.bitcoinj.core.TransactionOutput;

import java.util.List;
import java.util.function.Predicate;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class TxFeeEstimationServiceTest {
    private static final Predicate<TransactionOutput> NO_EXCLUSIONS = output -> false;

    @Test
    public void testGetEstimatedTxVsize_withDefaultTxVsize() throws InsufficientMoneyException {
        List<Coin> outputValues = List.of(Coin.valueOf(2000), Coin.valueOf(3000));
        int initialEstimatedTxVsize;
        Coin txFeePerVbyte;
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        int result;
        int realTxVsize;
        Coin txFee;

        initialEstimatedTxVsize = 175;
        txFeePerVbyte = Coin.valueOf(10);
        realTxVsize = 175;

        txFee = txFeePerVbyte.multiply(initialEstimatedTxVsize);
        when(btcWalletService.getEstimatedFeeTxVsize(outputValues, txFee, NO_EXCLUSIONS)).thenReturn(realTxVsize);
        result = TxFeeEstimationService.getEstimatedTxVsize(outputValues, initialEstimatedTxVsize, txFeePerVbyte,
                btcWalletService, NO_EXCLUSIONS);
        assertEquals(175, result);
    }

    // FIXME @Bernard could you have a look?
    @Test
    @Disabled
    public void testGetEstimatedTxVsize_withLargeTx() throws InsufficientMoneyException {
        List<Coin> outputValues = List.of(Coin.valueOf(2000), Coin.valueOf(3000));
        int initialEstimatedTxVsize;
        Coin txFeePerVbyte;
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        int result;
        int realTxVsize;
        Coin txFee;

        initialEstimatedTxVsize = 175;
        txFeePerVbyte = Coin.valueOf(10);
        realTxVsize = 1750;

        txFee = txFeePerVbyte.multiply(initialEstimatedTxVsize);
        when(btcWalletService.getEstimatedFeeTxVsize(outputValues, txFee, NO_EXCLUSIONS)).thenReturn(realTxVsize);

        // repeated calls to getEstimatedFeeTxVsize do not work (returns 0 at second call in loop which cause test to fail)
        result = TxFeeEstimationService.getEstimatedTxVsize(outputValues, initialEstimatedTxVsize, txFeePerVbyte,
                btcWalletService, NO_EXCLUSIONS);
        assertEquals(1750, result);
    }

    // FIXME @Bernard could you have a look?
    @Test
    @Disabled
    public void testGetEstimatedTxVsize_withSmallTx() throws InsufficientMoneyException {
        List<Coin> outputValues = List.of(Coin.valueOf(2000), Coin.valueOf(3000));
        int initialEstimatedTxVsize;
        Coin txFeePerVbyte;
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        int result;
        int realTxVsize;
        Coin txFee;

        initialEstimatedTxVsize = 1750;
        txFeePerVbyte = Coin.valueOf(10);
        realTxVsize = 175;

        txFee = txFeePerVbyte.multiply(initialEstimatedTxVsize);
        when(btcWalletService.getEstimatedFeeTxVsize(outputValues, txFee, NO_EXCLUSIONS)).thenReturn(realTxVsize);
        result = TxFeeEstimationService.getEstimatedTxVsize(outputValues, initialEstimatedTxVsize, txFeePerVbyte,
                btcWalletService, NO_EXCLUSIONS);
        assertEquals(175, result);
    }

    @Test
    public void testIsInTolerance() {
        int estimatedSize;
        int txVsize;
        double tolerance;
        boolean result;

        estimatedSize = 100;
        txVsize = 100;
        tolerance = 0.0001;
        result = TxFeeEstimationService.isInTolerance(estimatedSize, txVsize, tolerance);
        assertTrue(result);

        estimatedSize = 100;
        txVsize = 200;
        tolerance = 0.2;
        result = TxFeeEstimationService.isInTolerance(estimatedSize, txVsize, tolerance);
        assertFalse(result);

        estimatedSize = 120;
        txVsize = 100;
        tolerance = 0.2;
        result = TxFeeEstimationService.isInTolerance(estimatedSize, txVsize, tolerance);
        assertTrue(result);

        estimatedSize = 200;
        txVsize = 100;
        tolerance = 1;
        result = TxFeeEstimationService.isInTolerance(estimatedSize, txVsize, tolerance);
        assertTrue(result);

        estimatedSize = 201;
        txVsize = 100;
        tolerance = 1;
        result = TxFeeEstimationService.isInTolerance(estimatedSize, txVsize, tolerance);
        assertFalse(result);
    }
}
