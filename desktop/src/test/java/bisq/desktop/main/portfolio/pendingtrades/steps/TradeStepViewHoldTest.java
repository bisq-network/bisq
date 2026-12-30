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

import bisq.desktop.components.SimpleMarkdownLabel;
import bisq.desktop.main.portfolio.pendingtrades.TradeStepInfo;

import bisq.core.locale.Res;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.bisq_v1.Trade;

import java.lang.reflect.Field;

import java.util.Optional;

import org.mockito.MockedStatic;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;



import com.sun.javafx.perf.PerformanceTracker;
import com.sun.javafx.tk.Toolkit;

class TradeStepViewHoldTest {
    private MockedStatic<Toolkit> toolkit;
    private SimpleMarkdownLabel label;
    private TradeStepInfo tradeStepInfo;
    private TradeStepView view;
    private Trade trade;

    @BeforeEach
    void setUp() throws Exception {
        Res.setup();
        // Exercise the real methods without constructing controls
        toolkit = mockStatic(Toolkit.class);
        Toolkit headlessToolkit = mock(Toolkit.class);
        toolkit.when(Toolkit::getToolkit).thenReturn(headlessToolkit);
        when(headlessToolkit.getPerformanceTracker()).thenReturn(mock(PerformanceTracker.class));

        trade = mock(Trade.class);
        when(trade.getHold()).thenReturn(Optional.empty());
        label = mock(SimpleMarkdownLabel.class);
        tradeStepInfo = mock(TradeStepInfo.class, CALLS_REAL_METHODS);
        setField(TradeStepInfo.class, tradeStepInfo, "label", label);
        view = mock(TradeStepView.class, CALLS_REAL_METHODS);
        doNothing().when(view).showHold(anyString());
        setField(TradeStepView.class, view, "trade", trade);
        setField(TradeStepView.class, view, "tradeStepInfo", tradeStepInfo);
        tradeStepInfo.setFirstHalfOverWarnTextSupplier(() -> trade.getHold().isPresent() ? "on hold" : "please pay");
    }

    @AfterEach
    void tearDown() {
        toolkit.close();
    }

    // The state of the panel stays the same when a hold begins or ends in the second half of the trade period
    @Test
    void theInfoPanelFollowsAHold() throws Exception {
        setField(TradeStepInfo.class, tradeStepInfo, "state", TradeStepInfo.State.WARN_HALF_PERIOD);

        when(trade.getHold()).thenReturn(Optional.of(TradeHold.SECURITY_ADVISORY_WAITS));
        view.updateHold();
        verify(label).updateContent("on hold");

        when(trade.getHold()).thenReturn(Optional.empty());
        view.updateHold();
        verify(label).updateContent("please pay");
    }

    @ParameterizedTest
    @EnumSource(value = TradeStepInfo.State.class, mode = EnumSource.Mode.EXCLUDE, names = "WARN_HALF_PERIOD")
    void aHoldDoesNotReplaceAnotherTextOfTheInfoPanel(TradeStepInfo.State state) throws Exception {
        setField(TradeStepInfo.class, tradeStepInfo, "state", state);

        view.updateHold();

        verify(label, never()).updateContent(anyString());
    }

    private static void setField(Class<?> type, Object target, String name, Object value) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
