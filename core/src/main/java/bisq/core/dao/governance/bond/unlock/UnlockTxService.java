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
import bisq.core.btc.exceptions.TxBroadcastException;
import bisq.core.btc.exceptions.WalletException;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.TxBroadcaster;
import bisq.core.btc.wallet.WalletsManager;
import bisq.core.dao.DaoHardFork;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.TxOutput;
import bisq.core.dao.state.model.blockchain.TxOutputKey;
import bisq.core.dao.state.model.blockchain.TxType;

import bisq.common.handlers.ExceptionHandler;
import bisq.common.util.Tuple2;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.InsufficientMoneyException;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionInput;
import org.bitcoinj.core.TransactionOutPoint;

import javax.inject.Inject;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import lombok.extern.slf4j.Slf4j;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * Service for publishing the unlock transaction.
 */
@Slf4j
public class UnlockTxService {
    private final WalletsManager walletsManager;
    private final BsqWalletService bsqWalletService;
    private final BtcWalletService btcWalletService;
    private final DaoStateService daoStateService;


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    public UnlockTxService(WalletsManager walletsManager,
                           BsqWalletService bsqWalletService,
                           BtcWalletService btcWalletService,
                           DaoStateService daoStateService) {
        this.walletsManager = walletsManager;
        this.bsqWalletService = bsqWalletService;
        this.btcWalletService = btcWalletService;
        this.daoStateService = daoStateService;
    }

    public void publishUnlockTx(String lockupTxId, Consumer<String> resultHandler, ExceptionHandler exceptionHandler) {
        try {
            Transaction unlockTx = getUnlockTx(lockupTxId);
            walletsManager.publishAndCommitBsqTx(unlockTx, TxType.UNLOCK, new TxBroadcaster.Callback() {
                @Override
                public void onSuccess(Transaction transaction) {
                    resultHandler.accept(transaction.getTxId().toString());
                }

                @Override
                public void onFailure(TxBroadcastException exception) {
                    exceptionHandler.handleException(exception);
                }
            });
        } catch (TransactionVerificationException | InsufficientMoneyException | WalletException exception) {
            exceptionHandler.handleException(exception);
        }
    }

    public Tuple2<Coin, Integer> getMiningFeeAndTxVsize(String lockupTxId)
            throws InsufficientMoneyException, WalletException, TransactionVerificationException {
        Transaction tx = getUnlockTx(lockupTxId);
        Coin miningFee = tx.getFee();
        int txVsize = tx.getVsize();
        return new Tuple2<>(miningFee, txVsize);
    }

    private Transaction getUnlockTx(String lockupTxId)
            throws InsufficientMoneyException, WalletException, TransactionVerificationException {
        Optional<TxOutput> optionalLockupTxOutput = daoStateService.getLockupTxOutput(lockupTxId);
        checkArgument(optionalLockupTxOutput.isPresent(), "lockupTxOutput must be present");
        TxOutput lockupTxOutput = optionalLockupTxOutput.get();
        Transaction preparedTx = bsqWalletService.getPreparedUnlockTx(lockupTxOutput);
        Transaction txWithBtcFee = btcWalletService.completePreparedBsqTx(preparedTx, null,
                bsqWalletService::mayCarryBsq);
        // Checked before the BSQ wallet signs the lockup input, so that no signed tx exists which would burn the bond
        checkUnlocksLockupOutput(txWithBtcFee, lockupTxOutput);
        checkNoBsqInOtherInputsBeforeUnlockInputRule(txWithBtcFee);
        Transaction transaction = bsqWalletService.signTxAndVerifyNoDustOutputs(txWithBtcFee);
        log.info("Unlock tx: " + transaction);
        return transaction;
    }

    // The DAO parser unlocks only the lockup output which the first input of a tx spends, and only if the first output
    // has its value. Any other spend of a lockup output burns the bond. See
    // docs/specifications/dao/bond-lockup-spend.md.
    private static void checkUnlocksLockupOutput(Transaction unlockTx, TxOutput lockupTxOutput)
            throws TransactionVerificationException {
        boolean isSpentByFirstInput = unlockTx.getInputs().stream()
                .findFirst()
                .map(TransactionInput::getOutpoint)
                .filter(outPoint -> outPoint.getHash().toString().equals(lockupTxOutput.getTxId()) &&
                        outPoint.getIndex() == lockupTxOutput.getIndex())
                .isPresent();
        boolean hasFirstOutputLockupValue = unlockTx.getOutputs().stream()
                .findFirst()
                .filter(output -> output.getValue().value == lockupTxOutput.getValue())
                .isPresent();
        if (!isSpentByFirstInput || !hasFirstOutputLockupValue) {
            throw new TransactionVerificationException("The unlock tx does not spend the lockup output of the tx " +
                    lockupTxOutput.getTxId() + " with its first input to a first output of the same value");
        }
    }

    // Below the activation height of the unlock input rule, BSQ in an input after the first one makes the unlock tx
    // invalid and burns the bond. From that height on only that BSQ is burnt. Outputs which the DAO state does not
    // hold yet are not detected.
    private void checkNoBsqInOtherInputsBeforeUnlockInputRule(Transaction unlockTx)
            throws TransactionVerificationException {
        if (DaoHardFork.isUnlockInputRuleActivated(daoStateService.getChainHeight() + 1)) {
            return;
        }
        List<TransactionInput> inputs = unlockTx.getInputs();
        for (int inputIndex = 1; inputIndex < inputs.size(); inputIndex++) {
            TransactionOutPoint outPoint = inputs.get(inputIndex).getOutpoint();
            TxOutputKey key = new TxOutputKey(outPoint.getHash().toString(), (int) outPoint.getIndex());
            if (daoStateService.getUnspentTxOutput(key).isPresent()) {
                throw new TransactionVerificationException("The unlock tx spends the BSQ output " + key +
                        " with a fee input. Before the activation height of the unlock input rule this " +
                        "would burn the bond. Please try again after block " +
                        (DaoHardFork.getUnlockInputRuleActivationHeight() - 1) + ".");
            }
        }
    }
}
