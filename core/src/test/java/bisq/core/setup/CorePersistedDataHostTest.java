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

package bisq.core.setup;

import bisq.core.support.dispute.HeldAgentMessageService;

import com.google.inject.Injector;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CorePersistedDataHostTest {
    // Otherwise the messages which wait would be lost with the next start
    @Test
    void theMessagesOfSuspendedAgentsAreReadAtTheStart() {
        Injector injector = mock(Injector.class);
        when(injector.getInstance(any(Class.class))).thenAnswer(invocation ->
                mock(invocation.<Class<?>>getArgument(0)));

        assertTrue(CorePersistedDataHost.getPersistedDataHosts(injector).stream()
                .anyMatch(HeldAgentMessageService.class::isInstance));
    }
}
