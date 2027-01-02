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

package bisq.desktop.main.portfolio.pendingtrades.steps;

import bisq.desktop.main.portfolio.pendingtrades.PendingTradesDataModel;
import bisq.desktop.main.portfolio.pendingtrades.PendingTradesViewModel;
import bisq.desktop.main.portfolio.pendingtrades.TradeStepInfo;

import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.support.dispute.Dispute;
import bisq.core.support.dispute.mediation.MediationManager;
import bisq.core.support.dispute.refund.RefundManager;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.bisq_v1.Trade;

import bisq.network.p2p.P2PService;

import bisq.common.ClockWatcher;

import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.StringProperty;
import javafx.event.ActionEvent;
import javafx.event.EventHandler;

import com.sun.javafx.tk.Toolkit;
import com.sun.javafx.perf.PerformanceTracker;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TradeStepViewRefundClaimTest {
    private MockedStatic<Toolkit> toolkit;

    @BeforeEach
    void setUp() {
        Res.setup();
        // No controls are constructed: only exercise view-state routing with a headless toolkit.
        toolkit = mockStatic(Toolkit.class);
        Toolkit headlessToolkit = mock(Toolkit.class);
        toolkit.when(Toolkit::getToolkit).thenReturn(headlessToolkit);
        when(headlessToolkit.getPerformanceTracker()).thenReturn(mock(PerformanceTracker.class));
    }

    @AfterEach
    void tearDown() {
        toolkit.close();
    }

    @ParameterizedTest
    @EnumSource(value = Trade.DisputeState.class, names = {"REFUND_REQUESTED", "REFUND_REQUEST_STARTED_BY_PEER"})
    void refundStateOffersSignedRequestAction(Trade.DisputeState state) throws Exception {
        Fixture fixture = new Fixture(state);
        fixture.view.updateDisputeState(state);
        fixture.verifySignedRequestAction();
    }

    @ParameterizedTest
    @EnumSource(value = Trade.DisputeState.class, names = {"REFUND_REQUESTED", "REFUND_REQUEST_STARTED_BY_PEER"})
    void mediationRefreshKeepsSignedRequestAction(Trade.DisputeState state) throws Exception {
        Fixture fixture = new Fixture(state);
        fixture.view.updateMediationResultState(true);
        fixture.verifySignedRequestAction();
    }

    @Test
    void theHoldOfTheTradeIsShownUntilItEnds() throws Exception {
        Fixture fixture = new Fixture(Trade.DisputeState.NO_DISPUTE);
        doNothing().when(fixture.view).showHold(anyString());
        when(fixture.trade.getHold()).thenReturn(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));

        fixture.view.updateHold();
        verify(fixture.view).showHold(Res.get("trade.hold.SECURITY_ADVISORY_WAITS"));

        when(fixture.trade.getHold()).thenReturn(Optional.empty());
        fixture.view.updateHold();
        verify(fixture.view).showHold("");
    }

    // The disabled button of a running mediation would leave the trader without a way to the arbitration
    @ParameterizedTest
    @EnumSource(value = Trade.DisputeState.class, names = {"MEDIATION_REQUESTED", "MEDIATION_STARTED_BY_PEER"})
    void aMediationWithABannedMediatorLeadsToTheArbitrationUntilTheBanEnds(Trade.DisputeState state) throws Exception {
        Fixture fixture = new Fixture(state);
        MediationManager mediationManager = mock(MediationManager.class);
        when(mediationManager.findOwnDispute("trade-id")).thenReturn(Optional.of(mock(Dispute.class)));
        setField(fixture.dataModel, "mediationManager", mediationManager);
        doNothing().when(fixture.view).showHold(anyString());
        doNothing().when(fixture.view).showSuspendedAgent(anyString());
        when(fixture.trade.getHold()).thenReturn(Optional.empty());

        when(mediationManager.isAgentSuspended(fixture.trade)).thenReturn(true);
        when(fixture.dataModel.findSuspendedAgentInfo(fixture.trade)).thenReturn(Optional.of("suspended"));
        fixture.view.onPolicyChanged();

        verify(fixture.view).showSuspendedAgent("suspended");
        verify(fixture.info).setState(TradeStepInfo.State.MEDIATOR_SUSPENDED);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<EventHandler<ActionEvent>> action = ArgumentCaptor.forClass(EventHandler.class);
        verify(fixture.info).setOnAction(action.capture());
        action.getValue().handle(new ActionEvent());
        verify(fixture.dataModel).onOpenDispute();

        when(mediationManager.isAgentSuspended(fixture.trade)).thenReturn(false);
        when(fixture.dataModel.findSuspendedAgentInfo(fixture.trade)).thenReturn(Optional.empty());
        fixture.view.onPolicyChanged();

        verify(fixture.view).showSuspendedAgent("");
        verify(fixture.info).setState(state == Trade.DisputeState.MEDIATION_REQUESTED ?
                TradeStepInfo.State.IN_MEDIATION_SELF_REQUESTED :
                TradeStepInfo.State.IN_MEDIATION_PEER_REQUESTED);
    }

    // The seller stays at the step in which they have published the payout
    @Test
    void theNoteAboutABannedAgentEndsWithThePayout() throws Exception {
        Fixture fixture = new Fixture(Trade.DisputeState.NO_DISPUTE);
        ObjectProperty<Trade.Phase> phase = new SimpleObjectProperty<>(Trade.Phase.FIAT_SENT);
        when(fixture.trade.statePhaseProperty()).thenReturn(phase);
        when(fixture.trade.errorMessageProperty()).thenReturn(mock(StringProperty.class));
        when(fixture.trade.tradePeriodStateProperty()).thenReturn(new SimpleObjectProperty<>());
        when(fixture.trade.getHold()).thenReturn(Optional.empty());
        TradeManager tradeManager = mock(TradeManager.class);
        when(tradeManager.getPersistedTradesInitialized()).thenReturn(new SimpleBooleanProperty());
        setField(fixture.dataModel, "tradeManager", tradeManager);
        setField(fixture.dataModel, "filterPolicyService", mock(FilterPolicyService.class));
        setField(fixture.model, "p2PService", mock(P2PService.class));
        setField(fixture.model, "clockWatcher", mock(ClockWatcher.class));
        doNothing().when(fixture.view).showHold(anyString());
        List<String> notes = new ArrayList<>();
        doAnswer(invocation -> notes.add(invocation.getArgument(0))).when(fixture.view).showSuspendedAgent(anyString());
        when(fixture.dataModel.findSuspendedAgentInfo(fixture.trade)).thenReturn(Optional.of("suspended"));

        fixture.view.activate();
        assertEquals("suspended", notes.getLast());

        when(fixture.dataModel.findSuspendedAgentInfo(fixture.trade)).thenReturn(Optional.empty());
        phase.set(Trade.Phase.PAYOUT_PUBLISHED);
        assertEquals("", notes.getLast());

        fixture.view.deactivate();
        int numNotes = notes.size();
        phase.set(Trade.Phase.WITHDRAWN);
        assertEquals(numNotes, notes.size());
    }

    private static class Fixture {
        final Trade trade = mock(Trade.class);
        final PendingTradesDataModel dataModel = mock(PendingTradesDataModel.class);
        final PendingTradesViewModel model = mock(PendingTradesViewModel.class);
        final TradeStepInfo info = mock(TradeStepInfo.class);
        final TradeStepView view = mock(TradeStepView.class, CALLS_REAL_METHODS);
        final TradeStepInfo.State expectedState;

        Fixture(Trade.DisputeState state) throws Exception {
            when(trade.getDisputeState()).thenReturn(state);
            when(trade.getId()).thenReturn("trade-id");
            RefundManager manager = mock(RefundManager.class);
            when(manager.findOwnDispute("trade-id")).thenReturn(Optional.of(mock(Dispute.class)));
            setField(dataModel, "refundManager", manager);
            setField(model, "dataModel", dataModel);
            setField(view, "model", model);
            setField(view, "trade", trade);
            setField(view, "tradeStepInfo", info);
            expectedState = state == Trade.DisputeState.REFUND_REQUESTED ?
                    TradeStepInfo.State.IN_REFUND_REQUEST_SELF_REQUESTED :
                    TradeStepInfo.State.IN_REFUND_REQUEST_PEER_REQUESTED;
        }

        @SuppressWarnings("unchecked")
        void verifySignedRequestAction() {
            ArgumentCaptor<EventHandler<ActionEvent>> action = ArgumentCaptor.forClass(EventHandler.class);
            verify(info).setState(expectedState);
            verify(info).setOnAction(action.capture());
            action.getValue().handle(new ActionEvent());
            verify(dataModel).onOpenDispute();
        }
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                // Mockito subclasses and the view model inherit their state fields.
            }
        }
        throw new NoSuchFieldException(name);
    }
}
