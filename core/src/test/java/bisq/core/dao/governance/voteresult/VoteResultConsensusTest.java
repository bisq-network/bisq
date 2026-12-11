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
import bisq.core.dao.governance.period.PeriodService;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.Tx;
import bisq.core.dao.state.model.blockchain.TxOutput;
import bisq.core.dao.state.model.governance.DaoPhase;

import com.google.common.collect.ImmutableList;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class VoteResultConsensusTest {
    private static final int PRE_ACTIVATION_HEIGHT = 954_199;
    private static final int ACTIVATION_HEIGHT = 954_200;
    private static final byte[] FIRST_HASH = new byte[]{1};
    private static final byte[] SECOND_HASH = new byte[]{2};

    @Test
    void getStakeOfAllMatchesStreamSumBeforeActivationForNormalValues() {
        List<VoteResultService.HashWithStake> hashWithStakeList = List.of(
                new VoteResultService.HashWithStake(FIRST_HASH, 7),
                new VoteResultService.HashWithStake(SECOND_HASH, 11),
                new VoteResultService.HashWithStake(new byte[]{3}, 13));

        long expected = hashWithStakeList.stream()
                .mapToLong(VoteResultService.HashWithStake::getStake)
                .sum();
        assertEquals(expected, VoteResultConsensus.getStakeOfAll(hashWithStakeList, PRE_ACTIVATION_HEIGHT));
    }

    @Test
    void getStakeOfAllUsesLegacyOverflowBeforeActivation() {
        List<VoteResultService.HashWithStake> hashWithStakeList = List.of(
                new VoteResultService.HashWithStake(FIRST_HASH, Long.MAX_VALUE),
                new VoteResultService.HashWithStake(SECOND_HASH, 1));

        assertEquals(Long.MIN_VALUE, VoteResultConsensus.getStakeOfAll(hashWithStakeList, PRE_ACTIVATION_HEIGHT));
    }

    @Test
    void getMajorityHashThrowsOnTotalStakeOverflowAtActivation() {
        List<VoteResultService.HashWithStake> hashWithStakeList = new ArrayList<>(List.of(
                new VoteResultService.HashWithStake(FIRST_HASH, Long.MAX_VALUE),
                new VoteResultService.HashWithStake(SECOND_HASH, 1)));

        assertThrows(ArithmeticException.class,
                () -> VoteResultConsensus.getMajorityHash(hashWithStakeList, ACTIVATION_HEIGHT));
    }

    @Test
    void getMajorityHashThrowsConsensusExceptionWhenNoSuperMajority() {
        List<VoteResultService.HashWithStake> hashWithStakeList = new ArrayList<>(List.of(
                new VoteResultService.HashWithStake(FIRST_HASH, 50),
                new VoteResultService.HashWithStake(SECOND_HASH, 50)));

        assertThrows(VoteResultException.ConsensusException.class,
                () -> VoteResultConsensus.getMajorityHash(hashWithStakeList, ACTIVATION_HEIGHT));
    }

    @Test
    void getMajorityHashReturnsWinnerWhenSuperMajorityReached() throws Exception {
        List<VoteResultService.HashWithStake> hashWithStakeList = new ArrayList<>(List.of(
                new VoteResultService.HashWithStake(FIRST_HASH, 81),
                new VoteResultService.HashWithStake(SECOND_HASH, 19)));

        assertArrayEquals(FIRST_HASH, VoteResultConsensus.getMajorityHash(hashWithStakeList, ACTIVATION_HEIGHT));
    }

    @Test
    void beforePayloadCommitmentActivationEveryBlindVoteTxCountsWithoutReadingIt() {
        Tx blindVoteTx = mock(Tx.class);

        assertTrue(VoteResultConsensus.hasOpReturnVersionOfCycle(blindVoteTx,
                DaoHardFork.getBlindVotePayloadCommitmentActivationHeight() - 1));
        verifyNoInteractions(blindVoteTx);
    }

    @Test
    void fromPayloadCommitmentActivationOnlyABlindVoteTxWithTheCommitmentVersionCounts() throws Exception {
        int resultEvaluationHeight = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        byte[] encryptedVotes = {0x01};
        byte[] encryptedMeritList = {0x02};

        assertTrue(VoteResultConsensus.hasOpReturnVersionOfCycle(blindVoteTxWithOpReturnData(
                BlindVoteConsensus.getPayloadCommitmentOpReturnData(encryptedVotes, encryptedMeritList)),
                resultEvaluationHeight));
        // The OP_RETURN of a client without the rule
        assertFalse(VoteResultConsensus.hasOpReturnVersionOfCycle(blindVoteTxWithOpReturnData(
                BlindVoteConsensus.getOpReturnData(BlindVoteConsensus.getHashOfEncryptedVotes(encryptedVotes))),
                resultEvaluationHeight));
        assertFalse(VoteResultConsensus.hasOpReturnVersionOfCycle(blindVoteTxWithOpReturnData(null),
                resultEvaluationHeight));
        assertFalse(VoteResultConsensus.hasOpReturnVersionOfCycle(mock(Tx.class), resultEvaluationHeight));
    }

    @Test
    void theVoteResultCountsTheRevealOfABlindVoteTxOnlyInTheBlindVotePhaseOfTheCycle() throws Exception {
        int resultEvaluationHeight = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        DaoStateService daoStateService = mock(DaoStateService.class);
        PeriodService periodService = mock(PeriodService.class);
        Tx blindVoteTx = blindVoteTxWithOpReturnData(
                BlindVoteConsensus.getPayloadCommitmentOpReturnData(new byte[]{0x01}, new byte[]{0x02}));
        when(daoStateService.getTx("blindVote")).thenReturn(Optional.of(blindVoteTx));
        when(periodService.isTxInPhaseAndCycle("blindVote", DaoPhase.Phase.BLIND_VOTE, resultEvaluationHeight))
                .thenReturn(true);

        assertTrue(VoteResultConsensus.isBlindVoteTxOfCycle("blindVote", daoStateService, periodService,
                resultEvaluationHeight));

        // For example a blind vote tx of an earlier cycle whose voter missed the vote reveal phase
        when(periodService.isTxInPhaseAndCycle("blindVote", DaoPhase.Phase.BLIND_VOTE, resultEvaluationHeight))
                .thenReturn(false);
        assertFalse(VoteResultConsensus.isBlindVoteTxOfCycle("blindVote", daoStateService, periodService,
                resultEvaluationHeight));
    }

    @Test
    void fromPayloadCommitmentActivationTheVoteResultIgnoresTheRevealOfABlindVoteTxOfAnEarlierClient()
            throws Exception {
        int resultEvaluationHeight = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        DaoStateService daoStateService = mock(DaoStateService.class);
        PeriodService periodService = mock(PeriodService.class);
        Tx blindVoteTx = blindVoteTxWithOpReturnData(
                BlindVoteConsensus.getOpReturnData(BlindVoteConsensus.getHashOfEncryptedVotes(new byte[]{0x01})));
        when(daoStateService.getTx("blindVote")).thenReturn(Optional.of(blindVoteTx));
        when(periodService.isTxInPhaseAndCycle("blindVote", DaoPhase.Phase.BLIND_VOTE, resultEvaluationHeight))
                .thenReturn(true);

        assertFalse(VoteResultConsensus.isBlindVoteTxOfCycle("blindVote", daoStateService, periodService,
                resultEvaluationHeight));

        // Before the activation every blind vote tx of the cycle counts, whatever its version
        when(periodService.isTxInPhaseAndCycle("blindVote", DaoPhase.Phase.BLIND_VOTE, resultEvaluationHeight - 1))
                .thenReturn(true);
        assertTrue(VoteResultConsensus.isBlindVoteTxOfCycle("blindVote", daoStateService, periodService,
                resultEvaluationHeight - 1));
    }

    private static Tx blindVoteTxWithOpReturnData(byte[] opReturnData) {
        TxOutput opReturnOutput = mock(TxOutput.class);
        when(opReturnOutput.getOpReturnData()).thenReturn(opReturnData);
        Tx blindVoteTx = mock(Tx.class);
        when(blindVoteTx.getTxOutputs()).thenReturn(ImmutableList.of(mock(TxOutput.class), opReturnOutput));
        when(blindVoteTx.getLastTxOutput()).thenReturn(opReturnOutput);
        return blindVoteTx;
    }
}
