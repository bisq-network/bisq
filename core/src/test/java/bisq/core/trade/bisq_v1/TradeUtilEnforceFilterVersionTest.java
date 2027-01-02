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

package bisq.core.trade.bisq_v1;

import bisq.core.filter.FilterPolicyService;
import bisq.core.offer.Offer;
import bisq.core.offer.TradeKind;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class TradeUtilEnforceFilterVersionTest {
    private final FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
    private final Offer offer = mock(Offer.class);

    @Test
    void aNewTradeFailsWhileAnUpdateIsRequired() {
        when(filterPolicyService.isTradingDisabled()).thenReturn(true);
        AtomicBoolean completed = new AtomicBoolean();
        List<String> errors = new ArrayList<>();

        TradeUtil.enforceFilterVersion(filterPolicyService, offer, () -> completed.set(true), errors::add);

        assertFalse(completed.get());
        assertEquals(1, errors.size());
        assertTrue(errors.get(0).startsWith("Your version of Bisq is not compatible for trading anymore."));
    }

    @Test
    void aNewTradeFailsWhileTradingIsStoppedOnAllVersions() {
        when(filterPolicyService.isTradingDisabled()).thenReturn(true);
        when(filterPolicyService.isTradingDisabledOnAllVersions()).thenReturn(true);
        AtomicBoolean completed = new AtomicBoolean();
        List<String> errors = new ArrayList<>();

        TradeUtil.enforceFilterVersion(filterPolicyService, offer, () -> completed.set(true), errors::add);

        assertFalse(completed.get());
        assertEquals(List.of("Trading is currently stopped on all versions of Bisq, following a Security Advisory."), errors);
    }

    @Test
    void aNewTradeFailsWhileNewTradesArePaused() {
        when(offer.getCurrencyCode()).thenReturn("XMR");
        when(filterPolicyService.isNewTradePaused(TradeKind.XMR)).thenReturn(true);
        AtomicBoolean completed = new AtomicBoolean();
        List<String> errors = new ArrayList<>();

        TradeUtil.enforceFilterVersion(filterPolicyService, offer, () -> completed.set(true), errors::add);

        assertFalse(completed.get());
        assertEquals(List.of("New trades are paused until you respond to the pending Security Advisories."), errors);
    }

    @Test
    void aNewTradeContinuesWithoutAStopWhichConcernsIt() {
        when(offer.getCurrencyCode()).thenReturn("EUR");
        when(filterPolicyService.isNewTradePaused(TradeKind.XMR)).thenReturn(true);
        AtomicBoolean completed = new AtomicBoolean();
        List<String> errors = new ArrayList<>();

        TradeUtil.enforceFilterVersion(filterPolicyService, offer, () -> completed.set(true), errors::add);

        assertTrue(completed.get());
        assertEquals(List.of(), errors);
    }
}
