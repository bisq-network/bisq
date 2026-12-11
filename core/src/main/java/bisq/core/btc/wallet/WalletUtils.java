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

import bisq.core.btc.model.RawTransactionInput;

import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionInput;
import org.bitcoinj.core.TransactionOutPoint;
import org.bitcoinj.core.TransactionOutput;
import org.bitcoinj.script.Script;
import org.bitcoinj.script.ScriptPattern;

import java.util.List;

import lombok.extern.slf4j.Slf4j;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;

@Slf4j
public final class WalletUtils {
    private WalletUtils() {
    }

    public static boolean isNativeP2WPKH(TransactionOutput output) {
        Script script = output.getScriptPubKey();
        // A native witness program uses a direct push of the key hash.
        return ScriptPattern.isP2WPKH(script) && script.getChunks().get(1).isShortestPossiblePushData();
    }

    static void checkBsqSwapInputs(List<TransactionInput> inputs) {
        for (TransactionInput input : inputs) {
            TransactionOutput output = checkNotNull(input.getConnectedOutput(), "Missing spent output for BSQ swap input");
            checkArgument(isNativeP2WPKH(output), "BSQ swap inputs must spend native P2WPKH outputs");
        }
    }

    /**
     * Strict P2WPKH check. The Bisq trade-protocol funding path is canonically P2WPKH; any
     * other shape (P2WSH, legacy P2PKH, P2SH-wrapped) is non-canonical for this path.
     */
    public static boolean isP2WPKH(RawTransactionInput rawTransactionInput, NetworkParameters params) {
        try {
            TransactionOutput connectedOutput = getConnectedOutPoint(rawTransactionInput, params).getConnectedOutput();
            if (connectedOutput == null) {
                return false;
            }
            Script scriptPubKey = connectedOutput.getScriptPubKey();
            if (scriptPubKey == null) {
                return false;
            }
            return ScriptPattern.isP2WPKH(scriptPubKey);
        } catch (Exception e) {
            log.error("isP2WPKH check failed", e);
            return false;
        }
    }

    public static TransactionOutPoint getConnectedOutPoint(RawTransactionInput rawTransactionInput,
                                                           NetworkParameters params) {
        return new TransactionOutPoint(params, rawTransactionInput.index,
                new Transaction(params, rawTransactionInput.parentTransaction));
    }
}
