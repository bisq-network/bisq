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

package bisq.desktop.main.portfolio.pendingtrades;

import bisq.desktop.common.model.WithDataModel;
import bisq.desktop.common.view.AbstractView;
import bisq.desktop.main.overlays.popups.Popup;

import bisq.core.locale.Res;
import bisq.core.trade.model.bisq_v1.BuyerAsTakerTrade;
import bisq.core.trade.model.bisq_v1.Contract;
import bisq.core.trade.model.bisq_v1.SellerAsMakerTrade;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;

import org.bitcoinj.core.Transaction;

import java.lang.reflect.Field;

import java.util.List;

import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class PendingTradesViewTest {
    @BeforeAll
    static void setUp() {
        Res.setup();
    }

    // Before the last signature of the buyer, nobody can publish the deposit, so the user can give up the trade without
    // a doubt
    @Test
    void theDetailsSayWhetherThePeerCanPublishTheDeposit() {
        Trade sellerTrade = mock(SellerAsMakerTrade.class);
        ProcessModel processModel = mock(ProcessModel.class);
        when(sellerTrade.getProcessModel()).thenReturn(processModel);
        when(sellerTrade.getErrorMessage()).thenReturn("The reason");
        when(sellerTrade.getDelayedPayoutTxBytes()).thenReturn(new byte[]{1});
        assertDetails("missingDepositTx", sellerTrade);
        when(processModel.getFinalizedDepositTx()).thenReturn(new byte[]{1});
        assertDetails("seller.unpublishedDepositTx", sellerTrade, "The reason");

        Trade buyerTrade = mock(BuyerAsTakerTrade.class);
        when(buyerTrade.getProcessModel()).thenReturn(mock(ProcessModel.class));
        when(buyerTrade.getErrorMessage()).thenReturn("The reason");
        assertDetails("missingDepositTx", buyerTrade);
        when(buyerTrade.getDelayedPayoutTxBytes()).thenReturn(new byte[]{1});
        assertDetails("buyer.unpublishedDepositTx", buyerTrade, "The reason");
    }

    // The end of a hold removes the error, but the open list can still offer the popup
    @Test
    void theDetailsOfATradeWithoutAnErrorHaveNoReason() {
        Trade trade = mock(BuyerAsTakerTrade.class);
        when(trade.getProcessModel()).thenReturn(mock(ProcessModel.class));
        when(trade.getDelayedPayoutTxBytes()).thenReturn(new byte[]{1});

        assertDetails("buyer.unpublishedDepositTx", trade, Res.get("shared.na"));
    }

    // An SPV resync removes the deposit from the wallet
    @Test
    void theDetailsDoNotCallAPublishedDepositUnpublished() {
        for (Trade trade : List.of(mock(SellerAsMakerTrade.class), mock(BuyerAsTakerTrade.class))) {
            ProcessModel processModel = mock(ProcessModel.class);
            when(processModel.getFinalizedDepositTx()).thenReturn(new byte[]{1});
            when(trade.getProcessModel()).thenReturn(processModel);
            when(trade.getDelayedPayoutTxBytes()).thenReturn(new byte[]{1});
            when(trade.isDepositPublished()).thenReturn(true);

            assertDetails("depositTxNotInWallet", trade);
        }
    }

    // The popup offers to move the trade then
    @Test
    void theDetailsNameADeadDepositAlsoIfTheWalletDoesNotKnowIt() throws ReflectiveOperationException {
        Trade trade = mock(SellerAsMakerTrade.class);
        when(trade.getContract()).thenReturn(mock(Contract.class));
        when(trade.getTakerFeeTxId()).thenReturn("fee-tx-id");
        when(trade.isDepositPublished()).thenReturn(true);
        PendingTradesViewModel model = mock(PendingTradesViewModel.class);
        PendingTradesView view = createView(model, mock(PendingTradesDataModel.class));

        assertEquals(Res.get("portfolio.pending.failedTrade.depositTxNotInWallet"), view.getInvalidTradeDetails(trade));

        when(model.isDepositTxProvenDead(trade)).thenReturn(true);
        assertEquals(Res.get("portfolio.pending.failedTrade.depositTxDead"), view.getInvalidTradeDetails(trade));
    }

    @Test
    void aTradeWhoseDepositIsPublishedWhileThePopupIsOpenIsNotMoved() throws ReflectiveOperationException {
        Trade trade = mock(SellerAsMakerTrade.class);
        PendingTradesDataModel dataModel = mock(PendingTradesDataModel.class);
        PendingTradesView view = createView(mock(PendingTradesViewModel.class), dataModel);
        try (MockedConstruction<Popup> popups =
                     mockConstruction(Popup.class, withSettings().defaultAnswer(RETURNS_SELF))) {
            view.onMoveInvalidTradeToFailedTrades(trade);
            ArgumentCaptor<Runnable> userConfirms = ArgumentCaptor.forClass(Runnable.class);
            verify(popups.constructed().get(0)).onAction(userConfirms.capture());
            when(trade.getDepositTx()).thenReturn(mock(Transaction.class));

            userConfirms.getValue().run();

            verify(popups.constructed().get(1))
                    .information(Res.get("portfolio.pending.failedTrade.moveToFailed.stateChanged"));
        }
        verify(dataModel, never()).onMoveInvalidTradeToFailedTrades(any());
    }

    @Test
    void aTradeWhoseDepositDoesNotChangeCanBeMoved() {
        Trade trade = mock(SellerAsMakerTrade.class);
        assertTrue(PendingTradesView.keepsDepositState(trade).getAsBoolean());

        when(trade.getDepositTx()).thenReturn(mock(Transaction.class));
        assertTrue(PendingTradesView.keepsDepositState(trade).getAsBoolean());
    }

    private static PendingTradesView createView(PendingTradesViewModel model, PendingTradesDataModel dataModel)
            throws ReflectiveOperationException {
        setField(WithDataModel.class, model, "dataModel", dataModel);
        PendingTradesView view = mock(PendingTradesView.class, CALLS_REAL_METHODS);
        setField(AbstractView.class, view, "model", model);
        return view;
    }

    private static void setField(Class<?> type, Object target, String name, Object value)
            throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static void assertDetails(String key, Trade trade, Object... arguments) {
        assertEquals(Res.get("portfolio.pending.failedTrade." + key, arguments),
                PendingTradesView.getMissingDepositTxDetails(trade));
    }
}
