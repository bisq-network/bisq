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

import bisq.core.dao.monitoring.DaoStateMonitoringService;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.TxOutputKey;
import bisq.core.dao.state.unconfirmed.UnconfirmedBsqChangeOutputListService;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionOutput;
import org.bitcoinj.wallet.CoinSelection;

import javax.inject.Inject;

import java.util.List;

import lombok.extern.slf4j.Slf4j;

/**
 * We use a specialized version of the CoinSelector based on the DefaultCoinSelector implementation.
 * We lookup for spendable outputs which matches our address of our address.
 */
@Slf4j
public class BsqCoinSelector extends BisqDefaultCoinSelector {
    private final DaoStateService daoStateService;
    private final DaoStateMonitoringService daoStateMonitoringService;
    private final UnconfirmedBsqChangeOutputListService unconfirmedBsqChangeOutputListService;

    @Inject
    public BsqCoinSelector(DaoStateService daoStateService,
                           DaoStateMonitoringService daoStateMonitoringService,
                           UnconfirmedBsqChangeOutputListService unconfirmedBsqChangeOutputListService) {
        // permitForeignPendingTx is not relevant here as we do not support pending foreign utxos anyway.
        super(false);
        this.daoStateService = daoStateService;
        this.daoStateMonitoringService = daoStateMonitoringService;
        this.unconfirmedBsqChangeOutputListService = unconfirmedBsqChangeOutputListService;
    }

    CoinSelection selectForBsqSwap(Coin target, List<TransactionOutput> candidates) {
        // A swap peer can verify only BSQ outputs already recorded in its DAO state.
        return select(target, candidates, output -> WalletUtils.isNativeP2WPKH(output) &&
                isTxOutputSpendable(output, false));
    }

    @Override
    protected boolean isTxOutputSpendable(TransactionOutput output) {
        return isTxOutputSpendable(output, true);
    }

    private boolean isTxOutputSpendable(TransactionOutput output, boolean allowUnconfirmedChange) {
        if (daoStateMonitoringService.isCheckpointFailed())
            return false;

        // output.getParentTransaction() cannot be null as it is checked in calling method
        Transaction parentTransaction = output.getParentTransaction();
        if (parentTransaction == null)
            return false;

        // If it is a normal confirmed BSQ output we use the default lookup at the daoState
        TxOutputKey txOutputKey = new TxOutputKey(parentTransaction.getTxId().toString(), output.getIndex());
        if (daoStateService.isTxOutputSpendable(txOutputKey))
            return true;

        // A known but unspendable output, such as a confiscated output, cannot be unconfirmed change.
        return allowUnconfirmedChange && daoStateService.getTxOutput(txOutputKey).isEmpty() &&
                unconfirmedBsqChangeOutputListService.hasTransactionOutput(output);
    }

    // For BSQ we do not check for dust attack utxos as they are 5.46 BSQ and a considerable value.
    // The default 546 sat dust limit is handled in the BitcoinJ side anyway.
    @Override
    protected boolean isDustAttackUtxo(TransactionOutput output) {
        return false;
    }
}
