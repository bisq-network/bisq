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

package bisq.core.api;

import bisq.core.dao.DaoFacade;
import bisq.core.dao.state.model.governance.Ballot;

import javafx.collections.FXCollections;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CoreDaoServiceTest {
    @Mock
    private DaoFacade daoFacade;
    @InjectMocks
    private CoreDaoService service;

    @Test
    void invalidVoteErrorSuggestsSupportedChoicesWithoutEchoingTheInput() {
        String proposalTxId = "ab".repeat(32);
        Ballot ballot = mock(Ballot.class);
        when(ballot.getTxId()).thenReturn(proposalTxId);
        when(daoFacade.getBallotsOfCycle()).thenReturn(FXCollections.observableArrayList(ballot).filtered(b -> true));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> service.setVote(proposalTxId, "reject "));

        assertEquals("use accept, reject or ignore to set a vote", error.getMessage());
    }
}
