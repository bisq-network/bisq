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
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.core.dao.governance.blindvote;

import bisq.core.dao.state.model.governance.Ballot;
import bisq.core.dao.state.model.governance.BallotList;
import bisq.core.dao.state.model.governance.GenericProposal;
import bisq.core.dao.state.model.governance.Proposal;
import bisq.core.dao.state.model.governance.Vote;

import java.util.List;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VoteDescriptionTest {
    private static final String PROPOSAL_TX_ID = "ab".repeat(32);
    private final Proposal proposal = new GenericProposal("proposal", "link", null).cloneProposal(PROPOSAL_TX_ID);

    @Test
    void voteDescriptionIsIndependentOfTheChoice() {
        assertEquals(new Vote(true).toString(), new Vote(false).toString());
    }

    @Test
    void ballotDescriptionIsIndependentOfTheChoice() {
        assertSameProposalForAllChoices(vote -> new Ballot(proposal, vote).toString());
    }

    @Test
    void ballotListDescriptionIsIndependentOfTheChoice() {
        assertSameProposalForAllChoices(vote -> new BallotList(List.of(new Ballot(proposal, vote))).toString());
    }

    @Test
    void voteWithProposalDescriptionIsIndependentOfTheChoice() {
        assertSameProposalForAllChoices(vote -> new VoteWithProposalTxId(PROPOSAL_TX_ID, vote).toString());
    }

    private void assertSameProposalForAllChoices(Function<Vote, String> describe) {
        String abstention = describe.apply(null);
        assertTrue(abstention.contains(PROPOSAL_TX_ID));
        assertEquals(abstention, describe.apply(new Vote(true)));
        assertEquals(abstention, describe.apply(new Vote(false)));
    }
}
