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
import bisq.core.dao.DaoCheckpointTestFixture;
import bisq.core.dao.DaoKillSwitch;
import bisq.core.dao.state.model.blockchain.TxOutputType;
import bisq.core.dao.state.unconfirmed.UnconfirmedBsqChangeOutputListService;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.Context;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionConfidence;
import org.bitcoinj.params.RegTestParams;
import org.bitcoinj.script.ScriptBuilder;
import org.bitcoinj.script.ScriptChunk;
import org.bitcoinj.script.ScriptOpCodes;
import org.bitcoinj.wallet.Wallet;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BsqSwapBuyerInputSelectionTest {
    @Test
    void swapUsesConfirmedNativeBsqEvenWithLegacyCoinsSelectedForAWithdrawal() throws Exception {
        var params = RegTestParams.get();
        Context.propagate(new Context(params));
        Transaction parent = new Transaction(params);
        parent.addInput(Sha256Hash.ZERO_HASH, 0, ScriptBuilder.createEmpty());
        var legacy = parent.addOutput(Coin.valueOf(100_000), ScriptBuilder.createP2PKHOutputScript(new ECKey()));
        var nativeOutput = parent.addOutput(Coin.valueOf(30_000), ScriptBuilder.createP2WPKHOutputScript(new ECKey()));
        parent.getConfidence().setConfidenceType(TransactionConfidence.ConfidenceType.BUILDING);

        var dao = new DaoCheckpointTestFixture();
        dao.addParsedTx(parent, TxOutputType.BSQ_OUTPUT, TxOutputType.BSQ_OUTPUT);
        var ownChange = mock(UnconfirmedBsqChangeOutputListService.class);
        Transaction pending = new Transaction(params);
        var unconfirmed = pending.addOutput(Coin.valueOf(70_000), ScriptBuilder.createP2WPKHOutputScript(new ECKey()));
        pending.getConfidence().setConfidenceType(TransactionConfidence.ConfidenceType.PENDING);
        pending.getConfidence().setSource(TransactionConfidence.Source.SELF);
        when(ownChange.hasTransactionOutput(unconfirmed)).thenReturn(true);

        var selector = new BsqCoinSelector(dao.daoStateService, dao.monitor, ownChange);
        var candidates = List.of(legacy, nativeOutput, unconfirmed);
        assertEquals(Coin.valueOf(200_000), selector.select(NetworkParameters.MAX_MONEY, candidates).valueGathered);
        selector.setUtxoCandidates(Set.of(legacy));

        var setup = mock(WalletsSetup.class);
        when(setup.getParams()).thenReturn(params);
        var service = new BsqWalletService(setup, selector, mock(NonBsqCoinSelector.class), dao.daoStateService,
                dao.monitor, ownChange, null, null, mock(DaoKillSwitch.class), null);
        service.wallet = mock(Wallet.class);
        when(service.wallet.calculateAllSpendCandidates()).thenReturn(candidates);

        var selected = service.getBuyersBsqInputsForBsqSwapTx(Coin.valueOf(20_000));
        assertEquals(1, selected.first.size());
        assertEquals(nativeOutput.getIndex(), selected.first.get(0).index);
        assertEquals(Coin.valueOf(10_000), selected.second);
        var shortage = assertThrows(InsufficientBsqException.class,
                () -> service.getBuyersBsqInputsForBsqSwapTx(Coin.valueOf(40_000)));
        assertEquals(Coin.valueOf(10_000), shortage.missing);
        assertEquals(nativeOutput.getValue(),
                selector.selectForBsqSwap(NetworkParameters.MAX_MONEY, candidates).valueGathered);
        assertEquals(List.of(legacy), List.copyOf(selector.select(NetworkParameters.MAX_MONEY, candidates).gathered));

        Transaction legacySpend = new Transaction(params);
        legacySpend.addInput(legacy);
        var error = assertThrows(IllegalArgumentException.class,
                () -> service.signBsqSwapTransaction(legacySpend, legacySpend.getInputs()));
        assertEquals("BSQ swap inputs must spend native P2WPKH outputs", error.getMessage());
    }

    @Test
    void nativeWitnessProgramRequiresADirectPushOfTheKeyHash() {
        var script = new ScriptBuilder().smallNum(0)
                .addChunk(new ScriptChunk(ScriptOpCodes.OP_PUSHDATA1, new ECKey().getPubKeyHash()))
                .build();
        var output = new Transaction(RegTestParams.get()).addOutput(Coin.COIN, script);

        assertFalse(WalletUtils.isNativeP2WPKH(output));
    }
}
