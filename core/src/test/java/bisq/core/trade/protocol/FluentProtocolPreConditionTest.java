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

package bisq.core.trade.protocol;

import bisq.core.trade.model.bisq_v1.Trade;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * The handler of a precondition belongs to it. Such a handler, for example one that acknowledges a repeated message,
 * must not run when only another precondition of the same condition is not met.
 */
class FluentProtocolPreConditionTest {
    private final AtomicInteger handlerRuns = new AtomicInteger();

    @Test
    void handlerRunsWhenItsPreConditionIsNotMet() {
        FluentProtocol.Condition condition = new FluentProtocol.Condition(mock(Trade.class))
                .preCondition(false, handlerRuns::incrementAndGet)
                .preCondition(true);

        assertFalse(condition.getResult().isValid());
        assertEquals(1, handlerRuns.get());
    }

    @Test
    void handlerDoesNotRunWhenOnlyAnotherPreConditionIsNotMet() {
        FluentProtocol.Condition condition = new FluentProtocol.Condition(mock(Trade.class))
                .preCondition(true, handlerRuns::incrementAndGet)
                .preCondition(false);

        assertFalse(condition.getResult().isValid());
        assertEquals(0, handlerRuns.get());
    }

    @Test
    void handlerDoesNotRunWhenAllPreConditionsAreMet() {
        FluentProtocol.Condition condition = new FluentProtocol.Condition(mock(Trade.class))
                .preCondition(true, handlerRuns::incrementAndGet)
                .preCondition(true);

        assertTrue(condition.getResult().isValid());
        assertEquals(0, handlerRuns.get());
    }
}
