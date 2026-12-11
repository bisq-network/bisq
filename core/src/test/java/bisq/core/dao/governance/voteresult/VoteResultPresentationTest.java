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

package bisq.core.dao.governance.voteresult;

import bisq.core.dao.DaoHardFork;
import bisq.core.dao.governance.blindvote.BlindVoteConsensus;
import bisq.core.dao.governance.period.CycleService;
import bisq.core.dao.governance.period.PeriodService;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.Tx;
import bisq.core.dao.state.model.blockchain.TxInput;
import bisq.core.dao.state.model.blockchain.TxOutput;
import bisq.core.dao.state.model.blockchain.TxOutputType;
import bisq.core.dao.state.model.governance.Ballot;
import bisq.core.dao.state.model.governance.BallotList;
import bisq.core.dao.state.model.governance.Cycle;
import bisq.core.dao.state.model.governance.DaoPhase;
import bisq.core.dao.state.model.governance.DecryptedBallotsWithMerits;
import bisq.core.dao.state.model.governance.EvaluatedProposal;
import bisq.core.dao.state.model.governance.GenericProposal;
import bisq.core.dao.state.model.governance.MeritList;
import bisq.core.dao.state.model.governance.Proposal;
import bisq.core.dao.state.model.governance.ProposalVoteResult;
import bisq.core.dao.state.model.governance.Vote;

import com.google.common.collect.ImmutableList;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VoteResultPresentationTest {
    // VOTE_REVEAL from 106 to 107, RESULT from 109
    private static final Cycle CYCLE = cycle(100);
    private static final Cycle OTHER_CYCLE = cycle(200);
    private static final int FIRST_BLOCK_OF_RESULT_PHASE = 109;

    private final DaoStateService daoStateService = mock(DaoStateService.class);
    private final CycleService cycleService = mock(CycleService.class);
    private final PeriodService periodService = mock(PeriodService.class);
    private int nextTxIndex;
    private final Proposal votedProposal = proposal("voted");
    private final Proposal proposalWithoutVotes = proposal("withoutVotes");
    private final Proposal proposalOfOtherCycle = proposal("otherCycle");
    // As the view passes them
    private final List<Proposal> validatedProposalsOfCycle = List.of(votedProposal, proposalWithoutVotes);
    private final EvaluatedProposal votedResult = new EvaluatedProposal(true,
            new ProposalVoteResult(votedProposal, 1000, 0, 1, 0, 0));
    private final EvaluatedProposal resultOfOtherCycle = new EvaluatedProposal(true,
            new ProposalVoteResult(proposalOfOtherCycle, 1000, 0, 1, 0, 0));
    private VoteResultPresentation presentation;

    @BeforeEach
    void setUp() {
        Map<String, Cycle> cycleOfTx = Map.of("voted", CYCLE, "withoutVotes", CYCLE, "otherCycle", OTHER_CYCLE,
                "voteReveal", CYCLE, "otherVoteReveal", OTHER_CYCLE);
        when(cycleService.isTxInCycle(any(Cycle.class), anyString()))
                .thenAnswer(invocation -> cycleOfTx.get(invocation.<String>getArgument(1)) == invocation.getArgument(0));
        when(daoStateService.getEvaluatedProposalList()).thenReturn(List.of(votedResult, resultOfOtherCycle));
        presentation = new VoteResultPresentation(daoStateService, cycleService, periodService);
    }

    // No revealed ballot contained the proposal, so it has no EvaluatedProposal in the DAO state
    @Test
    void withTheVoteResultAProposalWithoutVotesIsShownAsNotAccepted() {
        withComputedVoteResult();
        when(daoStateService.getChainHeight()).thenReturn(FIRST_BLOCK_OF_RESULT_PHASE);

        List<EvaluatedProposal> voteResults = presentation.getVoteResultsForDisplay(CYCLE, validatedProposalsOfCycle);

        assertEquals(2, voteResults.size());
        assertSame(votedResult, voteResults.get(0));
        EvaluatedProposal withoutVotes = voteResults.get(1);
        assertSame(proposalWithoutVotes, withoutVotes.getProposal());
        assertFalse(withoutVotes.isAccepted());
        assertEquals(0, withoutVotes.getProposalVoteResult().getNumActiveVotes());
        assertEquals(0, withoutVotes.getProposalVoteResult().getStakeOfAcceptedVotes());
        assertEquals(0, withoutVotes.getProposalVoteResult().getStakeOfRejectedVotes());
        assertEquals(1, withoutVotes.getProposalVoteResult().getNumIgnoredVotes());
    }

    @Test
    void beforeTheResultPhaseNoProposalIsShownWithoutVotes() {
        withComputedVoteResult();
        when(daoStateService.getChainHeight()).thenReturn(FIRST_BLOCK_OF_RESULT_PHASE - 1);

        assertEquals(List.of(votedResult), presentation.getVoteResultsForDisplay(CYCLE, validatedProposalsOfCycle));
    }

    // Without a vote reveal there is no vote, so every proposal of the cycle is not accepted
    @Test
    void aCycleWithoutVoteRevealShowsItsProposalsAsNotAccepted() {
        when(daoStateService.getEvaluatedProposalList()).thenReturn(List.of());
        when(daoStateService.getDecryptedBallotsWithMeritsList()).thenReturn(List.of());
        when(daoStateService.getVoteRevealOpReturnTxOutputs()).thenReturn(Set.of());
        when(daoStateService.getChainHeight()).thenReturn(FIRST_BLOCK_OF_RESULT_PHASE);

        List<EvaluatedProposal> voteResults = presentation.getVoteResultsForDisplay(CYCLE, validatedProposalsOfCycle);

        assertEquals(2, voteResults.size());
        assertFalse(voteResults.get(0).isAccepted());
        assertFalse(voteResults.get(1).isAccepted());
        assertEquals(0, voteResults.get(0).getProposalVoteResult().getNumIgnoredVotes());
    }

    // The node revealed votes but did not compute the result, for example without the majority's blind votes
    @Test
    void withoutTheVoteResultNoProposalIsShownWithoutVotes() {
        when(daoStateService.getEvaluatedProposalList()).thenReturn(List.of());
        when(daoStateService.getDecryptedBallotsWithMeritsList()).thenReturn(List.of());
        TxOutput voteRevealOutput = voteRevealOutput(CYCLE, 106);
        when(daoStateService.getVoteRevealOpReturnTxOutputs()).thenReturn(Set.of(voteRevealOutput));
        when(daoStateService.getChainHeight()).thenReturn(FIRST_BLOCK_OF_RESULT_PHASE);

        assertEquals(List.of(), presentation.getVoteResultsForDisplay(CYCLE, validatedProposalsOfCycle));
    }

    // VoteResultService ignores a vote reveal outside the VOTE_REVEAL phase, so the cycle had no vote
    @Test
    void aVoteRevealAfterTheVoteRevealPhaseDoesNotCount() {
        when(daoStateService.getEvaluatedProposalList()).thenReturn(List.of());
        when(daoStateService.getDecryptedBallotsWithMeritsList()).thenReturn(List.of());
        TxOutput voteRevealOutput = voteRevealOutput(CYCLE, 108);
        when(daoStateService.getVoteRevealOpReturnTxOutputs()).thenReturn(Set.of(voteRevealOutput));
        when(daoStateService.getChainHeight()).thenReturn(FIRST_BLOCK_OF_RESULT_PHASE);

        assertEquals(2, presentation.getVoteResultsForDisplay(CYCLE, validatedProposalsOfCycle).size());
    }

    // VoteResultService ignores the vote reveal of a blind vote tx of an earlier cycle, which a voter who missed the
    // vote reveal phase of that cycle publishes later to unlock the stake, so the cycle had no vote
    @Test
    void aVoteRevealOfABlindVoteTxOfAnEarlierCycleDoesNotCount() {
        when(daoStateService.getEvaluatedProposalList()).thenReturn(List.of());
        when(daoStateService.getDecryptedBallotsWithMeritsList()).thenReturn(List.of());
        TxOutput voteRevealOutput = voteRevealOutput(CYCLE, 106, false, payloadCommitmentOpReturnData());
        when(daoStateService.getVoteRevealOpReturnTxOutputs()).thenReturn(Set.of(voteRevealOutput));
        when(daoStateService.getChainHeight()).thenReturn(FIRST_BLOCK_OF_RESULT_PHASE);

        assertEquals(2, presentation.getVoteResultsForDisplay(CYCLE, validatedProposalsOfCycle).size());
    }

    // VoteResultService records an exception for a vote reveal tx which spends no blind vote stake and ignores it, so
    // the cycle had no vote. Such a tx spends for example the stake output of a blind vote tx published after the
    // blind vote phase, which the parser made an ordinary BSQ output.
    @Test
    void aVoteRevealWhichSpendsNoBlindVoteStakeDoesNotCount() {
        when(daoStateService.getEvaluatedProposalList()).thenReturn(List.of());
        when(daoStateService.getDecryptedBallotsWithMeritsList()).thenReturn(List.of());
        TxOutput voteRevealOutput = voteRevealOutput(CYCLE, 106);
        TxOutput bsqOutput = mock(TxOutput.class);
        when(bsqOutput.getTxOutputType()).thenReturn(TxOutputType.BSQ_OUTPUT);
        when(daoStateService.getConnectedTxOutput(any(TxInput.class))).thenReturn(Optional.of(bsqOutput));
        when(daoStateService.getVoteRevealOpReturnTxOutputs()).thenReturn(Set.of(voteRevealOutput));
        when(daoStateService.getChainHeight()).thenReturn(FIRST_BLOCK_OF_RESULT_PHASE);

        assertEquals(2, presentation.getVoteResultsForDisplay(CYCLE, validatedProposalsOfCycle).size());
    }

    // From the payload commitment activation VoteResultService ignores the vote reveal of a blind vote tx which a
    // client without the rule created, so a cycle with only such vote reveals had no vote
    @Test
    void fromPayloadCommitmentActivationAVoteRevealOfABlindVoteTxOfAnEarlierClientDoesNotCount() throws IOException {
        Cycle activatedCycle = cycle(DaoHardFork.getBlindVotePayloadCommitmentActivationHeight());
        int firstBlockOfResultPhase = activatedCycle.getFirstBlockOfPhase(DaoPhase.Phase.RESULT);
        when(cycleService.isTxInCycle(any(Cycle.class), anyString()))
                .thenAnswer(invocation -> invocation.getArgument(0) == activatedCycle);
        when(daoStateService.getEvaluatedProposalList()).thenReturn(List.of());
        when(daoStateService.getDecryptedBallotsWithMeritsList()).thenReturn(List.of());
        TxOutput ofEarlierClient = voteRevealOutput(activatedCycle,
                activatedCycle.getFirstBlockOfPhase(DaoPhase.Phase.VOTE_REVEAL),
                true,
                BlindVoteConsensus.getOpReturnData(BlindVoteConsensus.getHashOfEncryptedVotes(new byte[]{0x01})));
        when(daoStateService.getVoteRevealOpReturnTxOutputs()).thenReturn(Set.of(ofEarlierClient));
        when(daoStateService.getChainHeight()).thenReturn(firstBlockOfResultPhase);

        assertEquals(2, presentation.getVoteResultsForDisplay(activatedCycle, validatedProposalsOfCycle).size());

        // A vote reveal of a blind vote tx with the rule counts, and the node without the result shows no outcome
        TxOutput withTheRule = voteRevealOutput(activatedCycle,
                activatedCycle.getFirstBlockOfPhase(DaoPhase.Phase.VOTE_REVEAL));
        when(daoStateService.getVoteRevealOpReturnTxOutputs()).thenReturn(Set.of(ofEarlierClient, withTheRule));

        assertEquals(List.of(), presentation.getVoteResultsForDisplay(activatedCycle, validatedProposalsOfCycle));
    }

    // The view shows a past cycle at a later chain height and evaluates its vote reveals with the rule of its own
    // RESULT block, as the vote result did: before the payload commitment activation the vote reveal of a blind vote
    // tx of a client without the rule counts, also once the chain is past the activation
    @Test
    void aCycleBeforeThePayloadCommitmentActivationCountsAVoteRevealOfAnEarlierClientAlsoAtALaterChainHeight()
            throws IOException {
        int activationHeight = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        // RESULT from activationHeight - 11
        Cycle cycleBeforeActivation = cycle(activationHeight - 20);
        when(cycleService.isTxInCycle(any(Cycle.class), anyString()))
                .thenAnswer(invocation -> invocation.getArgument(0) == cycleBeforeActivation);
        when(daoStateService.getEvaluatedProposalList()).thenReturn(List.of());
        when(daoStateService.getDecryptedBallotsWithMeritsList()).thenReturn(List.of());
        TxOutput ofEarlierClient = voteRevealOutput(cycleBeforeActivation,
                cycleBeforeActivation.getFirstBlockOfPhase(DaoPhase.Phase.VOTE_REVEAL),
                true,
                BlindVoteConsensus.getOpReturnData(BlindVoteConsensus.getHashOfEncryptedVotes(new byte[]{0x01})));
        when(daoStateService.getVoteRevealOpReturnTxOutputs()).thenReturn(Set.of(ofEarlierClient));
        when(daoStateService.getChainHeight()).thenReturn(activationHeight + 100);

        // The vote reveal counts, and the node without the result shows no outcome
        assertEquals(List.of(), presentation.getVoteResultsForDisplay(cycleBeforeActivation, validatedProposalsOfCycle));
    }

    // If the issuance limit was exceeded, the result contains only the proposals that would have been accepted
    @Test
    void aProposalWithVotesIsNotShownWithoutVotes() {
        when(daoStateService.getEvaluatedProposalList()).thenReturn(List.of());
        DecryptedBallotsWithMerits decryptedBallots = decryptedBallots("voteReveal",
                new Ballot(votedProposal, new Vote(false)));
        when(daoStateService.getDecryptedBallotsWithMeritsList()).thenReturn(List.of(decryptedBallots));
        TxOutput voteRevealOutput = voteRevealOutput(CYCLE, 106);
        when(daoStateService.getVoteRevealOpReturnTxOutputs()).thenReturn(Set.of(voteRevealOutput));
        when(daoStateService.getChainHeight()).thenReturn(FIRST_BLOCK_OF_RESULT_PHASE);

        List<EvaluatedProposal> voteResults = presentation.getVoteResultsForDisplay(CYCLE, validatedProposalsOfCycle);

        assertEquals(1, voteResults.size());
        assertSame(proposalWithoutVotes, voteResults.get(0).getProposal());
    }

    @Test
    void aProposalWithoutVotesRecordedByAnEarlierVersionIsShownOnce() {
        EvaluatedProposal recordedWithoutVotes = new EvaluatedProposal(false,
                new ProposalVoteResult(proposalWithoutVotes, 0, 0, 0, 0, 1));
        when(daoStateService.getEvaluatedProposalList()).thenReturn(List.of(votedResult, recordedWithoutVotes));
        withComputedVoteResult();
        when(daoStateService.getChainHeight()).thenReturn(FIRST_BLOCK_OF_RESULT_PHASE);

        assertEquals(List.of(votedResult, recordedWithoutVotes),
                presentation.getVoteResultsForDisplay(CYCLE, validatedProposalsOfCycle));
    }

    @Test
    void theVoteResultOfAnotherCycleDoesNotCount() {
        when(daoStateService.getEvaluatedProposalList()).thenReturn(List.of());
        DecryptedBallotsWithMerits decryptedBallots = decryptedBallots("otherVoteReveal");
        when(daoStateService.getDecryptedBallotsWithMeritsList()).thenReturn(List.of(decryptedBallots));
        TxOutput voteRevealOutput = voteRevealOutput(CYCLE, 106);
        when(daoStateService.getVoteRevealOpReturnTxOutputs()).thenReturn(Set.of(voteRevealOutput));
        when(daoStateService.getChainHeight()).thenReturn(FIRST_BLOCK_OF_RESULT_PHASE);

        assertEquals(List.of(), presentation.getVoteResultsForDisplay(CYCLE, validatedProposalsOfCycle));
    }

    @Test
    void aVoteRevealOfAnotherCycleDoesNotCount() {
        when(daoStateService.getEvaluatedProposalList()).thenReturn(List.of());
        DecryptedBallotsWithMerits decryptedBallots = decryptedBallots("otherVoteReveal");
        when(daoStateService.getDecryptedBallotsWithMeritsList()).thenReturn(List.of(decryptedBallots));
        TxOutput voteRevealOutput = voteRevealOutput(OTHER_CYCLE, 206);
        when(daoStateService.getVoteRevealOpReturnTxOutputs()).thenReturn(Set.of(voteRevealOutput));
        when(daoStateService.getChainHeight()).thenReturn(FIRST_BLOCK_OF_RESULT_PHASE);

        assertEquals(2, presentation.getVoteResultsForDisplay(CYCLE, validatedProposalsOfCycle).size());
    }

    private void withComputedVoteResult() {
        DecryptedBallotsWithMerits decryptedBallots = decryptedBallots("voteReveal",
                new Ballot(votedProposal, new Vote(true)));
        when(daoStateService.getDecryptedBallotsWithMeritsList()).thenReturn(List.of(decryptedBallots));
        TxOutput voteRevealOutput = voteRevealOutput(CYCLE, 106);
        when(daoStateService.getVoteRevealOpReturnTxOutputs()).thenReturn(Set.of(voteRevealOutput));
    }

    private static DecryptedBallotsWithMerits decryptedBallots(String voteRevealTxId, Ballot... ballots) {
        return new DecryptedBallotsWithMerits(new byte[20], "blindVote", voteRevealTxId, 1000,
                new BallotList(List.of(ballots)), new MeritList(List.of()));
    }

    // The vote reveal of a blind vote tx in the blind vote phase of the given cycle, with the OP_RETURN version of the
    // payload commitment, so that the vote result of that cycle counts it whether the cycle activated the payload
    // commitment or not
    private TxOutput voteRevealOutput(Cycle cycle, int blockHeight) {
        return voteRevealOutput(cycle, blockHeight, true, payloadCommitmentOpReturnData());
    }

    // The period service answers for the blind vote tx only at the first block of the RESULT phase of the given
    // cycle, the height at which the vote result of that cycle evaluates it
    private TxOutput voteRevealOutput(Cycle cycle,
                                      int blockHeight,
                                      boolean blindVoteTxInBlindVotePhaseOfCycle,
                                      byte[] blindVoteOpReturnData) {
        String voteRevealTxId = "voteRevealTx" + nextTxIndex;
        String blindVoteTxId = "blindVoteTx" + nextTxIndex++;
        TxOutput txOutput = mock(TxOutput.class);
        when(txOutput.getBlockHeight()).thenReturn(blockHeight);
        when(txOutput.getTxId()).thenReturn(voteRevealTxId);

        TxInput stakeTxInput = mock(TxInput.class);
        Tx voteRevealTx = mock(Tx.class);
        when(voteRevealTx.getTxInputs()).thenReturn(ImmutableList.of(stakeTxInput));
        when(daoStateService.getTx(voteRevealTxId)).thenReturn(Optional.of(voteRevealTx));
        TxOutput stakeOutput = mock(TxOutput.class);
        when(stakeOutput.getTxOutputType()).thenReturn(TxOutputType.BLIND_VOTE_LOCK_STAKE_OUTPUT);
        when(stakeOutput.getTxId()).thenReturn(blindVoteTxId);
        when(daoStateService.getConnectedTxOutput(stakeTxInput)).thenReturn(Optional.of(stakeOutput));

        TxOutput opReturnOutput = mock(TxOutput.class);
        when(opReturnOutput.getOpReturnData()).thenReturn(blindVoteOpReturnData);
        Tx blindVoteTx = mock(Tx.class);
        when(blindVoteTx.getTxOutputs()).thenReturn(ImmutableList.of(stakeOutput, opReturnOutput));
        when(blindVoteTx.getLastTxOutput()).thenReturn(opReturnOutput);
        when(daoStateService.getTx(blindVoteTxId)).thenReturn(Optional.of(blindVoteTx));
        when(periodService.isTxInPhaseAndCycle(blindVoteTxId, DaoPhase.Phase.BLIND_VOTE,
                cycle.getFirstBlockOfPhase(DaoPhase.Phase.RESULT)))
                .thenReturn(blindVoteTxInBlindVotePhaseOfCycle);
        return txOutput;
    }

    private static byte[] payloadCommitmentOpReturnData() {
        try {
            return BlindVoteConsensus.getPayloadCommitmentOpReturnData(new byte[]{0x01}, new byte[]{0x02});
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Cycle cycle(int heightOfFirstBlock) {
        return new Cycle(heightOfFirstBlock, ImmutableList.of(new DaoPhase(DaoPhase.Phase.PROPOSAL, 2),
                new DaoPhase(DaoPhase.Phase.BREAK1, 1),
                new DaoPhase(DaoPhase.Phase.BLIND_VOTE, 2),
                new DaoPhase(DaoPhase.Phase.BREAK2, 1),
                new DaoPhase(DaoPhase.Phase.VOTE_REVEAL, 2),
                new DaoPhase(DaoPhase.Phase.BREAK3, 1),
                new DaoPhase(DaoPhase.Phase.RESULT, 2)));
    }

    private static Proposal proposal(String txId) {
        return new GenericProposal("name", "https://bisq.network", null).cloneProposal(txId);
    }
}
