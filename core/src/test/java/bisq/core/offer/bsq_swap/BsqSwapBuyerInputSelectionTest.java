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

package bisq.core.offer.bsq_swap;

import bisq.core.btc.exceptions.InsufficientBsqException;
import bisq.core.btc.model.RawTransactionInput;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.dao.DaoFacade;
import bisq.core.filter.FilterPolicyService;
import bisq.core.monetary.Price;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferDirection;
import bisq.core.offer.OfferUtil;
import bisq.core.provider.fee.FeeService;
import bisq.core.trade.TradeManager;

import bisq.common.util.Tuple2;

import org.bitcoinj.core.Coin;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BsqSwapBuyerInputSelectionTest {
    @Test
    void takeRequiresSelectableBsqEvenWhileTheReportedBalanceCoversTheTrade() throws InsufficientBsqException {
        BsqWalletService wallet = mock(BsqWalletService.class);
        when(wallet.getAvailableBalanceForBsqSwap()).thenReturn(Coin.COIN);
        Coin shortage = Coin.valueOf(123);
        when(wallet.getBuyersBsqInputsForBsqSwapTx(any())).thenThrow(new InsufficientBsqException(shortage));
        FeeService feeService = mock(FeeService.class);
        when(feeService.getTxFeePerVbyte()).thenReturn(Coin.SATOSHI);
        BsqSwapTakeOfferModel model = new BsqSwapTakeOfferModel(mock(OfferUtil.class, CALLS_REAL_METHODS),
                mock(BtcWalletService.class), wallet, mock(DaoFacade.class), feeService,
                mock(TradeManager.class), mock(FilterPolicyService.class));
        Offer offer = mock(Offer.class);
        Coin amount = Coin.valueOf(100_000);
        when(offer.getDirection()).thenReturn(OfferDirection.SELL);
        when(offer.getPrice()).thenReturn(Price.valueOf("BSQ", 2_000));
        when(offer.getAmount()).thenReturn(amount);
        when(offer.getMinAmount()).thenReturn(amount);

        model.initWithData(offer);
        model.applyAmount(amount);
        assertEquals(shortage, model.getMissingFundsAsCoin());

        RawTransactionInput input = mock(RawTransactionInput.class);
        doReturn(new Tuple2<>(List.of(input), Coin.ZERO)).when(wallet).getBuyersBsqInputsForBsqSwapTx(any());
        assertFalse(model.hasMissingFunds());
        assertEquals(Coin.ZERO, model.getMissingFundsAsCoin());
    }
}
