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

package bisq.desktop.main.portfolio.pendingtrades.steps.seller;

import bisq.desktop.main.overlays.popups.Popup;
import bisq.desktop.main.portfolio.pendingtrades.PendingTradesDataModel;
import bisq.desktop.main.portfolio.pendingtrades.PendingTradesViewModel;
import bisq.desktop.main.portfolio.pendingtrades.steps.TradeStepView;

import bisq.core.locale.Res;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.bisq_v1.Trade;

import java.lang.reflect.Field;

import java.util.Optional;

import org.mockito.MockedConstruction;

import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class SellerStep3ViewHoldTest {
    // The hold can start while the user reads the popup which asks for the confirmation
    @Test
    void aConfirmationDuringAHoldChangesNothing() throws Exception {
        Res.setup();
        SellerStep3View view = mock(SellerStep3View.class, CALLS_REAL_METHODS);
        PendingTradesDataModel dataModel = mock(PendingTradesDataModel.class);
        PendingTradesViewModel model = mock(PendingTradesViewModel.class);
        Trade trade = mock(Trade.class);
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));
        setField(PendingTradesViewModel.class.getSuperclass().getSuperclass(), model, "dataModel", dataModel);
        setField(TradeStepView.class, view, "model", model);
        setField(TradeStepView.class, view, "trade", trade);

        try (MockedConstruction<Popup> popups =
                     mockConstruction(Popup.class, withSettings().defaultAnswer(RETURNS_SELF))) {
            view.confirmPaymentReceived();

            verify(popups.constructed().get(0)).warning(Res.get("trade.hold.SECURITY_ADVISORY_WAITS"));
        }
        verifyNoInteractions(dataModel);
    }

    private static void setField(Class<?> type, Object target, String name, Object value) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
