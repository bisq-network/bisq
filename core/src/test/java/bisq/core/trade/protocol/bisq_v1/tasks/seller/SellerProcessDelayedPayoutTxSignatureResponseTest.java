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

package bisq.core.trade.protocol.bisq_v1.tasks.seller;

import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.TradeWalletService;
import bisq.core.offer.Offer;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.messages.DelayedPayoutTxSignatureResponse;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.trade.protocol.bisq_v1.model.TradingPeer;

import bisq.common.taskrunner.TaskRunner;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionInput;
import org.bitcoinj.core.TransactionOutPoint;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.script.ScriptBuilder;

import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SellerProcessDelayedPayoutTxSignatureResponseTest {
    // The seller watches the stored transaction, as the buyer can publish it when the seller has failed or restarted
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @SuppressWarnings("unchecked")
    void theSellerStoresTheDepositTxWithAllSignatures(boolean isFiatOffer) throws Exception {
        MainNetParams params = MainNetParams.get();
        Transaction depositTx = new Transaction(params);
        depositTx.addInput(new TransactionInput(params, depositTx, new byte[0],
                new TransactionOutPoint(params, 0, Sha256Hash.of(new byte[]{1}))));
        depositTx.addOutput(Coin.valueOf(10_000), ScriptBuilder.createP2WPKHOutputScript(new ECKey().getPubKeyHash()));

        DelayedPayoutTxSignatureResponse response = mock(DelayedPayoutTxSignatureResponse.class);
        when(response.getDepositTx()).thenReturn(depositTx.bitcoinSerialize());
        when(response.getDelayedPayoutTxBuyerSignature())
                .thenReturn(new ECKey().sign(Sha256Hash.ZERO_HASH).encodeToDER());

        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        when(btcWalletService.getParams()).thenReturn(params);
        TradeWalletService tradeWalletService = mock(TradeWalletService.class);
        TradingPeer tradePeer = mock(TradingPeer.class);
        when(tradePeer.getRawTransactionInputs()).thenReturn(List.of());
        ProcessModel processModel = mock(ProcessModel.class);
        when(processModel.getTradeMessage()).thenReturn(response);
        when(processModel.getBtcWalletService()).thenReturn(btcWalletService);
        when(processModel.getTradeWalletService()).thenReturn(tradeWalletService);
        when(processModel.getTradePeer()).thenReturn(tradePeer);
        when(processModel.getDepositTx()).thenReturn(depositTx);
        when(processModel.getRawTransactionInputs()).thenReturn(List.of());
        TradeManager tradeManager = mock(TradeManager.class);
        when(processModel.getTradeManager()).thenReturn(tradeManager);
        Offer offer = mock(Offer.class);
        when(offer.isFiatOffer()).thenReturn(isFiatOffer);
        Trade trade = mock(Trade.class);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.getOffer()).thenReturn(offer);

        new SellerProcessDelayedPayoutTxSignatureResponse(mock(TaskRunner.class), trade).run();

        var order = inOrder(tradeWalletService, processModel, tradeManager);
        order.verify(tradeWalletService).sellerAddsBuyerWitnessesToDepositTx(any(), any(), any(), any());
        order.verify(processModel).setFinalizedDepositTx(depositTx);
        order.verify(tradeManager, atLeastOnce()).requestPersistence();
    }
}
