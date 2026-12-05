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

package bisq.core.dao.node.full;

import bisq.core.dao.DaoHardFork;
import bisq.core.dao.state.model.blockchain.Tx;
import bisq.core.dao.state.model.blockchain.TxInput;
import bisq.core.dao.state.model.blockchain.TxOutputKey;
import bisq.core.dao.state.model.blockchain.TxOutputType;
import bisq.core.dao.state.model.blockchain.TxType;

import java.io.IOException;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The wallet and the BSQ swap ask {@code DaoStateService.isTxOutputSpendable} whether an output is BSQ which can be
 * spent. The parser gives the output of a confiscated bond no BSQ value when it is spent, so such an output must not
 * be reported as spendable: who accepts it as BSQ gets none.
 * <p>
 * The tests also pin what the parser does with a spend of such an output, as the spendability must change without
 * any change of the DAO state. The totals of the supply view count such a bond only as confiscated.
 */
public class ConfiscatedBondSpendabilityTest extends LockupOutputSpendTestBase {
    private static final TxOutputKey UNLOCK_OUTPUT = new TxOutputKey("unlockTx", 0);

    @BeforeEach
    public void setup() {
        startChainAt(DaoHardFork.getHardFork3ActivationHeight());
    }

    @Test
    public void anUnlockOutputIsSpendableOnceTheLockTimeHasPassed() throws IOException {
        addLockupTx("lockupTx", GENESIS_TX_ID, 0, GENESIS_SUPPLY);
        addUnlockTx(List.of(new TxInput("lockupTx", 0, null)));
        assertFalse(daoStateService.isTxOutputSpendable(UNLOCK_OUTPUT));

        parseBlocksUntilTheLockTimeHasPassed();

        assertTrue(daoStateService.isTxOutputSpendable(UNLOCK_OUTPUT));
        assertFalse(daoStateService.isUnlockTxOfConfiscatedBond("unlockTx"));
    }

    @Test
    public void theUnlockOutputOfAConfiscatedBondIsNotSpendable() throws IOException {
        addLockupTx("lockupTx", GENESIS_TX_ID, 0, GENESIS_SUPPLY);
        addUnlockTx(List.of(new TxInput("lockupTx", 0, null)));
        assertTrue(canConfiscate("lockupTx"));
        assertTrue(daoStateService.isConfiscatedOutput(UNLOCK_OUTPUT));
        assertTrue(daoStateService.isUnlockTxOfConfiscatedBond("unlockTx"));

        parseBlocksUntilTheLockTimeHasPassed();

        assertFalse(daoStateService.isTxOutputSpendable(UNLOCK_OUTPUT));

        // The parser does not see a spend of the output as a BSQ tx, and keeps the output as unspent.
        parseBlock(rawTx("spendTx",
                List.of(new TxInput("unlockTx", 0, null)),
                List.of(output(0, LOCKUP_AMOUNT, "spendTx", null))));
        assertTrue(daoStateService.getTx("spendTx").isEmpty());
        assertTrue(daoStateService.isUnspent(UNLOCK_OUTPUT));
        assertEquals(LOCKUP_AMOUNT, daoStateService.getUnspentTxOutputValue(UNLOCK_OUTPUT));
        assertFalse(daoStateService.isTxOutputSpendable(UNLOCK_OUTPUT));
    }

    // The parser finds the lockup tx of an unlock output only at the first input of the unlock tx, so it does not
    // enforce the confiscation here. That is a known gap of the DAO consensus rules for unlock txs below the activation
    // height of the unlock input rule, see dao/bonds.md in the specs. The spendability follows the confiscation, as
    // the DAO decided it.
    @Test
    public void theUnlockOutputOfAConfiscatedBondIsNotSpendableIfTheLockupIsNotTheFirstInput() throws IOException {
        addLockupTx("lockupTx", GENESIS_TX_ID, 0, GENESIS_SUPPLY);
        addLegacyUnlockTxWithTheLockupAtTheSecondInput();
        assertTrue(canConfiscate("lockupTx"));
        assertFalse(daoStateService.isConfiscatedOutput(UNLOCK_OUTPUT));
        assertTrue(daoStateService.isUnlockTxOfConfiscatedBond("unlockTx"));

        parseBlocksUntilTheLockTimeHasPassed();

        assertFalse(daoStateService.isTxOutputSpendable(UNLOCK_OUTPUT));

        // Unchanged consensus rule: the parser still takes a spend of the output as a BSQ transfer.
        parseBlock(rawTx("spendTx",
                List.of(new TxInput("unlockTx", 0, null)),
                List.of(output(0, LOCKUP_AMOUNT, "spendTx", null))));
        Tx spendTx = getTx("spendTx");
        assertEquals(TxType.TRANSFER_BSQ, spendTx.getTxType());
        assertEquals(TxOutputType.BSQ_OUTPUT, spendTx.getTxOutputs().get(0).getTxOutputType());
        assertEquals(0, spendTx.getBurntBsq());
        assertFalse(daoStateService.isUnspent(UNLOCK_OUTPUT));
        assertTrue(daoStateService.isTxOutputSpendable(new TxOutputKey("spendTx", 0)));
    }

    // Below the activation height of the unlock input rule, the parser takes the unlock output as the one of a
    // confiscated bond if the first input spends a confiscated lockup output, whichever bond the tx unlocks. The
    // unlocked bond itself is not confiscated. The spendability follows the parser.
    @Test
    public void anUnlockOutputWhichTheParserTakesAsConfiscatedIsNotSpendable() throws IOException {
        addLockupTx("confiscatedLockupTx", GENESIS_TX_ID, 0, GENESIS_SUPPLY);
        assertTrue(canConfiscate("confiscatedLockupTx"));
        addLockupTx("lockupTx", "confiscatedLockupTx", 1, LOCKUP_AMOUNT);
        addUnlockTx(List.of(new TxInput("confiscatedLockupTx", 0, null), new TxInput("lockupTx", 0, null)));
        assertFalse(DaoHardFork.isUnlockInputRuleActivated(getTx("unlockTx").getBlockHeight()));
        assertTrue(daoStateService.isConfiscatedOutput(UNLOCK_OUTPUT));
        assertFalse(daoStateService.isUnlockTxOfConfiscatedBond("unlockTx"));

        parseBlocksUntilTheLockTimeHasPassed();

        assertFalse(daoStateService.isTxOutputSpendable(UNLOCK_OUTPUT));

        // The parser skips the output as a confiscated one, so a spend of it carries no BSQ.
        parseBlock(rawTx("spendTx",
                List.of(new TxInput("unlockTx", 0, null)),
                List.of(output(0, LOCKUP_AMOUNT, "spendTx", null))));
        assertTrue(daoStateService.getTx("spendTx").isEmpty());
        assertTrue(daoStateService.isUnspent(UNLOCK_OUTPUT));
    }

    @Test
    public void aBondConfiscatedBeforeItsUnlockStaysUnspendable() throws IOException {
        addLockupTx("lockupTx", GENESIS_TX_ID, 0, GENESIS_SUPPLY);
        assertTrue(canConfiscate("lockupTx"));
        TxOutputKey lockupOutput = new TxOutputKey("lockupTx", 0);
        assertFalse(daoStateService.isTxOutputSpendable(lockupOutput));

        // The parser skips the confiscated lockup output, so the unlock tx has no BSQ input and is no BSQ tx.
        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("lockupTx", 0, null)),
                List.of(output(0, LOCKUP_AMOUNT, "unlockTx", null))));
        assertTrue(daoStateService.getTx("unlockTx").isEmpty());
        assertTrue(daoStateService.isUnspent(lockupOutput));
        assertFalse(daoStateService.isTxOutputSpendable(lockupOutput));
        assertFalse(daoStateService.isTxOutputSpendable(UNLOCK_OUTPUT));
        assertFalse(daoStateService.isUnlockTxOfConfiscatedBond("unlockTx"));
    }

    // The supply view subtracts the unlocking and the unlocked BSQ from the BSQ of all lockup outputs, which leaves out
    // a confiscated bond. So the unlock output of a confiscated bond must count as neither, wherever the lockup output
    // is among the inputs of the unlock tx.
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void theTotalsCountAConfiscatedBondOnlyAsConfiscated(boolean lockupIsFirstInput) throws IOException {
        addLockupTx("lockupTx", GENESIS_TX_ID, 0, GENESIS_SUPPLY);
        if (lockupIsFirstInput) {
            addUnlockTx(List.of(new TxInput("lockupTx", 0, null)));
        } else {
            addLegacyUnlockTxWithTheLockupAtTheSecondInput();
        }
        assertEquals(LOCKUP_AMOUNT, daoStateService.getTotalAmountOfUnLockingTxOutputs());
        assertEquals(0, daoStateService.getTotalLockupAmount());
        assertTrue(canConfiscate("lockupTx"));

        assertCountedOnlyAsConfiscated();

        parseBlocksUntilTheLockTimeHasPassed();

        assertCountedOnlyAsConfiscated();
    }

    private void assertCountedOnlyAsConfiscated() {
        assertEquals(LOCKUP_AMOUNT, daoStateService.getTotalAmountOfConfiscatedTxOutputs());
        assertEquals(0, daoStateService.getTotalAmountOfLockupTxOutputs());
        assertEquals(0, daoStateService.getTotalAmountOfUnLockingTxOutputs());
        assertEquals(0, daoStateService.getTotalAmountOfUnLockedTxOutputs());
        assertEquals(0, daoStateService.getTotalLockupAmount());
    }

    private void addUnlockTx(List<TxInput> inputs) {
        parseBlock(rawTx("unlockTx", inputs, List.of(output(0, LOCKUP_AMOUNT, "unlockTx", null))));
        assertEquals(TxType.UNLOCK, getTx("unlockTx").getTxType());
    }

    // Only below the activation height of the unlock input rule is this an unlock tx. From that height on it burns the
    // bond, see UnlockInputRuleTest.
    private void addLegacyUnlockTxWithTheLockupAtTheSecondInput() {
        addUnlockTx(List.of(new TxInput("btcFeeInput", 0, null), new TxInput("lockupTx", 0, null)));
        assertFalse(DaoHardFork.isUnlockInputRuleActivated(getTx("unlockTx").getBlockHeight()));
    }

    private void parseBlocksUntilTheLockTimeHasPassed() {
        int unlockBlockHeight = getTx("unlockTx").getUnlockBlockHeight();
        while (nextHeight <= unlockBlockHeight) {
            parseBlock();
        }
    }
}
