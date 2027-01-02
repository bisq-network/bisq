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

package bisq.desktop.main.overlays.notifications;

import bisq.desktop.Navigation;
import bisq.desktop.main.overlays.notifications.NotificationCenter.DismissibleNotification;

import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.support.dispute.mediation.MediationManager;
import bisq.core.support.dispute.refund.RefundManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.user.Preferences;

import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import org.mockito.Answers;
import org.mockito.MockedConstruction;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class NotificationCenterSuspendedAgentTest {
    @Test
    void theUserLearnsThatAMessageOfABannedAgentWaitsAsLongAsItDoes() {
        Res.setup();
        ObservableList<String> heldByMediation = FXCollections.observableArrayList("before-the-start");
        ObservableList<String> heldByArbitration = FXCollections.observableArrayList();
        MediationManager mediationManager = mock(MediationManager.class);
        when(mediationManager.getTradeIdsOfRefusedPeerDisputes()).thenReturn(FXCollections.observableArrayList());
        when(mediationManager.getTradeIdsOfHeldMessages()).thenReturn(heldByMediation);
        RefundManager refundManager = mock(RefundManager.class);
        when(refundManager.getTradeIdsOfRefusedPeerDisputes()).thenReturn(FXCollections.observableArrayList());
        when(refundManager.getTradeIdsOfHeldMessages()).thenReturn(heldByArbitration);
        TradeManager tradeManager = mock(TradeManager.class);
        when(tradeManager.getObservableList()).thenReturn(FXCollections.observableArrayList());
        Trade first = mock(Trade.class);
        Trade second = mock(Trade.class);
        when(tradeManager.getTradeById("before-the-start")).thenReturn(Optional.of(first));
        when(tradeManager.getTradeById("later")).thenReturn(Optional.of(second));
        Preferences preferences = mock(Preferences.class);
        when(preferences.getUseAnimationsProperty()).thenReturn(new SimpleBooleanProperty(false));

        List<BooleanSupplier> canDisplay = new ArrayList<>();
        try (MockedConstruction<DismissibleNotification> notifications = mockConstruction(DismissibleNotification.class,
                withSettings().defaultAnswer(Answers.RETURNS_SELF),
                (notification, context) -> canDisplay.add((BooleanSupplier) context.arguments().get(0)))) {
            new NotificationCenter(tradeManager, mediationManager, refundManager, preferences, mock(Navigation.class),
                    mock(FilterPolicyService.class)).onAllServicesAndViewsInitialized();
            heldByArbitration.add("later");

            assertEquals(2, notifications.constructed().size());
            notifications.constructed().forEach(notification -> {
                verify(notification).message(Res.get("notification.trade.agentMessageHeld"));
                verify(notification).show();
            });
            assertTrue(canDisplay.stream().allMatch(BooleanSupplier::getAsBoolean));

            // The ban of the mediator ends, while the notification can be open or wait for another one
            heldByMediation.remove("before-the-start");

            verify(notifications.constructed().get(0)).discard();
            assertFalse(canDisplay.get(0).getAsBoolean());
            verify(notifications.constructed().get(1), never()).discard();
            assertTrue(canDisplay.get(1).getAsBoolean());
        }
    }
}
