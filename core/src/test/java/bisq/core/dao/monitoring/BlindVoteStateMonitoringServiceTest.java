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

package bisq.core.dao.monitoring;

import bisq.core.dao.DaoHardFork;
import bisq.core.dao.governance.blindvote.BlindVote;
import bisq.core.dao.governance.blindvote.BlindVoteListService;
import bisq.core.dao.governance.blindvote.MyBlindVoteList;
import bisq.core.dao.governance.period.PeriodService;
import bisq.core.dao.governance.votereveal.VoteRevealConsensus;
import bisq.core.dao.monitoring.model.BlindVoteStateHash;
import bisq.core.dao.monitoring.network.BlindVoteStateNetworkService;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.GenesisTxInfo;
import bisq.core.dao.state.model.blockchain.Block;
import bisq.core.dao.state.model.governance.Cycle;
import bisq.core.dao.state.model.governance.DaoPhase;

import bisq.network.p2p.seed.SeedNodeRepository;

import bisq.common.crypto.Hash;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BlindVoteStateMonitoringServiceTest {
    private static final String TX_ID = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String OTHER_TX_ID = "1111111111111111111111111111111111111111111111111111111111111111";

    @Test
    void beforePayloadCommitmentActivationTheStateCoversEveryPayload() {
        int height = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight() - 1;
        List<BlindVote> blindVotes = List.of(payload(TX_ID, 1), payload(TX_ID, 2), payload(OTHER_TX_ID, 1));

        assertArrayEquals(new MyBlindVoteList(blindVotes).encodeCanonical(),
                BlindVoteStateMonitoringService.getBlindVoteStateData(blindVotes, height));
        assertEquals(3, BlindVoteStateMonitoringService.getNumBlindVotes(blindVotes, height));
    }

    @Test
    void fromPayloadCommitmentActivationFurtherPayloadsOfATxDoNotChangeTheState() {
        int height = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        List<BlindVote> blindVotes = List.of(payload(TX_ID, 1), payload(OTHER_TX_ID, 1));
        List<BlindVote> withFurtherPayloads = List.of(payload(OTHER_TX_ID, 3),
                payload(TX_ID, 2),
                payload(OTHER_TX_ID, 1),
                payload(TX_ID, 1));

        byte[] state = BlindVoteStateMonitoringService.getBlindVoteStateData(blindVotes, height);
        assertArrayEquals(VoteRevealConsensus.getHashOfBlindVoteList(blindVotes, height), state);
        assertArrayEquals(state, BlindVoteStateMonitoringService.getBlindVoteStateData(withFurtherPayloads, height));
        assertEquals(2, BlindVoteStateMonitoringService.getNumBlindVotes(withFurtherPayloads, height));
    }

    @Test
    void fromPayloadCommitmentActivationOtherCiphertextsChangeTheState() {
        int height = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        BlindVote payload = payload(TX_ID, 1);
        BlindVote otherCiphertexts = new BlindVote(payload.getEncryptedVotes(),
                TX_ID,
                payload.getStake(),
                new byte[]{0x03},
                payload.getDate());

        assertFalse(Arrays.equals(BlindVoteStateMonitoringService.getBlindVoteStateData(List.of(payload), height),
                BlindVoteStateMonitoringService.getBlindVoteStateData(List.of(otherCiphertexts), height)));
        assertEquals(2, BlindVoteStateMonitoringService.getNumBlindVotes(List.of(payload, otherCiphertexts), height));
    }

    @Test
    void theStateOfACycleUsesTheRuleOfItsResultHeight() {
        // The state is created at the first block of the vote-reveal phase, before the RESULT phase which selects the
        // rule, so the first cycle with the rule creates its state before the activation height.
        int resultEvaluationHeight = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        int blockHeight = resultEvaluationHeight - 470;
        List<BlindVote> blindVotes = List.of(payload(TX_ID, 1), payload(TX_ID, 2), payload(OTHER_TX_ID, 1));
        PeriodService periodService = mock(PeriodService.class);
        when(periodService.getFirstBlockOfPhase(blockHeight, DaoPhase.Phase.VOTE_REVEAL)).thenReturn(blockHeight);
        Cycle cycle = mock(Cycle.class);
        when(cycle.getFirstBlockOfPhase(DaoPhase.Phase.RESULT)).thenReturn(resultEvaluationHeight);
        when(periodService.getCycle(blockHeight)).thenReturn(Optional.of(cycle));
        when(periodService.isTxInPhaseAndCycle(anyString(), eq(DaoPhase.Phase.BLIND_VOTE), eq(blockHeight)))
                .thenReturn(true);
        BlindVoteListService blindVoteListService = mock(BlindVoteListService.class);
        when(blindVoteListService.getConfirmedBlindVotes()).thenReturn(blindVotes);
        GenesisTxInfo genesisTxInfo = mock(GenesisTxInfo.class);
        when(genesisTxInfo.getGenesisBlockHeight()).thenReturn(blockHeight);
        BlindVoteStateMonitoringService service = new BlindVoteStateMonitoringService(mock(DaoStateService.class),
                mock(BlindVoteStateNetworkService.class),
                genesisTxInfo,
                periodService,
                blindVoteListService,
                mock(SeedNodeRepository.class));
        Block block = mock(Block.class);
        when(block.getHeight()).thenReturn(blockHeight);

        service.onDaoStateChanged(block);

        BlindVoteStateHash stateHash = service.getBlindVoteStateHashChain().getLast();
        assertArrayEquals(Hash.getSha256Ripemd160hash(VoteRevealConsensus.getHashOfBlindVoteList(blindVotes,
                resultEvaluationHeight)), stateHash.getHash());
        assertEquals(2, stateHash.getNumBlindVotes());
    }

    private static BlindVote payload(String txId, int marker) {
        return new BlindVote(new byte[]{0x01},
                txId,
                123_456,
                new byte[]{0x02},
                1_700_000_000_000L + marker);
    }
}
