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

package bisq.core.dao;

import bisq.core.dao.exceptions.DaoDisabledException;
import bisq.core.filter.DenyList;
import bisq.core.filter.FilterManager;
import bisq.core.filter.FilterPolicyService;
import bisq.core.filter.TestSecurityAdvisoryPolicy;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;

import javafx.beans.property.SimpleObjectProperty;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class DaoKillSwitchTest {
    @Test
    void anAcceptedStopOfTheDaoTakesEffectAtOnce() {
        FilterManager filterManager = mock(FilterManager.class);
        when(filterManager.filterProperty()).thenReturn(new SimpleObjectProperty<>());
        TestSecurityAdvisoryPolicy securityAdvisoryPolicy = new TestSecurityAdvisoryPolicy();
        DaoKillSwitch daoKillSwitch = new DaoKillSwitch(new FilterPolicyService(DenyList.empty(), filterManager,
                securityAdvisoryPolicy));
        daoKillSwitch.addListeners();
        daoKillSwitch.start();
        assertFalse(daoKillSwitch.isDaoDisabled());

        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.DAO, "");

        assertTrue(daoKillSwitch.isDaoDisabled());
        assertThrows(DaoDisabledException.class, daoKillSwitch::assertDaoIsNotDisabled);
    }
}
