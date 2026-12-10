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

package bisq.core.dao;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The check which the audit of the bundled mainnet history applies to a tx which spends a lockup output. It states the
 * rules of docs/specifications/dao/bond-lockup-spend.md for the block height of the tx independently of the parser.
 */
public final class UnlockTxAudit {
    private UnlockTxAudit() {
    }

    /**
     * Asserts that the tx is the unlock tx of the lockup output which its first input spends.
     *
     * @param tx                          The parsed tx
     * @param spentLockupOutputKeys       The lockup outputs which the tx spends, in the order of its inputs
     * @param spentOutputValueByOutputKey The values of the BSQ outputs which the DAO state records as spent
     * @param spentInfoByOutputKey        The spent infos of the DAO state
     * @return The BSQ of the inputs after the first one, which the tx burnt. It is 0 below the activation height of
     * the unlock input rule, where an unlock tx has no such input.
     */
    public static long assertUnlockTx(protobuf.BaseTx tx,
                                      List<String> spentLockupOutputKeys,
                                      Map<String, Long> spentOutputValueByOutputKey,
                                      Map<String, protobuf.SpentInfo> spentInfoByOutputKey) {
        assertFalse(spentLockupOutputKeys.isEmpty(), "transaction spends no lockup output: " + tx.getId());
        String lockupOutputKey = spentLockupOutputKeys.get(0);
        String context = "lockup=" + lockupOutputKey + ", spender=" + tx.getId();

        List<protobuf.TxInput> inputs = tx.getTxInputsList();
        // The wallet builds the unlock tx this way, and the unlock input rule requires it from its activation
        // height on.
        assertEquals(lockupOutputKey, outputKey(inputs.get(0)),
                "unlock does not spend the lockup output with its first input: " + context);

        int bsqInputCount = 0;
        long bsqInputValue = 0;
        for (int inputIndex = 0; inputIndex < inputs.size(); inputIndex++) {
            String connectedOutputKey = outputKey(inputs.get(inputIndex));
            protobuf.SpentInfo spentInfo = spentInfoByOutputKey.get(connectedOutputKey);
            if (spentInfo == null) {
                continue;
            }

            assertEquals(tx.getId(), spentInfo.getTxId(),
                    "connected output has a different DAO spender: " + context);
            assertEquals(inputIndex, spentInfo.getInputIndex(),
                    "DAO spent-info input index mismatch: " + context);
            Long connectedOutputValue = spentOutputValueByOutputKey.get(connectedOutputKey);
            assertNotNull(connectedOutputValue,
                    "BSQ input does not resolve to an earlier bundled output: " + context);
            bsqInputCount++;
            bsqInputValue = Math.addExact(bsqInputValue, connectedOutputValue);
        }

        Long lockupValue = spentOutputValueByOutputKey.get(lockupOutputKey);
        assertNotNull(lockupValue, "the DAO state does not record the lockup output as spent: " + context);
        long otherBsqInputValue = bsqInputValue - lockupValue;
        if (!DaoHardFork.isUnlockInputRuleActivated(tx.getBlockHeight())) {
            assertEquals(1, spentLockupOutputKeys.size(),
                    "transaction spends more than one lockup output: " + context);
            assertEquals(1, bsqInputCount,
                    "unlock below the activation height of the unlock input rule must have exactly one BSQ input: " +
                            context);
        }

        List<protobuf.BaseTxOutput> outputs = tx.getTx().getTxOutputsList();
        assertFalse(outputs.isEmpty(), "unlock has no outputs: " + context);
        for (int outputIndex = 0; outputIndex < outputs.size(); outputIndex++) {
            protobuf.BaseTxOutput output = outputs.get(outputIndex);
            assertEquals(outputIndex, output.getIndex(), "unlock output index/order mismatch: " + context);
            assertTrue(output.hasTxOutput(), "unlock contains an unparsed output: " + context);
            assertTrue(output.getOpReturnData().isEmpty(), "unlock contains OP_RETURN: " + context);
            protobuf.TxOutputType expectedType = outputIndex == 0
                    ? protobuf.TxOutputType.UNLOCK_OUTPUT
                    : protobuf.TxOutputType.BTC_OUTPUT;
            assertEquals(expectedType, output.getTxOutput().getTxOutputType(),
                    "unlock contains an unexpected output type: " + context);
        }

        assertEquals(lockupValue, outputs.get(0).getValue(),
                "unlock output value differs from the lockup value: " + context);
        // The first input goes to the unlock output. All BSQ of the other inputs is burnt, as no other output is BSQ.
        assertEquals(otherBsqInputValue, tx.getTx().getBurntBsq(),
                "unlock does not burn exactly the BSQ of the inputs after the first one: " + context);
        assertEquals(protobuf.TxType.UNLOCK, tx.getTx().getTxType(),
                "unlock shape has a different parsed transaction type: " + context);
        return otherBsqInputValue;
    }

    /**
     * The lockup outputs which the tx spends by the DAO state, in the order of its inputs. A confiscated lockup output
     * stays unspent in the DAO state and carries no BSQ, so an input which spends it does not count. Any other input
     * which spends a lockup output must have a spend record.
     */
    public static List<String> spentLockupOutputKeys(protobuf.BaseTx tx,
                                                     Set<String> lockupOutputKeys,
                                                     Collection<String> confiscatedLockupTxIds,
                                                     Map<String, protobuf.SpentInfo> spentInfoByOutputKey) {
        List<String> spentLockupOutputKeys = new ArrayList<>();
        for (protobuf.TxInput input : tx.getTxInputsList()) {
            String connectedOutputKey = outputKey(input);
            if (!lockupOutputKeys.contains(connectedOutputKey)) {
                continue;
            }
            if (spentInfoByOutputKey.containsKey(connectedOutputKey)) {
                spentLockupOutputKeys.add(connectedOutputKey);
            } else {
                assertTrue(confiscatedLockupTxIds.contains(input.getConnectedTxOutputTxId()),
                        "lockup output is spent without DAO spend record and is not confiscated: lockup=" +
                                connectedOutputKey + ", spender=" + tx.getId());
            }
        }
        return spentLockupOutputKeys;
    }

    public static String outputKey(String txId, int index) {
        return txId + ':' + index;
    }

    private static String outputKey(protobuf.TxInput input) {
        return outputKey(input.getConnectedTxOutputTxId(), input.getConnectedTxOutputIndex());
    }
}
