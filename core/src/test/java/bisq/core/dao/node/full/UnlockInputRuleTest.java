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
import bisq.core.dao.UnlockTxAudit;
import bisq.core.dao.governance.bond.Bond;
import bisq.core.dao.governance.bond.BondConsensus;
import bisq.core.dao.governance.bond.BondRepository;
import bisq.core.dao.governance.bond.BondState;
import bisq.core.dao.governance.bond.lockup.LockupReason;
import bisq.core.dao.governance.bond.reputation.Reputation;
import bisq.core.dao.state.model.blockchain.Tx;
import bisq.core.dao.state.model.blockchain.TxInput;
import bisq.core.dao.state.model.blockchain.TxOutput;
import bisq.core.dao.state.model.blockchain.TxOutputKey;
import bisq.core.dao.state.model.blockchain.TxOutputType;
import bisq.core.dao.state.model.blockchain.TxType;

import java.lang.reflect.Field;

import java.io.IOException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The unlock input rule. From its activation height on, a tx unlocks only the lockup output which its first input
 * spends, and the BSQ of its other inputs is burnt. Below the height, the lockup input can have any index, and
 * another input with BSQ makes the tx invalid, see {@link LockupOutputSpendHardForkTest}.
 */
public class UnlockInputRuleTest extends LockupOutputSpendTestBase {
    private static final int ACTIVATION_HEIGHT = DaoHardFork.getUnlockInputRuleActivationHeight();
    private static final long BOND = 400_000L;
    private static final long OTHER_BOND = 200_000L;
    private static final long UNLOCKING_BOND = 150_000L;
    private static final long PLAIN_BSQ = 100_000L;
    private static final long REST = GENESIS_SUPPLY - BOND - OTHER_BOND - UNLOCKING_BOND - 2 * PLAIN_BSQ;
    private static final int SHORT_LOCK_TIME = 2;

    @BeforeEach
    public void setup() {
        startChainAt(ACTIVATION_HEIGHT);
        addOutputs();
    }

    // bondTx:0 and otherBondTx:0 are lockup outputs. fundingTx:2 and fundingTx:3 are plain BSQ outputs of PLAIN_BSQ
    // each, fundingTx:4 funds a third bond and fundingTx:5 is a BSQ output without value.
    private void addOutputs() {
        parseBlock(rawTx("fundingTx",
                List.of(new TxInput(GENESIS_TX_ID, 0, null)),
                List.of(output(0, BOND, "fundingTx", null),
                        output(1, OTHER_BOND, "fundingTx", null),
                        output(2, PLAIN_BSQ, "fundingTx", null),
                        output(3, PLAIN_BSQ, "fundingTx", null),
                        output(4, UNLOCKING_BOND, "fundingTx", null),
                        output(5, 0, "fundingTx", null),
                        output(6, REST, "fundingTx", null))));
        assertEquals(TxOutputType.BSQ_OUTPUT, getTx("fundingTx").getTxOutputs().get(5).getTxOutputType());
        addLockupTx("bondTx", new TxInput("fundingTx", 0, null), BOND, BOND, LOCK_TIME);
        addLockupTx("otherBondTx", new TxInput("fundingTx", 1, null), OTHER_BOND, OTHER_BOND, SHORT_LOCK_TIME);
    }

    @Test
    public void theRuleIsNotActivatedBeforeHardFork3OnAnyNetwork() throws ReflectiveOperationException {
        // A spend of a lockup output which is no unlock tx is invalid only from hard fork 3 on. Before it, the first
        // output of a tx which this rule rejects would be spendable BSQ.
        assertTrue(DaoHardFork.getHardFork3ActivationHeight() <= ACTIVATION_HEIGHT);
        for (String network : List.of("MAINNET", "TESTNET", "REGTEST")) {
            assertTrue(heightConstant("ACTIVATE_HARD_FORK_3_HEIGHT_" + network) <=
                    heightConstant("UNLOCK_INPUT_RULE_ACTIVATION_HEIGHT_" + network), network);
        }
    }

    @Test
    public void anAdditionalBsqInputIsBurntFromTheActivationHeightOnAndNotBefore() {
        addBondsBelowActivationHeight();

        parseBlock(rawTx("unlockBefore",
                List.of(new TxInput("bondBefore", 0, null), new TxInput("fundingTx", 2, null)),
                List.of(output(0, BOND, "unlockBefore", null),
                        output(1, 10_000, "unlockBefore", null))));
        Tx before = getTx("unlockBefore");
        assertEquals(ACTIVATION_HEIGHT - 1, before.getBlockHeight());
        assertEquals(TxType.INVALID, before.getTxType());
        assertEquals(BOND + PLAIN_BSQ, before.getBurntBsq());
        assertEquals(TxOutputType.BTC_OUTPUT, before.getTxOutputs().get(0).getTxOutputType());

        parseBlock(rawTx("unlockAfter",
                List.of(new TxInput("bondAfter", 0, null), new TxInput("fundingTx", 3, null)),
                List.of(output(0, BOND, "unlockAfter", null),
                        output(1, 10_000, "unlockAfter", null))));
        assertEquals(ACTIVATION_HEIGHT, getTx("unlockAfter").getBlockHeight());
        assertUnlocked("unlockAfter", BOND, PLAIN_BSQ);
    }

    @Test
    public void theFirstInputMustSpendTheLockupOutputFromTheActivationHeightOnAndNotBefore() {
        addBondsBelowActivationHeight();

        parseBlock(rawTx("unlockBefore",
                List.of(new TxInput("btcFeeInput", 0, null), new TxInput("bondBefore", 0, null)),
                List.of(output(0, BOND, "unlockBefore", null),
                        output(1, 10_000, "unlockBefore", null))));
        assertEquals(ACTIVATION_HEIGHT - 1, getTx("unlockBefore").getBlockHeight());
        assertUnlocked("unlockBefore", BOND, 0);

        parseBlock(rawTx("spendAfter",
                List.of(new TxInput("btcFeeInput", 1, null), new TxInput("bondAfter", 0, null)),
                List.of(output(0, BOND, "spendAfter", null),
                        output(1, 10_000, "spendAfter", null))));
        assertEquals(ACTIVATION_HEIGHT, getTx("spendAfter").getBlockHeight());
        assertAllBurnt("spendAfter", BOND);
        assertEquals(BondState.ILLEGALLY_SPENT, bondState("bondAfter"));
    }

    @Test
    public void anUnlockTxBelowTheActivationHeightKeepsItsBondAboveIt() {
        // The lockup input has the second index, which marks a burnt lockup output from the activation height on.
        addBondsBelowActivationHeight();
        parseBlock(rawTx("unlockBefore",
                List.of(new TxInput("btcFeeInput", 0, null), new TxInput("bondBefore", 0, null)),
                List.of(output(0, BOND, "unlockBefore", null))));
        assertEquals(ACTIVATION_HEIGHT - 1, getTx("unlockBefore").getBlockHeight());

        parseBlock();
        parseBlock();

        assertTrue(daoStateService.getChainHeight() > ACTIVATION_HEIGHT);
        assertFalse(daoStateService.isLockupOutputBurntByUnlockTx(lockupOutput("bondBefore")));
        Bond<Reputation> bond = bond("bondBefore");
        assertEquals(BondState.UNLOCKING, bond.getBondState());
        assertEquals("unlockBefore", bond.getUnlockTxId());
    }

    @Test
    public void belowTheActivationHeightAnUnlockOutputSpentBeforeItsUnlockHeightMakesTheTxInvalid() {
        startChainAt(ACTIVATION_HEIGHT - 7);
        addOutputs();
        addUnlockingOutput();

        parseBlock(rawTx("spendTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("unlockingTx", 0, null)),
                List.of(output(0, BOND, "spendTx", null))));

        assertEquals(ACTIVATION_HEIGHT - 1, getTx("spendTx").getBlockHeight());
        assertAllBurnt("spendTx", BOND + UNLOCKING_BOND);
    }

    @Test
    public void belowHardFork3BurntBondValueMakesATxWithTheShapeOfAnUnlockTxInvalid() {
        // Below hard fork 3 a spend of a lockup output which is no unlock tx is not invalid by itself, so only the
        // burnt bond value makes this tx invalid.
        int hardFork3Height = DaoHardFork.getHardFork3ActivationHeight();
        startChainAt(hardFork3Height - 8);
        addOutputs();
        addUnlockingOutput();

        parseBlock(rawTx("spendTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("unlockingTx", 0, null)),
                List.of(output(0, BOND, "spendTx", null))));

        assertTrue(getTx("spendTx").getBlockHeight() < hardFork3Height);
        // Below hard fork 3 the recorded burnt BSQ omits the unlock output which was spent before its unlock height.
        assertAllBurnt("spendTx", BOND);
    }

    @Test
    public void anAdditionalBsqInputIsBurntAndTheBondIsUnlocked() {
        int unlockHeight = nextHeight;
        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("fundingTx", 2, null)),
                List.of(output(0, BOND, "unlockTx", null),
                        output(1, 10_000, "unlockTx", null))));

        assertUnlocked("unlockTx", BOND, PLAIN_BSQ);
        Tx unlockTx = getTx("unlockTx");
        assertEquals(PLAIN_BSQ, unlockTx.getBurntFee());
        assertEquals(unlockHeight + LOCK_TIME, unlockTx.getUnlockBlockHeight());
        assertFalse(daoStateService.isUnspent(new TxOutputKey("fundingTx", 2)));
        assertFalse(daoStateService.isTxOutputSpendable(new TxOutputKey("unlockTx", 0)));
        // The bond stays confiscatable until the lock time is over, as after any other unlock.
        assertConfiscationTakesUnlockOutput("bondTx", "unlockTx");
    }

    @Test
    public void noOutputAfterTheUnlockOutputTakesTheAdditionalBsq() {
        // The second output is the BTC change of the wallet. The additional BSQ covers its value, so the general rule
        // for BSQ outputs would make it BSQ.
        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("fundingTx", 2, null)),
                List.of(output(0, BOND, "unlockTx", null),
                        output(1, PLAIN_BSQ, "unlockTx", null))));

        assertUnlocked("unlockTx", BOND, PLAIN_BSQ);
    }

    @Test
    public void aBtcInputBeforeTheLockupInputMakesTheSpendInvalid() {
        parseBlock(rawTx("spendTx",
                List.of(new TxInput("btcFeeInput", 0, null),
                        new TxInput("bondTx", 0, null),
                        new TxInput("fundingTx", 2, null)),
                List.of(output(0, BOND, "spendTx", null),
                        output(1, 10_000, "spendTx", null))));

        assertAllBurnt("spendTx", BOND + PLAIN_BSQ);
        assertEquals(BondState.ILLEGALLY_SPENT, bondState("bondTx"));
    }

    @Test
    public void aFurtherLockupOutputIsBurntAndNotUnlocked() {
        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("otherBondTx", 0, null)),
                List.of(output(0, BOND, "unlockTx", null))));

        assertUnlocked("unlockTx", BOND, OTHER_BOND);
        assertFalse(daoStateService.isUnspent(new TxOutputKey("otherBondTx", 0)));
        assertFalse(daoStateService.isLockupOutputBurntByUnlockTx(lockupOutput("bondTx")));
        assertTrue(daoStateService.isLockupOutputBurntByUnlockTx(lockupOutput("otherBondTx")));
        assertEquals("unlockTx", daoStateService.getUnlockTxFromLockupTxId("bondTx").orElseThrow().getId());
        assertTrue(daoStateService.getUnlockTxFromLockupTxId("otherBondTx").isEmpty());

        Bond<Reputation> unlockedBond = bond("bondTx");
        assertEquals(BondState.UNLOCKING, unlockedBond.getBondState());
        assertEquals("unlockTx", unlockedBond.getUnlockTxId());
        // The unlock output belongs to the other bond. This one is gone and must not count as active. Only one bond
        // may carry the id of an unlock tx, as consumers look up the bond by it.
        Bond<Reputation> burntBond = bond("otherBondTx");
        assertEquals(BondState.ILLEGALLY_SPENT, burntBond.getBondState());
        assertNull(burntBond.getUnlockTxId());
        assertFalse(burntBond.isActive());
    }

    @Test
    public void theLockTimeOfTheFirstInputAppliesAndNotAShorterOneOfAFurtherLockupOutput() {
        int unlockHeight = nextHeight;
        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("otherBondTx", 0, null)),
                List.of(output(0, BOND, "unlockTx", null))));

        assertEquals(unlockHeight + LOCK_TIME, getTx("unlockTx").getUnlockBlockHeight());
        for (int i = 0; i <= SHORT_LOCK_TIME; i++) {
            parseBlock();
        }
        assertTrue(daoStateService.getChainHeight() > unlockHeight + SHORT_LOCK_TIME);
        assertFalse(daoStateService.isTxOutputSpendable(new TxOutputKey("unlockTx", 0)));
    }

    @Test
    public void aConfiscationOfABondWhichAnUnlockTxBurntIsNotRecorded() {
        // The bond with the short lock time is unlocked, the other one is burnt.
        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("otherBondTx", 0, null), new TxInput("bondTx", 0, null)),
                List.of(output(0, OTHER_BOND, "unlockTx", null))));
        assertUnlocked("unlockTx", OTHER_BOND, BOND, SHORT_LOCK_TIME);

        // The burnt collateral is destroyed already and counts as burnt BSQ. Its confiscation is a no-op which is not
        // recorded, so the bond is not reported as confiscated as well. The unlock output belongs to the other bond.
        assertFalse(canConfiscate("bondTx"));
        assertEquals(BondState.ILLEGALLY_SPENT, bondState("bondTx"));
        assertEquals(0, daoStateService.getTotalAmountOfConfiscatedTxOutputs());
        assertFalse(daoStateService.isConfiscatedOutput(new TxOutputKey("unlockTx", 0)));

        // After the lock time the owner gets the unlocked bond back as BSQ.
        parseBlock();
        assertTrue(daoStateService.isTxOutputSpendable(new TxOutputKey("unlockTx", 0)));
        parseBlock(rawTx("spendTx",
                List.of(new TxInput("unlockTx", 0, null)),
                List.of(output(0, OTHER_BOND, "spendTx", null))));
        Tx spendTx = getTx("spendTx");
        assertEquals(TxType.TRANSFER_BSQ, spendTx.getTxType());
        assertEquals(TxOutputType.BSQ_OUTPUT, spendTx.getTxOutputs().get(0).getTxOutputType());
        assertEquals(0, spendTx.getBurntBsq());
    }

    @Test
    public void theUnlockedBondStaysConfiscatableAfterItBurntAFurtherLockupOutput() {
        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("otherBondTx", 0, null)),
                List.of(output(0, BOND, "unlockTx", null))));

        assertConfiscationTakesUnlockOutput("bondTx", "unlockTx");
        assertEquals(BondState.ILLEGALLY_SPENT, bondState("otherBondTx"));
    }

    @Test
    public void aConfiscationTakesTheUnlockOutputOfAnUnlockTxWithABtcInput() {
        // The canonical shape: the lockup input, a BTC input for the miner fee and a BTC change output
        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("otherBondTx", 0, null), new TxInput("btcFeeInput", 0, null)),
                List.of(output(0, OTHER_BOND, "unlockTx", null),
                        output(1, 10_000, "unlockTx", null))));
        assertUnlocked("unlockTx", OTHER_BOND, 0, SHORT_LOCK_TIME);

        assertConfiscationTakesUnlockOutput("otherBondTx", "unlockTx");

        // After the lock time a spend of the confiscated output carries no BSQ, so it is no BSQ tx, and the wallet
        // must not take the output as spendable BSQ.
        parseBlock();
        assertTrue(daoStateService.getChainHeight() >= getTx("unlockTx").getUnlockBlockHeight());
        assertFalse(daoStateService.isTxOutputSpendable(new TxOutputKey("unlockTx", 0)));
        parseBlock(rawTx("spendTx",
                List.of(new TxInput("unlockTx", 0, null)),
                List.of(output(0, OTHER_BOND, "spendTx", null))));
        assertTrue(daoStateService.getTx("spendTx").isEmpty());
    }

    @Test
    public void anUnlockOutputSpentBeforeItsUnlockHeightIsBurntAsAdditionalInput() {
        addUnlockingOutput();

        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("unlockingTx", 0, null)),
                List.of(output(0, BOND, "unlockTx", null))));

        assertUnlocked("unlockTx", BOND, UNLOCKING_BOND);
        assertFalse(daoStateService.isUnspent(new TxOutputKey("unlockingTx", 0)));
    }

    @Test
    public void allAdditionalInputsAreBurntTogether() {
        addUnlockingOutput();

        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("bondTx", 0, null),
                        new TxInput("fundingTx", 2, null),
                        new TxInput("otherBondTx", 0, null),
                        new TxInput("unlockingTx", 0, null),
                        new TxInput("btcFeeInput", 0, null)),
                List.of(output(0, BOND, "unlockTx", null),
                        output(1, 10_000, "unlockTx", null))));

        assertUnlocked("unlockTx", BOND, PLAIN_BSQ + OTHER_BOND + UNLOCKING_BOND);
    }

    @Test
    public void onlyAnUnlockTxKeepsItsTypeWithAnUnlockOutputSpentBeforeItsUnlockHeight() {
        addUnlockingOutput();

        parseBlock(rawTx("transferTx",
                List.of(new TxInput("fundingTx", 2, null), new TxInput("unlockingTx", 0, null)),
                List.of(output(0, PLAIN_BSQ, "transferTx", null))));

        assertAllBurnt("transferTx", PLAIN_BSQ + UNLOCKING_BOND);
    }

    @Test
    public void aBsqInputBeforeTheLockupInputMakesTheSpendInvalid() {
        // A lockup output at a later input does not make the tx an unlock tx of it, even if the first output has its
        // value.
        parseBlock(rawTx("transferTx",
                List.of(new TxInput("fundingTx", 2, null), new TxInput("bondTx", 0, null)),
                List.of(output(0, BOND, "transferTx", null),
                        output(1, PLAIN_BSQ, "transferTx", null))));

        assertAllBurnt("transferTx", BOND + PLAIN_BSQ);
        assertEquals(BondState.ILLEGALLY_SPENT, bondState("bondTx"));
    }

    @Test
    public void onlyTheLockupOutputOfTheFirstInputCanBeUnlocked() {
        parseBlock(rawTx("spendTx",
                List.of(new TxInput("otherBondTx", 0, null), new TxInput("bondTx", 0, null)),
                List.of(output(0, BOND, "spendTx", null))));

        assertAllBurnt("spendTx", BOND + OTHER_BOND);
        // An invalid tx is no unlock tx. Both bonds end as illegally spent.
        assertFalse(daoStateService.isLockupOutputBurntByUnlockTx(lockupOutput("bondTx")));
        assertEquals(BondState.ILLEGALLY_SPENT, bondState("bondTx"));
        assertEquals(BondState.ILLEGALLY_SPENT, bondState("otherBondTx"));
        assertFalse(canConfiscate("bondTx"));
    }

    @Test
    public void anUnlockOutputSpentBeforeItsUnlockHeightAtTheFirstInputMakesTheSpendInvalid() {
        addUnlockingOutput();

        parseBlock(rawTx("spendTx",
                List.of(new TxInput("unlockingTx", 0, null), new TxInput("bondTx", 0, null)),
                List.of(output(0, BOND, "spendTx", null))));

        assertAllBurnt("spendTx", BOND + UNLOCKING_BOND);
    }

    @Test
    public void aBsqInputWithoutValueBeforeTheLockupInputMakesTheSpendInvalid() {
        // The index of the input decides, not whether an earlier input carries BSQ value.
        parseBlock(rawTx("spendTx",
                List.of(new TxInput("fundingTx", 5, null),
                        new TxInput("bondTx", 0, null),
                        new TxInput("fundingTx", 2, null)),
                List.of(output(0, BOND, "spendTx", null))));

        assertAllBurnt("spendTx", BOND + PLAIN_BSQ);
        assertEquals(BondState.ILLEGALLY_SPENT, bondState("bondTx"));
    }

    @Test
    public void aConfiscatedLockupOutputAmongTheOtherInputsStaysConfiscated() {
        // The parser gives a confiscated lockup output no BSQ and leaves it unspent, so the unlock tx does not burn it.
        assertTrue(canConfiscate("otherBondTx"));

        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("bondTx", 0, null),
                        new TxInput("otherBondTx", 0, null),
                        new TxInput("fundingTx", 2, null)),
                List.of(output(0, BOND, "unlockTx", null))));

        assertUnlocked("unlockTx", BOND, PLAIN_BSQ);
        assertTrue(daoStateService.isUnspent(new TxOutputKey("otherBondTx", 0)));
        assertFalse(daoStateService.isLockupOutputBurntByUnlockTx(lockupOutput("otherBondTx")));
        assertEquals(BondState.CONFISCATED, bondState("otherBondTx"));
        assertEquals(BondState.UNLOCKING, bondState("bondTx"));
        assertConfiscationTakesUnlockOutput("bondTx", "unlockTx");

        // The history audit counts the confiscated lockup output neither as spent nor as burnt
        protobuf.BaseTx unlockTx = getTx("unlockTx").toProtoMessage();
        Set<String> lockupOutputKeys = Set.of("bondTx:0", "otherBondTx:0");
        Map<String, protobuf.SpentInfo> spentInfoByOutputKey = Map.of("bondTx:0",
                daoStateService.getSpentInfo(lockupOutput("bondTx")).orElseThrow().toProtoMessage());
        assertEquals(List.of("bondTx:0"), UnlockTxAudit.spentLockupOutputKeys(unlockTx, lockupOutputKeys,
                List.of("otherBondTx"), spentInfoByOutputKey));
        assertEquals(PLAIN_BSQ, historyAuditOf("unlockTx", unlockTx));
        // A lockup output without spend record which is not confiscated is reported
        assertThrows(AssertionError.class, () -> UnlockTxAudit.spentLockupOutputKeys(unlockTx, lockupOutputKeys,
                List.of(), spentInfoByOutputKey));
    }

    @Test
    public void aConfiscatedLockupOutputAtTheFirstInputDoesNotStandInForTheLockupInput() {
        // The first input does not spend the lockup output of the bond, so the tx is no unlock tx.
        assertTrue(canConfiscate("otherBondTx"));

        parseBlock(rawTx("spendTx",
                List.of(new TxInput("otherBondTx", 0, null), new TxInput("bondTx", 0, null)),
                List.of(output(0, BOND, "spendTx", null))));

        assertAllBurnt("spendTx", BOND);
        assertEquals(BondState.ILLEGALLY_SPENT, bondState("bondTx"));
        assertEquals(BondState.CONFISCATED, bondState("otherBondTx"));
    }

    @Test
    public void belowTheActivationHeightAFurtherLockupOutputMakesTheTxInvalidEvenWithoutValue() {
        // The first output carries the whole BSQ input value here, so only the number of lockup inputs decides.
        startChainAt(ACTIVATION_HEIGHT - 5);
        parseBlock(rawTx("fundingTx",
                List.of(new TxInput(GENESIS_TX_ID, 0, null)),
                List.of(output(0, BOND, "fundingTx", null),
                        output(1, GENESIS_SUPPLY - BOND, "fundingTx", null))));
        addLockupTx("bondTx", new TxInput("fundingTx", 0, null), BOND, BOND, LOCK_TIME);
        addLockupTx("emptyBondTx", new TxInput("fundingTx", 1, null), GENESIS_SUPPLY - BOND, 0, LOCK_TIME);

        parseBlock(rawTx("spendTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("emptyBondTx", 0, null)),
                List.of(output(0, BOND, "spendTx", null))));

        assertEquals(ACTIVATION_HEIGHT - 1, getTx("spendTx").getBlockHeight());
        assertAllBurnt("spendTx", BOND);
    }

    @Test
    public void aFurtherLockupOutputWithoutValueEndsItsBondAsAnyOtherBurntOne() {
        addLockupOutputWithoutValue();

        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("emptyBondTx", 0, null)),
                List.of(output(0, BOND, "unlockTx", null))));

        assertUnlocked("unlockTx", BOND, 0);
        assertEquals(BondState.UNLOCKING, bondState("bondTx"));
        // No BSQ is burnt, but the lockup output is spent and its bond has no unlock tx.
        assertTrue(daoStateService.isLockupOutputBurntByUnlockTx(lockupOutput("emptyBondTx")));
        Bond<Reputation> burntBond = bond("emptyBondTx");
        assertEquals(BondState.ILLEGALLY_SPENT, burntBond.getBondState());
        assertNull(burntBond.getUnlockTxId());
        assertFalse(canConfiscate("emptyBondTx"));
    }

    @Test
    public void aLockupOutputWithoutValueAtTheFirstInputIsUnlockedAsAnyOther() {
        addLockupOutputWithoutValue();

        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("emptyBondTx", 0, null), new TxInput("fundingTx", 2, null)),
                List.of(output(0, 0, "unlockTx", null),
                        output(1, 10_000, "unlockTx", null))));

        assertUnlocked("unlockTx", 0, PLAIN_BSQ);
        assertEquals(BondState.UNLOCKING, bondState("emptyBondTx"));
    }

    @Test
    public void aFirstOutputBelowTheLockupValueStaysInvalid() {
        // The shape in which a part of the collateral would leave the lock
        parseBlock(rawTx("spendTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("fundingTx", 2, null)),
                List.of(output(0, BOND - 1, "spendTx", null),
                        output(1, 1, "spendTx", null))));

        assertAllBurnt("spendTx", BOND + PLAIN_BSQ);
    }

    @Test
    public void aFirstOutputAboveTheLockupValueStaysInvalid() {
        parseBlock(rawTx("spendTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("fundingTx", 2, null)),
                List.of(output(0, BOND + PLAIN_BSQ, "spendTx", null))));

        assertAllBurnt("spendTx", BOND + PLAIN_BSQ);
    }

    @Test
    public void anOpReturnStillMakesTheSpendInvalid() throws IOException {
        parseBlock(rawTx("spendTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("fundingTx", 2, null)),
                List.of(output(0, BOND, "spendTx", null),
                        output(1, 0, "spendTx", lockupOpReturn()))));

        assertAllBurnt("spendTx", BOND + PLAIN_BSQ);
    }

    @Test
    public void anOpReturnWithoutDaoPayloadStillMakesTheSpendInvalid() {
        parseBlock(rawTx("spendTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("fundingTx", 2, null)),
                List.of(output(0, BOND, "spendTx", null),
                        output(1, 0, "spendTx", new byte[]{1, 2, 3}))));

        assertAllBurnt("spendTx", BOND + PLAIN_BSQ);
    }

    @Test
    public void anUnlockWithoutAdditionalBsqInputsIsUnaffected() {
        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("btcFeeInput", 0, null)),
                List.of(output(0, BOND, "unlockTx", null),
                        output(1, 10_000, "unlockTx", null))));

        assertUnlocked("unlockTx", BOND, 0);
        assertEquals(BondState.UNLOCKING, bondState("bondTx"));
    }

    // The audit of the bundled mainnet history states the rule independently of the parser. It must accept the unlock
    // txs which the parser accepts on either side of the activation height, and no other spend of a lockup output.
    @Test
    public void theHistoryAuditAcceptsAnUnlockTxWhichBurntItsOtherInputs() {
        addUnlockingOutput();
        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("bondTx", 0, null),
                        new TxInput("fundingTx", 2, null),
                        new TxInput("otherBondTx", 0, null),
                        new TxInput("unlockingTx", 0, null),
                        new TxInput("btcFeeInput", 0, null)),
                List.of(output(0, BOND, "unlockTx", null),
                        output(1, 10_000, "unlockTx", null))));
        long burnt = PLAIN_BSQ + OTHER_BOND + UNLOCKING_BOND;
        assertUnlocked("unlockTx", BOND, burnt);

        assertEquals(burnt, historyAuditOf("unlockTx", getTx("unlockTx").toProtoMessage()));

        // The audit computes the burnt BSQ from the inputs and does not take it from the tx
        protobuf.BaseTx.Builder withOtherBurntBsq = getTx("unlockTx").toProtoMessage().toBuilder();
        withOtherBurntBsq.getTxBuilder().setBurntBsq(burnt - 1);
        assertThrows(AssertionError.class, () -> historyAuditOf("unlockTx", withOtherBurntBsq.build()));
    }

    @Test
    public void theHistoryAuditAcceptsAnUnlockTxWithoutBsqInOtherInputsOnBothSidesOfTheActivationHeight() {
        addBondsBelowActivationHeight();

        parseBlock(rawTx("unlockBefore",
                List.of(new TxInput("bondBefore", 0, null), new TxInput("btcFeeInput", 0, null)),
                List.of(output(0, BOND, "unlockBefore", null))));
        assertEquals(ACTIVATION_HEIGHT - 1, getTx("unlockBefore").getBlockHeight());
        assertEquals(0, historyAuditOf("unlockBefore", getTx("unlockBefore").toProtoMessage()));

        parseBlock(rawTx("unlockAfter",
                List.of(new TxInput("bondAfter", 0, null), new TxInput("btcFeeInput", 1, null)),
                List.of(output(0, BOND, "unlockAfter", null))));
        assertEquals(ACTIVATION_HEIGHT, getTx("unlockAfter").getBlockHeight());
        assertEquals(0, historyAuditOf("unlockAfter", getTx("unlockAfter").toProtoMessage()));
    }

    @Test
    public void theHistoryAuditRejectsASpendOfALockupOutputWhichIsNoUnlockTx() {
        addBondsBelowActivationHeight();

        // Below the activation height BSQ in another input makes the tx invalid
        parseBlock(rawTx("spendBefore",
                List.of(new TxInput("bondBefore", 0, null), new TxInput("fundingTx", 2, null)),
                List.of(output(0, BOND, "spendBefore", null))));
        assertEquals(ACTIVATION_HEIGHT - 1, getTx("spendBefore").getBlockHeight());
        assertAllBurnt("spendBefore", BOND + PLAIN_BSQ);
        assertThrows(AssertionError.class,
                () -> historyAuditOf("spendBefore", getTx("spendBefore").toProtoMessage()));

        // From the activation height on the first input must spend the lockup output
        parseBlock(rawTx("spendAfter",
                List.of(new TxInput("btcFeeInput", 0, null), new TxInput("bondAfter", 0, null)),
                List.of(output(0, BOND, "spendAfter", null))));
        assertEquals(ACTIVATION_HEIGHT, getTx("spendAfter").getBlockHeight());
        assertAllBurnt("spendAfter", BOND);
        assertThrows(AssertionError.class,
                () -> historyAuditOf("spendAfter", getTx("spendAfter").toProtoMessage()));
    }

    @Test
    public void theHistoryAuditReportsAnUnlockTxWhichDoesNotSpendTheLockupOutputWithItsFirstInput() {
        addBondsBelowActivationHeight();

        // Valid below the activation height, but the wallet does not build it, so the audit reports it
        parseBlock(rawTx("unlockBefore",
                List.of(new TxInput("btcFeeInput", 0, null), new TxInput("bondBefore", 0, null)),
                List.of(output(0, BOND, "unlockBefore", null))));
        assertEquals(ACTIVATION_HEIGHT - 1, getTx("unlockBefore").getBlockHeight());
        assertUnlocked("unlockBefore", BOND, 0);

        assertThrows(AssertionError.class,
                () -> historyAuditOf("unlockBefore", getTx("unlockBefore").toProtoMessage()));
    }

    @Test
    public void theHistoryAuditRejectsBelowTheActivationHeightWhatTheRuleAcceptsFromItOn() {
        parseBlock(rawTx("unlockTx",
                List.of(new TxInput("bondTx", 0, null), new TxInput("fundingTx", 2, null)),
                List.of(output(0, BOND, "unlockTx", null))));
        assertUnlocked("unlockTx", BOND, PLAIN_BSQ);
        protobuf.BaseTx unlockTx = getTx("unlockTx").toProtoMessage();
        assertEquals(PLAIN_BSQ, historyAuditOf("unlockTx", unlockTx));

        protobuf.BaseTx sameTxBelowTheHeight = unlockTx.toBuilder().setBlockHeight(ACTIVATION_HEIGHT - 1).build();
        assertThrows(AssertionError.class, () -> historyAuditOf("unlockTx", sameTxBelowTheHeight));
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Helpers
    ///////////////////////////////////////////////////////////////////////////////////////////

    // One contiguous chain up to the block before the activation height. bondBefore:0 and bondAfter:0 are lockup
    // outputs, fundingTx:2 and fundingTx:3 are plain BSQ outputs. The next block has the height ACTIVATION_HEIGHT - 1,
    // so the same tx shape can follow on either side of the activation height.
    private void addBondsBelowActivationHeight() {
        startChainAt(ACTIVATION_HEIGHT - 5);
        parseBlock(rawTx("fundingTx",
                List.of(new TxInput(GENESIS_TX_ID, 0, null)),
                List.of(output(0, BOND, "fundingTx", null),
                        output(1, BOND, "fundingTx", null),
                        output(2, PLAIN_BSQ, "fundingTx", null),
                        output(3, PLAIN_BSQ, "fundingTx", null))));
        addLockupTx("bondBefore", new TxInput("fundingTx", 0, null), BOND, BOND, LOCK_TIME);
        addLockupTx("bondAfter", new TxInput("fundingTx", 1, null), BOND, BOND, LOCK_TIME);
    }

    private void addLockupTx(String txId, TxInput input, long inputValue, long amount, int lockTime) {
        List<RawTxOutput> outputs = new ArrayList<>();
        outputs.add(output(0, amount, txId, null));
        if (inputValue > amount) {
            outputs.add(output(1, inputValue - amount, txId, null));
        }
        outputs.add(output(outputs.size(), 0, txId, lockupOpReturn(lockTime)));
        parseBlock(rawTx(txId, List.of(input), outputs));
        assertEquals(TxType.LOCKUP, getTx(txId).getTxType());
        assertEquals(TxOutputType.LOCKUP_OUTPUT, lockupOutput(txId).getTxOutputType());
    }

    // emptyBondTx:0 is a lockup output without value
    private void addLockupOutputWithoutValue() {
        addLockupTx("emptyBondTx", new TxInput("fundingTx", 6, null), REST, 0, LOCK_TIME);
        assertEquals(0, lockupOutput("emptyBondTx").getValue());
    }

    // unlockingTx:0 is the unlock output of a third bond, whose lock time is not over
    private void addUnlockingOutput() {
        addLockupTx("thirdBondTx", new TxInput("fundingTx", 4, null), UNLOCKING_BOND, UNLOCKING_BOND, LOCK_TIME);
        parseBlock(rawTx("unlockingTx",
                List.of(new TxInput("thirdBondTx", 0, null)),
                List.of(output(0, UNLOCKING_BOND, "unlockingTx", null))));
        assertEquals(TxType.UNLOCK, getTx("unlockingTx").getTxType());
        assertFalse(daoStateService.isTxOutputSpendable(new TxOutputKey("unlockingTx", 0)));
    }

    private static byte[] lockupOpReturn(int lockTime) {
        try {
            return BondConsensus.getLockupOpReturnData(lockTime, LockupReason.REPUTATION, new byte[20]);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private TxOutput lockupOutput(String lockupTxId) {
        return getTx(lockupTxId).getTxOutputs().get(0);
    }

    private Bond<Reputation> bond(String lockupTxId) {
        Bond<Reputation> bond = new Bond<>(new Reputation(new byte[20])) {
        };
        BondRepository.applyBondState(daoStateService, bond, getTx(lockupTxId), lockupOutput(lockupTxId));
        return bond;
    }

    private BondState bondState(String lockupTxId) {
        return bond(lockupTxId).getBondState();
    }

    // Applies the check of the audit of the bundled mainnet history to the tx, with the data of the DAO state which
    // that audit reads from the bundled resources. Returns the burnt BSQ of the inputs after the first one.
    private long historyAuditOf(String txId, protobuf.BaseTx auditedTx) {
        Set<String> lockupOutputKeys = new HashSet<>();
        List<String> confiscatedLockupTxIds = new ArrayList<>();
        Map<String, Long> spentOutputValueByOutputKey = new HashMap<>();
        Map<String, protobuf.SpentInfo> spentInfoByOutputKey = new HashMap<>();
        for (TxInput input : getTx(txId).getTxInputs()) {
            daoStateService.getTx(input.getConnectedTxOutputTxId())
                    .map(connectedTx -> connectedTx.getTxOutputs().get(input.getConnectedTxOutputIndex()))
                    .ifPresent(connectedOutput -> {
                        String outputKey = connectedOutput.getKey().toString();
                        if (connectedOutput.getTxOutputType() == TxOutputType.LOCKUP_OUTPUT) {
                            lockupOutputKeys.add(outputKey);
                            if (daoStateService.isConfiscatedLockupTxOutput(connectedOutput.getTxId())) {
                                confiscatedLockupTxIds.add(connectedOutput.getTxId());
                            }
                        }
                        daoStateService.getSpentInfo(connectedOutput).ifPresent(spentInfo -> {
                            spentOutputValueByOutputKey.put(outputKey, connectedOutput.getValue());
                            spentInfoByOutputKey.put(outputKey, spentInfo.toProtoMessage());
                        });
                    });
        }
        List<String> spentLockupOutputKeys = UnlockTxAudit.spentLockupOutputKeys(auditedTx, lockupOutputKeys,
                confiscatedLockupTxIds, spentInfoByOutputKey);
        return UnlockTxAudit.assertUnlockTx(auditedTx, spentLockupOutputKeys, spentOutputValueByOutputKey,
                spentInfoByOutputKey);
    }

    private static int heightConstant(String name) throws ReflectiveOperationException {
        Field field = DaoHardFork.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.getInt(null);
    }

    // A recorded confiscation alone does not show that the collateral is taken. The unlock output must be confiscated.
    private void assertConfiscationTakesUnlockOutput(String lockupTxId, String unlockTxId) {
        assertTrue(canConfiscate(lockupTxId));
        assertTrue(daoStateService.isConfiscatedOutput(new TxOutputKey(unlockTxId, 0)));
        assertEquals(BondState.CONFISCATED, bondState(lockupTxId));
    }

    private void assertUnlocked(String txId, long expectedUnlocked, long expectedBurnt) {
        assertUnlocked(txId, expectedUnlocked, expectedBurnt, LOCK_TIME);
    }

    private void assertUnlocked(String txId, long expectedUnlocked, long expectedBurnt, int expectedLockTime) {
        Tx tx = getTx(txId);
        assertEquals(TxType.UNLOCK, tx.getTxType());
        assertEquals(expectedBurnt, tx.getBurntBsq());
        assertEquals(tx.getBlockHeight() + expectedLockTime, tx.getUnlockBlockHeight());
        TxOutput unlockOutput = tx.getTxOutputs().get(0);
        assertEquals(TxOutputType.UNLOCK_OUTPUT, unlockOutput.getTxOutputType());
        assertEquals(expectedUnlocked, unlockOutput.getValue());
        assertTrue(daoStateService.isUnspent(unlockOutput.getKey()));
        tx.getTxOutputs().stream()
                .skip(1)
                .forEach(txOutput -> {
                    assertEquals(TxOutputType.BTC_OUTPUT, txOutput.getTxOutputType(),
                            "output " + txOutput.getIndex() + " took BSQ of an additional input");
                    assertFalse(daoStateService.isUnspent(txOutput.getKey()));
                });
    }

    private void assertAllBurnt(String txId, long expectedBurnt) {
        Tx tx = getTx(txId);
        assertEquals(TxType.INVALID, tx.getTxType());
        assertEquals(expectedBurnt, tx.getBurntBsq());
        tx.getTxOutputs().stream()
                .filter(txOutput -> txOutput.getValue() > 0)
                .forEach(txOutput -> {
                    assertEquals(TxOutputType.BTC_OUTPUT, txOutput.getTxOutputType(),
                            "output " + txOutput.getIndex() + " survived as BSQ");
                    assertFalse(daoStateService.isUnspent(txOutput.getKey()));
                });
    }
}
