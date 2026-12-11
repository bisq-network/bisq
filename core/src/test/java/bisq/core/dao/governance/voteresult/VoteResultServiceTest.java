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
import bisq.core.dao.governance.LogCapture;
import bisq.core.dao.governance.ballot.BallotListService;
import bisq.core.dao.governance.blindvote.BlindVote;
import bisq.core.dao.governance.blindvote.BlindVoteConsensus;
import bisq.core.dao.governance.blindvote.BlindVoteListService;
import bisq.core.dao.governance.blindvote.storage.BlindVotePayload;
import bisq.core.dao.governance.blindvote.storage.BlindVoteStore;
import bisq.core.dao.governance.param.Param;
import bisq.core.dao.governance.period.PeriodService;
import bisq.core.dao.governance.proposal.IssuanceProposal;
import bisq.core.dao.governance.proposal.ProposalService;
import bisq.core.dao.governance.proposal.ProposalValidator;
import bisq.core.dao.governance.proposal.ProposalValidatorProvider;
import bisq.core.dao.governance.voteresult.issuance.IssuanceService;
import bisq.core.dao.governance.votereveal.VoteRevealConsensus;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.Block;
import bisq.core.dao.state.model.blockchain.Tx;
import bisq.core.dao.state.model.blockchain.TxInput;
import bisq.core.dao.state.model.blockchain.TxOutput;
import bisq.core.dao.state.model.blockchain.TxOutputType;
import bisq.core.dao.state.model.blockchain.TxType;
import bisq.core.dao.state.model.governance.Ballot;
import bisq.core.dao.state.model.governance.BallotList;
import bisq.core.dao.state.model.governance.Cycle;
import bisq.core.dao.state.model.governance.DaoPhase;
import bisq.core.dao.state.model.governance.DecryptedBallotsWithMerits;
import bisq.core.dao.state.model.governance.EvaluatedProposal;
import bisq.core.dao.state.model.governance.GenericProposal;
import bisq.core.dao.state.model.governance.Issuance;
import bisq.core.dao.state.model.governance.IssuanceType;
import bisq.core.dao.state.model.governance.Merit;
import bisq.core.dao.state.model.governance.MeritList;
import bisq.core.dao.state.model.governance.Proposal;
import bisq.core.dao.state.model.governance.ProposalVoteResult;
import bisq.core.dao.state.model.governance.Vote;

import bisq.common.persistence.PersistenceManager;
import bisq.common.util.Utilities;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.Sha256Hash;

import com.google.common.collect.ImmutableList;

import javax.crypto.SecretKey;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class VoteResultServiceTest {
    private static final int PRE_ACTIVATION_HEIGHT = 954_199;
    private static final int ACTIVATION_HEIGHT = 954_200;
    private static final String BLIND_VOTE_TX_ID = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String VOTE_REVEAL_TX_ID = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789";
    private static final String PROPOSAL_TX_ID = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";
    private static final String COMPENSATION_TX_ID = "9876543210fedcba9876543210fedcba9876543210fedcba9876543210fedcba";
    private static final String SECOND_BLIND_VOTE_TX_ID = "1111111111111111111111111111111111111111111111111111111111111111";
    private static final String SECOND_VOTE_REVEAL_TX_ID = "2222222222222222222222222222222222222222222222222222222222222222";
    private static final String IGNORED_PROPOSAL_TX_ID = "3333333333333333333333333333333333333333333333333333333333333333";
    private static final String UNSEEN_BLIND_VOTE_TX_ID = "4444444444444444444444444444444444444444444444444444444444444444";
    private static final long ISSUANCE_AMOUNT = 100_000;
    private static final byte[] HASH_OF_BLIND_VOTE_LIST = new byte[]{0x01, 0x02, 0x03};
    private static final int BEFORE_PAYLOAD_COMMITMENT_ACTIVATION =
            DaoHardFork.getBlindVotePayloadCommitmentActivationHeight() - 1;

    @Test
    void fromPayloadCommitmentActivationPayloadsOfOneTxMatchTheMajorityAsOneEntry() throws Exception {
        SecretKey key = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null).cloneProposal(PROPOSAL_TX_ID);
        BlindVote committed = blindVote(key, true);
        BlindVote otherCommitted = withTxId(blindVote(BlindVoteConsensus.createSecretKey(), false),
                SECOND_BLIND_VOTE_TX_ID);
        // Anyone can publish further payloads of a blind vote transaction which differ only in the fields the
        // transaction does not commit to.
        List<BlindVote> stored = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            stored.add(withDate(committed, committed.getDate() + i));
            stored.add(withDate(otherCommitted, otherCommitted.getDate() + i));
        }

        ActivatedCycle cycle = processVoteResultOfActivatedCycle(key, stored, List.of(committed, otherCommitted),
                proposal);

        assertProposalAcceptedWithoutRepublishRequest(cycle);
    }

    @Test
    void fromPayloadCommitmentActivationABlindVoteTxWhichTheMajorityDidNotSeeIsLeftOut() throws Exception {
        SecretKey key = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null).cloneProposal(PROPOSAL_TX_ID);
        BlindVote committed = blindVote(key, true);
        BlindVote otherCommitted = withTxId(blindVote(BlindVoteConsensus.createSecretKey(), false),
                SECOND_BLIND_VOTE_TX_ID);
        // A valid blind vote transaction whose payload reached this node but not the voters of the majority.
        BlindVote unseenByMajority = withTxId(blindVote(BlindVoteConsensus.createSecretKey(), false),
                UNSEEN_BLIND_VOTE_TX_ID);
        List<BlindVote> stored = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            stored.add(withDate(committed, committed.getDate() + i));
            stored.add(withDate(unseenByMajority, unseenByMajority.getDate() + i));
            stored.add(withDate(otherCommitted, otherCommitted.getDate() + i));
        }

        ActivatedCycle cycle = processVoteResultOfActivatedCycle(key, stored, List.of(committed, otherCommitted),
                proposal);

        assertProposalAcceptedWithoutRepublishRequest(cycle);
    }

    @Test
    void fromPayloadCommitmentActivationTheMajorityDecidesBetweenPayloadsOfOneTxWithOtherCiphertexts()
            throws Exception {
        SecretKey key = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null).cloneProposal(PROPOSAL_TX_ID);
        // Valid payloads of one transaction with other encrypted votes need a collision of the commitment.
        BlindVote accepting = blindVote(key, true);
        BlindVote rejecting = blindVote(key, false);
        List<BlindVote> stored = List.of(withDate(rejecting, rejecting.getDate() + 1),
                accepting,
                rejecting,
                withDate(accepting, accepting.getDate() + 1));

        ActivatedCycle acceptingMajority = processVoteResultOfActivatedCycle(key, stored, List.of(accepting),
                proposal);
        ActivatedCycle rejectingMajority = processVoteResultOfActivatedCycle(key, stored, List.of(rejecting),
                proposal);

        assertProposalAcceptedWithoutRepublishRequest(acceptingMajority);
        verify(rejectingMajority.dao()).addDecryptedBallotsWithMeritsSet(argThat(ballots -> ballots.size() == 1 &&
                !ballots.iterator().next().getVote(PROPOSAL_TX_ID).orElseThrow().isAccepted()));
        verify(rejectingMajority.dao()).addEvaluatedProposalSet(argThat(proposals ->
                proposals.size() == 1 && !proposals.iterator().next().isAccepted()));
        assertTrue(rejectingMajority.results().getVoteResultExceptions().isEmpty());
    }

    @Test
    void fromPayloadCommitmentActivationTheHashOfTheCiphertextsSelectsAmongCommittedPayloadsOfOneTx()
            throws Exception {
        SecretKey key = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null).cloneProposal(PROPOSAL_TX_ID);
        // Equal encrypted votes, so that the stake field, which anyone can change, decides the canonical order.
        BlindVote withoutMerit = blindVote(key, true);
        MeritList meritList = new MeritList(List.of(new Merit(compensationIssuance(new ECKey()), new byte[]{0x01})));
        BlindVote withMerit = new BlindVote(withoutMerit.getEncryptedVotes(),
                withoutMerit.getTxId(),
                withoutMerit.getStake(),
                BlindVoteConsensus.getEncryptedMeritList(meritList.toProtoMessage().toByteArray(), key),
                withoutMerit.getDate());
        int expectedMeritClaims = Arrays.compareUnsigned(BlindVoteConsensus.getHashOfCiphertexts(withoutMerit),
                BlindVoteConsensus.getHashOfCiphertexts(withMerit)) < 0 ? 0 : 1;

        for (long[] stakeFields : new long[][]{{1, 9}, {9, 1}}) {
            List<BlindVote> stored = List.of(withStake(withoutMerit, stakeFields[0]),
                    withStake(withMerit, stakeFields[1]));

            ActivatedCycle cycle = processVoteResultOfActivatedCycle(key, stored, stored, proposal);

            verify(cycle.dao()).addDecryptedBallotsWithMeritsSet(argThat(ballots -> ballots.size() == 1 &&
                    ballots.iterator().next().getMeritList().getList().size() == expectedMeritClaims));
            assertTrue(cycle.results().getVoteResultExceptions().isEmpty());
        }
    }

    @Test
    void fromPayloadCommitmentActivationTheRevealOfABlindVoteTxOfAnEarlierClientDoesNotCount() throws Exception {
        int height = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        SecretKey key = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null).cloneProposal(PROPOSAL_TX_ID);
        BlindVote committed = blindVote(key, true);
        // A client without the rule created a blind vote with the earlier OP_RETURN version, which no node with the
        // rule stores, and revealed with the list hash of the earlier rule. With 25 % of the revealed stake it would
        // keep the list hash of the voters with the rule below 80 %.
        SecretKey earlierClientKey = BlindVoteConsensus.createSecretKey();
        BlindVote ofEarlierClient = withTxId(blindVote(earlierClientKey, false), SECOND_BLIND_VOTE_TX_ID);
        List<RevealOnChain> reveals = List.of(new RevealOnChain(VOTE_REVEAL_TX_ID,
                        BLIND_VOTE_TX_ID,
                        750_000,
                        VoteRevealConsensus.getOpReturnData(VoteRevealConsensus.getHashOfBlindVoteList(
                                List.of(committed), height), key),
                        BlindVoteConsensus.getPayloadCommitmentOpReturnData(committed.getEncryptedVotes(),
                                committed.getEncryptedMeritList())),
                new RevealOnChain(SECOND_VOTE_REVEAL_TX_ID,
                        SECOND_BLIND_VOTE_TX_ID,
                        250_000,
                        VoteRevealConsensus.getOpReturnData(VoteRevealConsensus.getHashOfBlindVoteList(
                                List.of(ofEarlierClient), BEFORE_PAYLOAD_COMMITMENT_ACTIVATION), earlierClientKey),
                        BlindVoteConsensus.getOpReturnData(BlindVoteConsensus.getHashOfEncryptedVotes(
                                ofEarlierClient.getEncryptedVotes()))));

        ActivatedCycle cycle = processVoteResultOfActivatedCycle(reveals, List.of(committed), proposal);

        assertProposalAcceptedWithoutRepublishRequest(cycle);
    }

    @Test
    void beforePayloadCommitmentActivationTheRevealOfABlindVoteTxCountsWhateverItsVersion() throws Exception {
        SecretKey key = BlindVoteConsensus.createSecretKey();
        DaoStateService daoStateService = mock(DaoStateService.class);
        PeriodService periodService = mock(PeriodService.class);
        BlindVote blindVote = blindVote(key, true);
        configureVoteReveals(daoStateService, periodService, BEFORE_PAYLOAD_COMMITMENT_ACTIVATION,
                List.of(new RevealOnChain(VOTE_REVEAL_TX_ID,
                        BLIND_VOTE_TX_ID,
                        123_456,
                        VoteRevealConsensus.getOpReturnData(new byte[20], key),
                        BlindVoteConsensus.getPayloadCommitmentOpReturnData(blindVote.getEncryptedVotes(),
                                blindVote.getEncryptedMeritList()))));
        VoteResultService voteResultService = voteResultService(daoStateService,
                periodService,
                mock(BlindVoteListService.class),
                new GenericProposal("name", "https://bisq.network", null).cloneProposal(PROPOSAL_TX_ID));

        Set<DecryptedBallotsWithMerits> result =
                voteResultService.getVoteRevealDataSet(BEFORE_PAYLOAD_COMMITMENT_ACTIVATION);

        assertEquals(1, result.size());
        assertEquals(123_456, result.iterator().next().getStake());
    }

    // The reveal of a blind vote tx of an earlier cycle, and from the payload commitment activation that of a blind
    // vote tx without the OP_RETURN version of the rule, only unlock the stake. A cycle with only such reveals had no
    // vote, which is no failure of the vote result.
    @Test
    void aCycleWithOnlyVoteRevealsWhichDoNotCountHasNoVoteAndNoVoteResultException() throws Exception {
        int height = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        SecretKey key = BlindVoteConsensus.createSecretKey();
        DaoStateService daoStateService = mock(DaoStateService.class);
        PeriodService periodService = mock(PeriodService.class);
        BlindVote blindVote = blindVote(key, true);
        configureVoteReveals(daoStateService, periodService, height,
                List.of(new RevealOnChain(VOTE_REVEAL_TX_ID,
                                BLIND_VOTE_TX_ID,
                                123_456,
                                VoteRevealConsensus.getOpReturnData(new byte[20], key),
                                BlindVoteConsensus.getOpReturnData(
                                        BlindVoteConsensus.getHashOfEncryptedVotes(blindVote.getEncryptedVotes()))),
                        new RevealOnChain(SECOND_VOTE_REVEAL_TX_ID,
                                SECOND_BLIND_VOTE_TX_ID,
                                654_321,
                                VoteRevealConsensus.getOpReturnData(new byte[20], key),
                                BlindVoteConsensus.getPayloadCommitmentOpReturnData(blindVote.getEncryptedVotes(),
                                        blindVote.getEncryptedMeritList()))));
        when(periodService.isTxInPhaseAndCycle(SECOND_BLIND_VOTE_TX_ID, DaoPhase.Phase.BLIND_VOTE, height))
                .thenReturn(false);
        VoteResultService voteResultService = voteResultService(daoStateService,
                periodService,
                mock(BlindVoteListService.class),
                new GenericProposal("name", "https://bisq.network", null).cloneProposal(PROPOSAL_TX_ID));

        assertEquals(Set.of(), voteResultService.getVoteRevealDataSet(height));
        assertTrue(voteResultService.getVoteResultExceptions().isEmpty());
    }

    private record ActivatedCycle(DaoStateService dao, VoteResultService results) {
    }

    // Runs the vote result of the first cycle with the payload commitment, in which the voter of BLIND_VOTE_TX_ID
    // revealed with the given key and the majority committed to the given list.
    private static ActivatedCycle processVoteResultOfActivatedCycle(SecretKey key,
                                                                    List<BlindVote> stored,
                                                                    List<BlindVote> majorityList,
                                                                    Proposal proposal) throws Exception {
        int height = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        return processVoteResultOfActivatedCycle(List.of(new RevealOnChain(VOTE_REVEAL_TX_ID,
                        BLIND_VOTE_TX_ID,
                        123_456,
                        VoteRevealConsensus.getOpReturnData(VoteRevealConsensus.getHashOfBlindVoteList(majorityList,
                                height), key),
                        blindVoteOpReturnDataOfRule(height))),
                stored,
                proposal);
    }

    private static ActivatedCycle processVoteResultOfActivatedCycle(List<RevealOnChain> reveals,
                                                                    List<BlindVote> stored,
                                                                    Proposal proposal) {
        DaoStateService dao = mock(DaoStateService.class);
        PeriodService periods = mock(PeriodService.class);
        int height = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        configureVoteReveals(dao, periods, height, reveals);
        when(periods.getFirstBlockOfPhase(height, DaoPhase.Phase.RESULT)).thenReturn(height);
        when(dao.getParamValueAsCoin(any(Param.class), anyInt())).thenReturn(Coin.valueOf(100));
        when(dao.getParamValueAsPercentDouble(any(Param.class), anyInt())).thenReturn(0.5);
        BlindVoteListService votes = mock(BlindVoteListService.class);
        when(votes.getBlindVotesInPhaseAndCycle()).thenReturn(stored);
        VoteResultService results = voteResultService(dao, periods, votes, proposal);
        Block block = mock(Block.class);
        when(block.getHeight()).thenReturn(height);

        results.onParseBlockComplete(block);

        return new ActivatedCycle(dao, results);
    }

    private static void assertProposalAcceptedWithoutRepublishRequest(ActivatedCycle cycle) {
        verify(cycle.dao()).addDecryptedBallotsWithMeritsSet(argThat(ballots ->
                ballots.size() == 1 && ballots.iterator().next().getVote(PROPOSAL_TX_ID).orElseThrow().isAccepted()));
        verify(cycle.dao()).addEvaluatedProposalSet(argThat(proposals ->
                proposals.size() == 1 && proposals.iterator().next().isAccepted()));
        assertTrue(cycle.results().getVoteResultExceptions().isEmpty());
    }

    @Test
    void restoresExactMajorityFromStoredAlternativesForOneTransaction() {
        BlindVote first = voteForListHash("a", 1);
        BlindVote original = voteForListHash("b", 2);
        BlindVote alternative = voteForListHash("b", 3);
        BlindVote last = voteForListHash("c", 4);
        List<BlindVote> stored = List.of(first, alternative, original, last);
        List<BlindVote> committed = List.of(first, original, last);
        byte[] hash = VoteRevealConsensus.getHashOfBlindVoteList(committed, BEFORE_PAYLOAD_COMMITMENT_ACTIVATION);

        assertEquals(Optional.of(committed), VoteResultService.matchSingleTransactionVariants(
                hash, stored, BEFORE_PAYLOAD_COMMITMENT_ACTIVATION, 3));
        assertTrue(VoteResultService.matchSingleTransactionVariants(
                hash, stored, BEFORE_PAYLOAD_COMMITMENT_ACTIVATION, 2).isEmpty());
        List<BlindVote> withoutGroup = List.of(first, last);
        assertEquals(Optional.of(withoutGroup), VoteResultService.matchSingleTransactionVariants(
                VoteRevealConsensus.getHashOfBlindVoteList(withoutGroup, BEFORE_PAYLOAD_COMMITMENT_ACTIVATION),
                stored, BEFORE_PAYLOAD_COMMITMENT_ACTIVATION, 1));
        assertTrue(VoteResultService.matchSingleTransactionVariants(
                VoteRevealConsensus.getHashOfBlindVoteList(List.of(last, original, first),
                        BEFORE_PAYLOAD_COMMITMENT_ACTIVATION),
                stored, BEFORE_PAYLOAD_COMMITMENT_ACTIVATION, 10).isEmpty());
    }

    @Test
    void resultUsesMajorityPayloadFromReloadedStore() throws Exception {
        SecretKey key = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null).cloneProposal(PROPOSAL_TX_ID);
        BlindVote committed = blindVote(key, true);
        BlindVote other = new BlindVote(committed.getEncryptedVotes(), committed.getTxId(), committed.getStake(),
                new byte[]{1}, committed.getDate());
        BlindVoteStore restored = BlindVoteStore.fromProto(protobuf.BlindVoteStore.newBuilder()
                .addItems(new BlindVotePayload(other).toProtoBlindVotePayload())
                .addItems(new BlindVotePayload(committed).toProtoBlindVotePayload())
                .build());

        DaoStateService dao = mock(DaoStateService.class);
        PeriodService periods = mock(PeriodService.class);
        int height = DaoHardFork.getBlindVoteMeritDecryptabilityActivationHeight();
        configureVoteRevealBlockchainData(dao, periods, key,
                VoteRevealConsensus.getHashOfBlindVoteList(List.of(committed), height), height);
        when(periods.getFirstBlockOfPhase(height, DaoPhase.Phase.RESULT)).thenReturn(height);
        when(dao.getParamValueAsCoin(any(Param.class), anyInt())).thenReturn(Coin.valueOf(100));
        when(dao.getParamValueAsPercentDouble(any(Param.class), anyInt())).thenReturn(0.5);
        BlindVoteListService votes = mock(BlindVoteListService.class);
        when(votes.getBlindVotesInPhaseAndCycle()).thenReturn(restored.getMap().values().stream()
                .map(payload -> ((BlindVotePayload) payload).getBlindVote()).toList());
        VoteResultService results = voteResultService(dao, periods, votes, proposal);
        Block block = mock(Block.class);
        when(block.getHeight()).thenReturn(height);

        results.onParseBlockComplete(block);

        verify(dao).addDecryptedBallotsWithMeritsSet(argThat(ballots ->
                ballots.size() == 1 && ballots.iterator().next().getVote(PROPOSAL_TX_ID).orElseThrow().isAccepted()));
        verify(dao).addEvaluatedProposalSet(argThat(proposals ->
                proposals.size() == 1 && proposals.iterator().next().isAccepted()));
        assertTrue(results.getVoteResultExceptions().isEmpty());
    }

    @Test
    void recoveryPreservesOtherCommittedSameTransactionEntries() {
        BlindVote a1 = voteForListHash("a", 1);
        BlindVote a2 = voteForListHash("a", 2);
        BlindVote b1 = voteForListHash("b", 3);
        BlindVote b2 = voteForListHash("b", 4);
        List<BlindVote> stored = List.of(a1, a2, b1, b2);
        List<BlindVote> committed = List.of(a1, a2, b2);

        assertEquals(Optional.of(committed), VoteResultService.matchSingleTransactionVariants(
                VoteRevealConsensus.getHashOfBlindVoteList(committed, BEFORE_PAYLOAD_COMMITMENT_ACTIVATION),
                stored, BEFORE_PAYLOAD_COMMITMENT_ACTIVATION, 10));
    }

    private static BlindVote voteForListHash(String txId, int merit) {
        return new BlindVote(new byte[]{1}, txId, 100_000, new byte[]{(byte) merit}, 1);
    }

    @Test
    void getCombinedStakeAddsStakeAndMerit() {
        assertEquals(15, VoteResultService.getCombinedStake(10, 5, ACTIVATION_HEIGHT));
    }

    @Test
    void getCombinedStakeUsesLegacyOverflowBeforeActivation() {
        assertEquals(Long.MIN_VALUE, VoteResultService.getCombinedStake(Long.MAX_VALUE, 1, PRE_ACTIVATION_HEIGHT));
    }

    @Test
    void getCombinedStakeThrowsOnOverflowAtActivation() {
        assertThrows(ArithmeticException.class,
                () -> VoteResultService.getCombinedStake(Long.MAX_VALUE, 1, ACTIVATION_HEIGHT));
    }

    @Test
    void addVoteStakeUsesLegacyOverflowBeforeActivation() {
        assertEquals(Long.MIN_VALUE, VoteResultService.addVoteStake(Long.MAX_VALUE, 1, PRE_ACTIVATION_HEIGHT));
    }

    @Test
    void addVoteStakeThrowsOnOverflowAtActivation() {
        assertThrows(ArithmeticException.class,
                () -> VoteResultService.addVoteStake(Long.MAX_VALUE, 1, ACTIVATION_HEIGHT));
    }

    @Test
    void addBlindVoteListStakeUsesLegacyOverflowBeforeActivation() {
        assertEquals(Long.MIN_VALUE, VoteResultService.addBlindVoteListStake(Long.MAX_VALUE,
                1,
                PRE_ACTIVATION_HEIGHT));
    }

    @Test
    void addBlindVoteListStakeThrowsOnOverflowAtActivation() {
        assertThrows(ArithmeticException.class,
                () -> VoteResultService.addBlindVoteListStake(Long.MAX_VALUE, 1, ACTIVATION_HEIGHT));
    }

    @Test
    void getSumIssuanceUsesLegacyOverflowBeforeActivation() {
        Set<EvaluatedProposal> evaluatedProposals = Set.of(
                acceptedIssuanceProposal(Long.MAX_VALUE),
                acceptedIssuanceProposal(1));

        assertEquals(Long.MIN_VALUE, VoteResultService.getSumIssuance(evaluatedProposals, PRE_ACTIVATION_HEIGHT));
    }

    @Test
    void getSumIssuanceThrowsOnOverflowAtActivation() {
        Set<EvaluatedProposal> evaluatedProposals = Set.of(
                acceptedIssuanceProposal(Long.MAX_VALUE),
                acceptedIssuanceProposal(1));

        assertThrows(ArithmeticException.class,
                () -> VoteResultService.getSumIssuance(evaluatedProposals, ACTIVATION_HEIGHT));
    }

    @Test
    void getDecryptedBallotsWithMeritsMatchingBlindVoteListDecryptsExactMajorityPayload() throws Exception {
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        BlindVote honestBlindVote = blindVote(secretKey, true);
        DecryptedBallotsWithMerits forgedFirstDecryptedBallotsWithMerits =
                decryptedBallotsWithMerits(proposal, false);
        VoteResultService voteResultService = voteResultService(secretKey, proposal);

        Set<DecryptedBallotsWithMerits> result = voteResultService.getDecryptedBallotsWithMeritsMatchingBlindVoteList(
                Set.of(forgedFirstDecryptedBallotsWithMerits),
                List.of(honestBlindVote),
                mock(Cycle.class),
                ACTIVATION_HEIGHT);

        assertEquals(1, result.size());
        Vote vote = result.iterator().next().getVote(PROPOSAL_TX_ID).orElseThrow();
        assertTrue(vote.isAccepted());
    }

    @Test
    void getDecryptedBallotsWithMeritsMatchingBlindVoteListDropsOrphanDecryptedBallots() throws Exception {
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        DecryptedBallotsWithMerits orphanDecryptedBallotsWithMerits = decryptedBallotsWithMerits(proposal, true);
        VoteResultService voteResultService = voteResultService(secretKey, proposal);

        Set<DecryptedBallotsWithMerits> result = voteResultService.getDecryptedBallotsWithMeritsMatchingBlindVoteList(
                Set.of(orphanDecryptedBallotsWithMerits),
                List.of(),
                mock(Cycle.class),
                ACTIVATION_HEIGHT);

        assertTrue(result.isEmpty());
        assertTrue(voteResultService.getInvalidDecryptedBallotsWithMeritItems()
                .contains(orphanDecryptedBallotsWithMerits));
    }

    @Test
    void getDecryptedBallotsWithMeritsMatchingBlindVoteListDropsMissingVoteRevealData() throws Exception {
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        BlindVote blindVote = blindVote(secretKey, true);
        DecryptedBallotsWithMerits decryptedBallotsWithMerits = decryptedBallotsWithMerits(proposal, true);
        VoteResultService voteResultService = voteResultService(Set.of(), proposal);

        Set<DecryptedBallotsWithMerits> result = voteResultService.getDecryptedBallotsWithMeritsMatchingBlindVoteList(
                Set.of(decryptedBallotsWithMerits),
                List.of(blindVote),
                mock(Cycle.class),
                ACTIVATION_HEIGHT);

        assertTrue(result.isEmpty());
        assertTrue(voteResultService.getInvalidDecryptedBallotsWithMeritItems()
                .contains(decryptedBallotsWithMerits));
    }

    @Test
    void getVoteRevealDataSetUsesOnlyBlockchainData() throws Exception {
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        DaoStateService daoStateService = mock(DaoStateService.class);
        PeriodService periodService = mock(PeriodService.class);
        BlindVoteListService blindVoteListService = mock(BlindVoteListService.class);
        configureVoteRevealBlockchainData(daoStateService, periodService, secretKey);
        VoteResultService voteResultService = voteResultService(daoStateService,
                periodService,
                blindVoteListService,
                proposal);

        Set<DecryptedBallotsWithMerits> result = voteResultService.getVoteRevealDataSet(ACTIVATION_HEIGHT);

        assertEquals(1, result.size());
        DecryptedBallotsWithMerits voteRevealData = result.iterator().next();
        assertEquals(123_456, voteRevealData.getStake());
        assertTrue(voteRevealData.getBallotList().isEmpty());
        assertTrue(voteRevealData.getMeritList().getList().isEmpty());
        verifyNoInteractions(blindVoteListService);
    }

    @Test
    void getDecryptedBallotsWithMeritsMatchingBlindVoteListKeepsBallotAndStakeWhenMeritIsMalformed()
            throws Exception {
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        BlindVote malformedBlindVote = blindVoteWithMalformedMerit(secretKey, false);
        DecryptedBallotsWithMerits voteRevealData = decryptedBallotsWithMerits(proposal, false);
        VoteResultService voteResultService = voteResultService(secretKey, proposal);

        Set<DecryptedBallotsWithMerits> result = voteResultService.getDecryptedBallotsWithMeritsMatchingBlindVoteList(
                Set.of(voteRevealData),
                List.of(malformedBlindVote),
                mock(Cycle.class),
                ACTIVATION_HEIGHT);

        assertEquals(1, result.size());
        DecryptedBallotsWithMerits decryptedBallotsWithMerits = result.iterator().next();
        Vote vote = decryptedBallotsWithMerits.getVote(PROPOSAL_TX_ID).orElseThrow();
        assertFalse(vote.isAccepted());
        assertEquals(123_456, decryptedBallotsWithMerits.getStake());
        assertTrue(decryptedBallotsWithMerits.getMeritList().getList().isEmpty());
    }

    @Test
    void duplicateProposalTxIdDropsOnlyMalformedVoterFromActivation() throws Exception {
        SecretKey malformedVoteSecretKey = BlindVoteConsensus.createSecretKey();
        SecretKey honestVoteSecretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        BlindVote malformedBlindVote = blindVoteWithDuplicateProposalTxId(malformedVoteSecretKey);
        BlindVote honestBlindVote = withTxId(blindVote(honestVoteSecretKey, true), SECOND_BLIND_VOTE_TX_ID);
        DecryptedBallotsWithMerits malformedVoteRevealData = voteRevealData(BLIND_VOTE_TX_ID,
                VOTE_REVEAL_TX_ID,
                proposal);
        DecryptedBallotsWithMerits honestVoteRevealData = voteRevealData(SECOND_BLIND_VOTE_TX_ID,
                SECOND_VOTE_REVEAL_TX_ID,
                proposal);
        VoteResultService voteResultService = voteResultService(Set.of(
                voteRevealTxOutput(VOTE_REVEAL_TX_ID, malformedVoteSecretKey),
                voteRevealTxOutput(SECOND_VOTE_REVEAL_TX_ID, honestVoteSecretKey)), proposal);

        Set<DecryptedBallotsWithMerits> result = voteResultService.getDecryptedBallotsWithMeritsMatchingBlindVoteList(
                Set.of(malformedVoteRevealData, honestVoteRevealData),
                List.of(malformedBlindVote, honestBlindVote),
                mock(Cycle.class),
                DaoHardFork.getDuplicateVoteProposalTxIdValidationActivationHeight());

        assertEquals(1, result.size());
        DecryptedBallotsWithMerits honestResult = result.iterator().next();
        assertEquals(SECOND_BLIND_VOTE_TX_ID, honestResult.getBlindVoteTxId());
        assertTrue(honestResult.getVote(PROPOSAL_TX_ID).orElseThrow().isAccepted());
        assertEquals(1, voteResultService.getVoteResultExceptions().size());
        assertInstanceOf(VoteResultException.DuplicateVoteProposalTxIdException.class,
                voteResultService.getVoteResultExceptions().get(0).getCause());
    }

    @Test
    void duplicateProposalTxIdPreservesCycleAbortBeforeActivation() throws Exception {
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        BlindVote malformedBlindVote = blindVoteWithDuplicateProposalTxId(secretKey);
        DecryptedBallotsWithMerits voteRevealData = voteRevealData(BLIND_VOTE_TX_ID, VOTE_REVEAL_TX_ID, proposal);
        VoteResultService voteResultService = voteResultService(secretKey, proposal);

        assertThrows(IllegalStateException.class,
                () -> voteResultService.getDecryptedBallotsWithMeritsMatchingBlindVoteList(
                        Set.of(voteRevealData),
                        List.of(malformedBlindVote),
                        mock(Cycle.class),
                        DaoHardFork.getDuplicateVoteProposalTxIdValidationActivationHeight() - 1));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(booleans = {true, false})
    void resultLogsAreIndependentOfTheLocalBallot(Boolean accepted) throws Exception {
        SecretKey key = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "link", null).cloneProposal(PROPOSAL_TX_ID);
        Ballot localBallot = new Ballot(proposal);
        BallotListService localBallots = mock(BallotListService.class);
        when(localBallots.getValidBallotsOfCycle()).thenReturn(List.of(localBallot));
        VoteResultService service = voteResultService(Set.of(voteRevealTxOutput(key)), localBallots);
        var entry = protobuf.VoteWithProposalTxId.newBuilder().setProposalTxId(PROPOSAL_TX_ID);
        if (accepted != null) {
            entry.setVote(protobuf.Vote.newBuilder().setAccepted(accepted));
        }
        byte[] plaintext = protobuf.VoteWithProposalTxIdList.newBuilder().addItem(entry).build().toByteArray();
        List<BlindVote> blindVotes = List.of(blindVote(plaintext, key));
        var reveal = Set.of(voteRevealData(BLIND_VOTE_TX_ID, VOTE_REVEAL_TX_ID, proposal));
        Cycle cycle = mock(Cycle.class);
        Runnable reconstruct = () -> {
            var result = service.getDecryptedBallotsWithMeritsMatchingBlindVoteList(reveal, blindVotes, cycle,
                    ACTIVATION_HEIGHT);
            assertEquals(1, result.size());
            assertEquals(accepted, result.iterator().next().getVote(PROPOSAL_TX_ID).map(Vote::isAccepted).orElse(null));
            service.getVoteWithStakeListByProposalMap(result, ACTIVATION_HEIGHT);
        };

        List<String> withoutLocalVote = LogCapture.captureMessages(VoteResultService.class, reconstruct);
        localBallot.setVote(new Vote(!Boolean.TRUE.equals(accepted)));
        assertEquals(withoutLocalVote, LogCapture.captureMessages(VoteResultService.class, reconstruct));
        if (accepted != null) {
            String revealedChoice = accepted ? "accepted" : "rejected";
            assertAll(
                    () -> assertTrue(withoutLocalVote.stream().anyMatch(message ->
                            message.contains(VOTE_REVEAL_TX_ID) && message.contains(PROPOSAL_TX_ID + "=" + revealedChoice)),
                            "published choice in reveal diagnostic"),
                    () -> assertTrue(withoutLocalVote.stream().anyMatch(message ->
                            message.contains(PROPOSAL_TX_ID) && message.contains("vote=" + revealedChoice)),
                            "published choice in stake diagnostic"));
        }
    }

    @Test
    void missingBallotDiagnosticKeepsKnownRevealedChoice() throws Exception {
        SecretKey key = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "link", null).cloneProposal(PROPOSAL_TX_ID);
        BallotListService localBallots = mock(BallotListService.class);
        when(localBallots.getValidBallotsOfCycle()).thenReturn(List.of(new Ballot(proposal)));
        VoteResultService service = voteResultService(Set.of(voteRevealTxOutput(key)), localBallots);
        var reveal = Set.of(voteRevealData(BLIND_VOTE_TX_ID, VOTE_REVEAL_TX_ID, proposal));
        Cycle cycle = mock(Cycle.class);
        List<String> errors = new ArrayList<>();
        for (boolean accepted : List.of(true, false)) {
            var votes = protobuf.VoteWithProposalTxIdList.parseFrom(voteWithProposalTxIdListBytes(accepted))
                    .toBuilder()
                    .addItem(protobuf.VoteWithProposalTxId.newBuilder().setProposalTxId(IGNORED_PROPOSAL_TX_ID));
            List<BlindVote> blindVotes = List.of(blindVote(votes.build().toByteArray(), key));
            List<String> messages = LogCapture.captureMessages(VoteResultService.class, () ->
                    assertTrue(service.getDecryptedBallotsWithMeritsMatchingBlindVoteList(
                            reveal, blindVotes, cycle, ACTIVATION_HEIGHT).isEmpty()));
            errors.add(messages.stream()
                    .filter(message -> message.contains(VOTE_REVEAL_TX_ID)
                            && message.contains(PROPOSAL_TX_ID) && message.contains(IGNORED_PROPOSAL_TX_ID))
                    .findFirst().orElseThrow());
        }
        assertNotEquals(errors.get(0), errors.get(1), "known published choice in missing-ballot diagnostic");
    }

    @Test
    void identicalPersistedBallotProposalsAreMergedDuringResultReconstruction() throws Exception {
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        BallotListService ballotListService = persistedBallotListService(List.of(
                new Ballot(proposal, new Vote(false)),
                new Ballot(proposal, new Vote(true))));
        VoteResultService voteResultService = voteResultService(
                Set.of(voteRevealTxOutput(secretKey)), ballotListService);

        Set<DecryptedBallotsWithMerits> result = voteResultService
                .getDecryptedBallotsWithMeritsMatchingBlindVoteList(
                        Set.of(voteRevealData(BLIND_VOTE_TX_ID, VOTE_REVEAL_TX_ID, proposal)),
                        List.of(blindVote(secretKey, true)),
                        mock(Cycle.class),
                        DaoHardFork.getDuplicateVoteProposalTxIdValidationActivationHeight());

        assertEquals(1, result.size());
        assertTrue(result.iterator().next().getVote(PROPOSAL_TX_ID).orElseThrow().isAccepted());
    }

    @Test
    void conflictingPersistedBallotProposalsRaiseIntegrityFailure() throws Exception {
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal firstProposal = new GenericProposal("first", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        Proposal secondProposal = new GenericProposal("second", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        BallotListService ballotListService = persistedBallotListService(List.of(
                new Ballot(firstProposal),
                new Ballot(secondProposal)));
        VoteResultService voteResultService = voteResultService(
                Set.of(voteRevealTxOutput(secretKey)), ballotListService);

        assertThrows(VoteResultException.ConflictingBallotProposalException.class,
                () -> voteResultService.getDecryptedBallotsWithMeritsMatchingBlindVoteList(
                        Set.of(voteRevealData(BLIND_VOTE_TX_ID, VOTE_REVEAL_TX_ID, firstProposal)),
                        List.of(blindVote(secretKey, true)),
                        mock(Cycle.class),
                        DaoHardFork.getDuplicateVoteProposalTxIdValidationActivationHeight()));
        assertTrue(voteResultService.getVoteResultExceptions().isEmpty());
    }

    @Test
    void getBlindVoteListForMajorityHashDropsMalformedMeritBeforeActivation() throws Exception {
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        BlindVote malformedBlindVote = blindVoteWithMalformedMerit(secretKey, true);
        DaoStateService daoStateService = mock(DaoStateService.class);
        PeriodService periodService = mock(PeriodService.class);
        BlindVoteListService blindVoteListService = mock(BlindVoteListService.class);
        when(blindVoteListService.getBlindVotesInPhaseAndCycle()).thenReturn(List.of(malformedBlindVote));
        VoteResultService voteResultService = voteResultService(daoStateService,
                periodService,
                blindVoteListService,
                proposal);

        Map<String, byte[]> voteRevealOpReturnDataByBlindVoteTxId = Map.of(
                BLIND_VOTE_TX_ID,
                VoteRevealConsensus.getOpReturnData(new byte[20], secretKey));

        List<BlindVote> result =
                voteResultService.getBlindVoteListForMajorityHash(voteRevealOpReturnDataByBlindVoteTxId,
                        DaoHardFork.getBlindVoteMeritDecryptabilityActivationHeight() - 1);

        assertTrue(result.isEmpty());
    }

    @Test
    void getBlindVoteListForMajorityHashKeepsHonestPayloadBeforeActivation() throws Exception {
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        BlindVote honestBlindVote = blindVote(secretKey, true);
        DaoStateService daoStateService = mock(DaoStateService.class);
        PeriodService periodService = mock(PeriodService.class);
        BlindVoteListService blindVoteListService = mock(BlindVoteListService.class);
        when(blindVoteListService.getBlindVotesInPhaseAndCycle()).thenReturn(List.of(honestBlindVote));
        VoteResultService voteResultService = voteResultService(daoStateService,
                periodService,
                blindVoteListService,
                proposal);

        Map<String, byte[]> voteRevealOpReturnDataByBlindVoteTxId = Map.of(
                BLIND_VOTE_TX_ID,
                VoteRevealConsensus.getOpReturnData(new byte[20], secretKey));

        List<BlindVote> result =
                voteResultService.getBlindVoteListForMajorityHash(voteRevealOpReturnDataByBlindVoteTxId,
                        DaoHardFork.getBlindVoteMeritDecryptabilityActivationHeight() - 1);

        assertEquals(List.of(honestBlindVote), result);
    }

    @Test
    void getBlindVoteListForMajorityHashKeepsPayloadWithoutObservedVoteRevealBeforeActivation() throws Exception {
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        // The payload has malformed merit, but since no vote reveal is on-chain we cannot yet judge it.
        // It must be kept because it may still be needed to reconstruct the majority hash.
        BlindVote malformedBlindVote = blindVoteWithMalformedMerit(secretKey, true);
        DaoStateService daoStateService = mock(DaoStateService.class);
        PeriodService periodService = mock(PeriodService.class);
        BlindVoteListService blindVoteListService = mock(BlindVoteListService.class);
        when(blindVoteListService.getBlindVotesInPhaseAndCycle()).thenReturn(List.of(malformedBlindVote));
        VoteResultService voteResultService = voteResultService(daoStateService,
                periodService,
                blindVoteListService,
                proposal);

        List<BlindVote> result = voteResultService.getBlindVoteListForMajorityHash(Map.of(),
                DaoHardFork.getBlindVoteMeritDecryptabilityActivationHeight() - 1);

        assertEquals(List.of(malformedBlindVote), result);
    }

    @Test
    void getBlindVoteListForMajorityHashKeepsMalformedCommittedPayloadFromActivation() throws Exception {
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        BlindVote malformedBlindVote = blindVoteWithMalformedMerit(secretKey, true);
        DaoStateService daoStateService = mock(DaoStateService.class);
        PeriodService periodService = mock(PeriodService.class);
        BlindVoteListService blindVoteListService = mock(BlindVoteListService.class);
        when(blindVoteListService.getBlindVotesInPhaseAndCycle()).thenReturn(List.of(malformedBlindVote));
        VoteResultService voteResultService = voteResultService(daoStateService,
                periodService,
                blindVoteListService,
                proposal);

        Map<String, byte[]> voteRevealOpReturnDataByBlindVoteTxId = Map.of(
                BLIND_VOTE_TX_ID,
                VoteRevealConsensus.getOpReturnData(new byte[20], secretKey));

        List<BlindVote> result =
                voteResultService.getBlindVoteListForMajorityHash(voteRevealOpReturnDataByBlindVoteTxId,
                        DaoHardFork.getBlindVoteMeritDecryptabilityActivationHeight());

        assertEquals(List.of(malformedBlindVote), result);
    }

    @Test
    void legacyMeritFilterKeepsHonestSameTxIdPayloadBeforeActivation() throws Exception {
        // Regression test for report19: attacker delivers a same-txid forged blind vote payload with a
        // malformed encryptedMeritList alongside the honest payload. Before the new activation, preserve the
        // pre-filter behavior which drops the forged payload before majority matching.
        int chainHeight = DaoHardFork.getBlindVoteMeritDecryptabilityActivationHeight() - 1;
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        BlindVote honestBlindVote = blindVote(secretKey, false);
        BlindVote forgedBlindVote = blindVoteWithMalformedMerit(secretKey, false);
        byte[] majorityBlindVoteListHash = VoteRevealConsensus.getHashOfBlindVoteList(List.of(honestBlindVote),
                chainHeight);

        DaoStateService daoStateService = mock(DaoStateService.class);
        PeriodService periodService = mock(PeriodService.class);
        BlindVoteListService blindVoteListService = mock(BlindVoteListService.class);
        when(blindVoteListService.getBlindVotesInPhaseAndCycle())
                .thenReturn(List.of(forgedBlindVote, honestBlindVote));
        configureVoteRevealBlockchainData(daoStateService,
                periodService,
                secretKey,
                majorityBlindVoteListHash,
                chainHeight);
        when(periodService.getFirstBlockOfPhase(chainHeight, DaoPhase.Phase.RESULT))
                .thenReturn(chainHeight);
        VoteResultService voteResultService = voteResultService(daoStateService,
                periodService,
                blindVoteListService,
                proposal);
        Block block = mock(Block.class);
        when(block.getHeight()).thenReturn(chainHeight);

        voteResultService.onParseBlockComplete(block);

        // The forged payload was filtered out, majority hash matched, and the honest payload was decrypted
        // into a valid DecryptedBallotsWithMerits set. We do not verify downstream steps
        // (addEvaluatedProposalSet, proposal evaluation) because they require more mocking of param values
        // unrelated to the reported issue.
        verify(daoStateService).addDecryptedBallotsWithMeritsSet(anySet());
    }

    @Test
    void malformedMeritCommittedByMajorityDoesNotPreventVoteResultFromActivation() throws Exception {
        int chainHeight = DaoHardFork.getBlindVoteMeritDecryptabilityActivationHeight();
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        BlindVote malformedBlindVote = blindVoteWithMalformedMerit(secretKey, false);
        byte[] majorityBlindVoteListHash = VoteRevealConsensus.getHashOfBlindVoteList(
                List.of(malformedBlindVote), chainHeight);

        DaoStateService daoStateService = mock(DaoStateService.class);
        PeriodService periodService = mock(PeriodService.class);
        BlindVoteListService blindVoteListService = mock(BlindVoteListService.class);
        when(blindVoteListService.getBlindVotesInPhaseAndCycle()).thenReturn(List.of(malformedBlindVote));
        configureVoteRevealBlockchainData(daoStateService,
                periodService,
                secretKey,
                majorityBlindVoteListHash,
                chainHeight);
        when(periodService.getFirstBlockOfPhase(chainHeight, DaoPhase.Phase.RESULT)).thenReturn(chainHeight);
        VoteResultService voteResultService = voteResultService(daoStateService,
                periodService,
                blindVoteListService,
                proposal);
        Block block = mock(Block.class);
        when(block.getHeight()).thenReturn(chainHeight);

        voteResultService.onParseBlockComplete(block);

        verify(daoStateService).addDecryptedBallotsWithMeritsSet(anySet());
    }

    @Test
    void proposalIgnoredByEveryVoterGetsNoEvaluatedProposal() throws Exception {
        Proposal votedProposal = new GenericProposal("voted", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        Proposal ignoredProposal = new GenericProposal("ignored", "https://bisq.network", null)
                .cloneProposal(IGNORED_PROPOSAL_TX_ID);
        // The voter lists both proposals, but casts no vote for the ignored one.
        byte[] voteListBytes = protobuf.VoteWithProposalTxIdList.newBuilder()
                .addItem(protobuf.VoteWithProposalTxId.newBuilder()
                        .setProposalTxId(PROPOSAL_TX_ID)
                        .setVote(protobuf.Vote.newBuilder().setAccepted(true)))
                .addItem(protobuf.VoteWithProposalTxId.newBuilder()
                        .setProposalTxId(IGNORED_PROPOSAL_TX_ID))
                .build()
                .toByteArray();

        Set<EvaluatedProposal> evaluatedProposals = evaluatedProposalsOfVoteResult(voteListBytes,
                List.of(votedProposal, ignoredProposal));

        assertEquals(Set.of(PROPOSAL_TX_ID), evaluatedProposals.stream()
                .map(EvaluatedProposal::getProposalTxId)
                .collect(Collectors.toSet()));
        assertTrue(evaluatedProposals.iterator().next().isAccepted());
    }

    @Test
    void validProposalNotNamedByVoterGetsRejectVote() throws Exception {
        Proposal votedProposal = new GenericProposal("voted", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        Proposal unnamedProposal = new GenericProposal("unnamed", "https://bisq.network", null)
                .cloneProposal(IGNORED_PROPOSAL_TX_ID);
        // The voter's list does not contain the second valid proposal of the cycle.
        byte[] voteListBytes = voteWithProposalTxIdListBytes(true);

        Set<EvaluatedProposal> evaluatedProposals = evaluatedProposalsOfVoteResult(voteListBytes,
                List.of(votedProposal, unnamedProposal));

        EvaluatedProposal unnamed = evaluatedProposals.stream()
                .filter(evaluatedProposal -> evaluatedProposal.getProposalTxId().equals(IGNORED_PROPOSAL_TX_ID))
                .findAny()
                .orElseThrow();
        assertEquals(2, evaluatedProposals.size());
        assertFalse(unnamed.isAccepted());
        assertEquals(0, unnamed.getProposalVoteResult().getNumAcceptedVotes());
        assertEquals(1, unnamed.getProposalVoteResult().getNumRejectedVotes());
        assertEquals(123_456, unnamed.getProposalVoteResult().getStakeOfRejectedVotes());
    }

    @Test
    void sameTxIdDuplicateSelectsMeritDecryptablePayloadFromActivation() throws Exception {
        int chainHeight = DaoHardFork.getBlindVoteMeritDecryptabilityActivationHeight();
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        BlindVote honestBlindVote = blindVote(secretKey, true);
        BlindVote forgedBlindVote = blindVoteWithMalformedMerit(secretKey, true);
        List<BlindVote> committedBlindVotes = BlindVoteConsensus.getSortedBlindVoteListOfCycle(
                List.of(forgedBlindVote, honestBlindVote), chainHeight);
        DecryptedBallotsWithMerits voteRevealData = voteRevealData(BLIND_VOTE_TX_ID,
                VOTE_REVEAL_TX_ID,
                proposal);
        VoteResultService voteResultService = voteResultService(secretKey, proposal);

        Set<DecryptedBallotsWithMerits> result = voteResultService.getDecryptedBallotsWithMeritsMatchingBlindVoteList(
                Set.of(voteRevealData),
                committedBlindVotes,
                mock(Cycle.class),
                chainHeight);

        assertEquals(1, result.size());
        assertTrue(result.iterator().next().getVote(PROPOSAL_TX_ID).orElseThrow().isAccepted());
        assertTrue(voteResultService.getVoteResultExceptions().isEmpty());
    }

    @Test
    void recordsAFailedResultWhenTheMajorityBlindVoteListCannotBeReconstructed() throws Exception {
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        Proposal proposal = new GenericProposal("name", "https://bisq.network", null)
                .cloneProposal(PROPOSAL_TX_ID);
        BlindVote missingBlindVote = blindVote(secretKey, false);
        byte[] majorityBlindVoteListHash = VoteRevealConsensus.getHashOfBlindVoteList(List.of(missingBlindVote),
                ACTIVATION_HEIGHT);
        DaoStateService daoStateService = mock(DaoStateService.class);
        PeriodService periodService = mock(PeriodService.class);
        BlindVoteListService blindVoteListService = mock(BlindVoteListService.class);
        when(blindVoteListService.getBlindVotesInPhaseAndCycle()).thenReturn(List.of());
        configureVoteRevealBlockchainData(daoStateService,
                periodService,
                secretKey,
                majorityBlindVoteListHash);
        when(periodService.getFirstBlockOfPhase(ACTIVATION_HEIGHT, DaoPhase.Phase.RESULT))
                .thenReturn(ACTIVATION_HEIGHT);
        VoteResultService voteResultService = voteResultService(daoStateService,
                periodService,
                blindVoteListService,
                proposal);
        Block block = mock(Block.class);
        when(block.getHeight()).thenReturn(ACTIVATION_HEIGHT);

        voteResultService.onParseBlockComplete(block);

        List<VoteResultException> exceptions = voteResultService.getVoteResultExceptions();
        assertEquals(1, exceptions.size());
        assertTrue(exceptions.get(0).getCause().getMessage()
                .startsWith("We could not find a list which matches the majority"));
        verify(daoStateService, never()).addDecryptedBallotsWithMeritsSet(anySet());
        verify(daoStateService, never()).addEvaluatedProposalSet(anySet());
    }

    @Test
    void getVoteWithStakeListByProposalMapDerivesMeritOncePerBlindVote() {
        ECKey key = new ECKey();
        int blindVoteHeight = ACTIVATION_HEIGHT - 10;
        Issuance issuance = new Issuance(COMPENSATION_TX_ID,
                blindVoteHeight,
                100_000,
                Utilities.encodeToHex(key.getPubKey()),
                IssuanceType.COMPENSATION);

        DaoStateService daoStateService = mock(DaoStateService.class);
        Tx blindVoteTx = mock(Tx.class);
        when(blindVoteTx.getBlockHeight()).thenReturn(blindVoteHeight);
        when(daoStateService.getTx(BLIND_VOTE_TX_ID)).thenReturn(Optional.of(blindVoteTx));
        when(daoStateService.getIssuance(COMPENSATION_TX_ID, IssuanceType.COMPENSATION))
                .thenReturn(Optional.of(issuance));

        Proposal firstProposal = mock(Proposal.class);
        Proposal secondProposal = mock(Proposal.class);
        BallotList ballotList = new BallotList(List.of(new Ballot(firstProposal, new Vote(true)),
                new Ballot(secondProposal, new Vote(true))));
        Merit merit = new Merit(issuance, key.sign(Sha256Hash.wrap(BLIND_VOTE_TX_ID)).encodeToDER());
        DecryptedBallotsWithMerits decryptedBallotsWithMerits = new DecryptedBallotsWithMerits(HASH_OF_BLIND_VOTE_LIST,
                BLIND_VOTE_TX_ID,
                VOTE_REVEAL_TX_ID,
                123_456,
                ballotList,
                new MeritList(List.of(merit)));

        VoteResultService voteResultService = voteResultService(daoStateService,
                mock(PeriodService.class),
                mock(BlindVoteListService.class),
                firstProposal);

        Map<Proposal, ?> voteWithStakeByProposalMap = voteResultService.getVoteWithStakeListByProposalMap(
                Set.of(decryptedBallotsWithMerits), ACTIVATION_HEIGHT);

        assertEquals(Set.of(firstProposal, secondProposal), voteWithStakeByProposalMap.keySet());
        // The merit stake belongs to the blind vote, so the two ballots of that blind vote must not each repeat the
        // merit signature verification.
        verify(daoStateService, times(1)).getTx(BLIND_VOTE_TX_ID);
        verify(daoStateService, times(1)).getIssuance(COMPENSATION_TX_ID, IssuanceType.COMPENSATION);
    }

    @Test
    void getVoteWithStakeListByProposalMapDerivesNoMeritForBlindVoteWithoutBallots() {
        DaoStateService daoStateService = mock(DaoStateService.class);
        DecryptedBallotsWithMerits decryptedBallotsWithMerits = new DecryptedBallotsWithMerits(HASH_OF_BLIND_VOTE_LIST,
                BLIND_VOTE_TX_ID,
                VOTE_REVEAL_TX_ID,
                123_456,
                new BallotList(new ArrayList<>()),
                new MeritList(new ArrayList<>()));

        VoteResultService voteResultService = voteResultService(daoStateService,
                mock(PeriodService.class),
                mock(BlindVoteListService.class),
                mock(Proposal.class));

        assertTrue(voteResultService.getVoteWithStakeListByProposalMap(Set.of(decryptedBallotsWithMerits),
                ACTIVATION_HEIGHT).isEmpty());
        verifyNoInteractions(daoStateService);
    }

    @Test
    void meritClaimedByTwoBlindVotesIsStillCountedTwiceBeforeHardFork3() {
        Proposal proposal = mock(Proposal.class);
        ECKey key = new ECKey();
        Issuance issuance = compensationIssuance(key);
        VoteResultService voteResultService = voteResultServiceWithTwoBlindVotes(issuance, proposal);

        Map<Proposal, List<VoteResultService.VoteWithStake>> voteWithStakeByProposalMap =
                voteResultService.getVoteWithStakeListByProposalMap(
                        twoBlindVotesClaiming(issuance, key, proposal),
                        DaoHardFork.getHardFork3ActivationHeight() - 1);

        List<VoteResultService.VoteWithStake> voteWithStakeList = voteWithStakeByProposalMap.get(proposal);
        assertEquals(2, voteWithStakeList.size());
        assertTrue(voteWithStakeList.stream()
                .allMatch(voteWithStake -> voteWithStake.getSumOfAllMerits() == ISSUANCE_AMOUNT));
    }

    @Test
    void meritClaimedByTwoBlindVotesIsDroppedFromHardFork3() {
        Proposal proposal = mock(Proposal.class);
        ECKey key = new ECKey();
        Issuance issuance = compensationIssuance(key);
        VoteResultService voteResultService = voteResultServiceWithTwoBlindVotes(issuance, proposal);

        Map<Proposal, List<VoteResultService.VoteWithStake>> voteWithStakeByProposalMap =
                voteResultService.getVoteWithStakeListByProposalMap(
                        twoBlindVotesClaiming(issuance, key, proposal),
                        DaoHardFork.getHardFork3ActivationHeight());

        List<VoteResultService.VoteWithStake> voteWithStakeList = voteWithStakeByProposalMap.get(proposal);
        assertEquals(2, voteWithStakeList.size());
        assertTrue(voteWithStakeList.stream()
                .allMatch(voteWithStake -> voteWithStake.getSumOfAllMerits() == 0));
        // The stake of both blind votes is unaffected; only the duplicated merit is dropped.
        assertTrue(voteWithStakeList.stream().allMatch(voteWithStake -> voteWithStake.getStake() == 123_456));
    }

    private static Issuance compensationIssuance(ECKey key) {
        return new Issuance(COMPENSATION_TX_ID,
                DaoHardFork.getHardFork3ActivationHeight() - 10,
                ISSUANCE_AMOUNT,
                Utilities.encodeToHex(key.getPubKey()),
                IssuanceType.COMPENSATION);
    }

    private static VoteResultService voteResultServiceWithTwoBlindVotes(Issuance issuance, Proposal proposal) {
        DaoStateService daoStateService = mock(DaoStateService.class);
        Tx blindVoteTx = mock(Tx.class);
        when(blindVoteTx.getBlockHeight()).thenReturn(DaoHardFork.getHardFork3ActivationHeight() - 10);
        when(daoStateService.getTx(BLIND_VOTE_TX_ID)).thenReturn(Optional.of(blindVoteTx));
        when(daoStateService.getTx(SECOND_BLIND_VOTE_TX_ID)).thenReturn(Optional.of(blindVoteTx));
        when(daoStateService.getIssuance(COMPENSATION_TX_ID, IssuanceType.COMPENSATION))
                .thenReturn(Optional.of(issuance));

        return voteResultService(daoStateService,
                mock(PeriodService.class),
                mock(BlindVoteListService.class),
                proposal);
    }

    private static Set<DecryptedBallotsWithMerits> twoBlindVotesClaiming(Issuance issuance,
                                                                        ECKey key,
                                                                        Proposal proposal) {
        return Set.of(decryptedBallotsWithMerits(BLIND_VOTE_TX_ID, VOTE_REVEAL_TX_ID, proposal, issuance, key),
                decryptedBallotsWithMerits(SECOND_BLIND_VOTE_TX_ID, SECOND_VOTE_REVEAL_TX_ID, proposal, issuance, key));
    }

    private static DecryptedBallotsWithMerits decryptedBallotsWithMerits(String blindVoteTxId,
                                                                        String voteRevealTxId,
                                                                        Proposal proposal,
                                                                        Issuance issuance,
                                                                        ECKey key) {
        Merit merit = new Merit(issuance, key.sign(Sha256Hash.wrap(blindVoteTxId)).encodeToDER());
        return new DecryptedBallotsWithMerits(HASH_OF_BLIND_VOTE_LIST,
                blindVoteTxId,
                voteRevealTxId,
                123_456,
                new BallotList(List.of(new Ballot(proposal, new Vote(true)))),
                new MeritList(List.of(merit)));
    }

    private static EvaluatedProposal acceptedIssuanceProposal(long requestedBsq) {
        Proposal proposal = mock(Proposal.class, withSettings().extraInterfaces(IssuanceProposal.class));
        when(((IssuanceProposal) proposal).getRequestedBsq()).thenReturn(Coin.valueOf(requestedBsq));
        return new EvaluatedProposal(true, new ProposalVoteResult(proposal, 0, 0, 0, 0, 0));
    }

    private static VoteResultService voteResultService(SecretKey secretKey, Proposal proposal) throws Exception {
        return voteResultService(Set.of(voteRevealTxOutput(secretKey)), proposal);
    }

    private static VoteResultService voteResultService(Set<TxOutput> voteRevealTxOutputs, Proposal proposal) {
        DaoStateService daoStateService = mock(DaoStateService.class);
        when(daoStateService.getVoteRevealOpReturnTxOutputs()).thenReturn(voteRevealTxOutputs);

        return voteResultService(daoStateService,
                mock(PeriodService.class),
                mock(BlindVoteListService.class),
                proposal);
    }

    private static VoteResultService voteResultService(Set<TxOutput> voteRevealTxOutputs,
                                                       BallotListService ballotListService) {
        DaoStateService daoStateService = mock(DaoStateService.class);
        when(daoStateService.getVoteRevealOpReturnTxOutputs()).thenReturn(voteRevealTxOutputs);

        return new VoteResultService(daoStateService,
                mock(PeriodService.class),
                ballotListService,
                mock(BlindVoteListService.class),
                mock(IssuanceService.class));
    }

    private static VoteResultService voteResultService(DaoStateService daoStateService,
                                                       PeriodService periodService,
                                                       BlindVoteListService blindVoteListService,
                                                       Proposal proposal) {

        BallotListService ballotListService = mock(BallotListService.class);
        when(ballotListService.getValidBallotsOfCycle()).thenReturn(List.of(new Ballot(proposal)));

        return new VoteResultService(daoStateService,
                periodService,
                ballotListService,
                blindVoteListService,
                mock(IssuanceService.class));
    }

    private static Set<EvaluatedProposal> evaluatedProposalsOfVoteResult(byte[] voteWithProposalTxIdListBytes,
                                                                       List<Proposal> validBallotProposals)
            throws Exception {
        int chainHeight = DaoHardFork.getBlindVoteMeritDecryptabilityActivationHeight();
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        BlindVote blindVote = blindVote(voteWithProposalTxIdListBytes, secretKey);
        byte[] majorityBlindVoteListHash = VoteRevealConsensus.getHashOfBlindVoteList(List.of(blindVote),
                chainHeight);

        DaoStateService daoStateService = mock(DaoStateService.class);
        PeriodService periodService = mock(PeriodService.class);
        BlindVoteListService blindVoteListService = mock(BlindVoteListService.class);
        when(blindVoteListService.getBlindVotesInPhaseAndCycle()).thenReturn(List.of(blindVote));
        configureVoteRevealBlockchainData(daoStateService,
                periodService,
                secretKey,
                majorityBlindVoteListHash,
                chainHeight);
        when(periodService.getFirstBlockOfPhase(chainHeight, DaoPhase.Phase.RESULT)).thenReturn(chainHeight);
        when(daoStateService.getParamValueAsCoin(any(Param.class), anyInt())).thenReturn(Coin.valueOf(100));
        when(daoStateService.getParamValueAsPercentDouble(any(Param.class), anyInt())).thenReturn(0.5);
        BallotListService ballotListService = mock(BallotListService.class);
        when(ballotListService.getValidBallotsOfCycle()).thenReturn(validBallotProposals.stream()
                .map(Ballot::new)
                .collect(Collectors.toList()));
        VoteResultService voteResultService = new VoteResultService(daoStateService,
                periodService,
                ballotListService,
                blindVoteListService,
                mock(IssuanceService.class));
        Block block = mock(Block.class);
        when(block.getHeight()).thenReturn(chainHeight);

        voteResultService.onParseBlockComplete(block);

        assertTrue(voteResultService.getVoteResultExceptions().isEmpty());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Set<EvaluatedProposal>> evaluatedProposals = ArgumentCaptor.forClass(Set.class);
        verify(daoStateService).addEvaluatedProposalSet(evaluatedProposals.capture());
        return evaluatedProposals.getValue();
    }

    @SuppressWarnings("unchecked")
    private static BallotListService persistedBallotListService(List<Ballot> ballots) {
        ProposalValidatorProvider validatorProvider = mock(ProposalValidatorProvider.class);
        ballots.forEach(ballot -> {
            Proposal proposal = ballot.getProposal();
            ProposalValidator validator = mock(ProposalValidator.class);
            when(validatorProvider.getValidator(proposal)).thenReturn(validator);
            when(validator.isValidForConsensus(proposal)).thenReturn(true);
        });

        PeriodService periodService = mock(PeriodService.class);
        int chainHeight = DaoHardFork.getDuplicateVoteProposalTxIdValidationActivationHeight();
        when(periodService.getChainHeight()).thenReturn(chainHeight);
        when(periodService.isTxInCorrectCycle(PROPOSAL_TX_ID, chainHeight)).thenReturn(true);

        PersistenceManager<BallotList> persistenceManager = mock(PersistenceManager.class);
        doAnswer(invocation -> {
            Consumer<BallotList> resultHandler = invocation.getArgument(0);
            resultHandler.accept(new BallotList(ballots));
            return null;
        }).when(persistenceManager).readPersisted(any(), any());

        BallotListService ballotListService = new BallotListService(mock(ProposalService.class),
                periodService,
                validatorProvider,
                persistenceManager);
        ballotListService.readPersisted(() -> {
        });
        return ballotListService;
    }

    private static void configureVoteRevealBlockchainData(DaoStateService daoStateService,
                                                          PeriodService periodService,
                                                          SecretKey secretKey) throws Exception {
        configureVoteRevealBlockchainData(daoStateService, periodService, secretKey, new byte[20]);
    }

    private static void configureVoteRevealBlockchainData(DaoStateService daoStateService,
                                                          PeriodService periodService,
                                                          SecretKey secretKey,
                                                          byte[] hashOfBlindVoteList) throws Exception {
        configureVoteRevealBlockchainData(daoStateService,
                periodService,
                secretKey,
                hashOfBlindVoteList,
                ACTIVATION_HEIGHT);
    }

    private static void configureVoteRevealBlockchainData(DaoStateService daoStateService,
                                                          PeriodService periodService,
                                                          SecretKey secretKey,
                                                          byte[] hashOfBlindVoteList,
                                                          int chainHeight) throws Exception {
        configureVoteReveals(daoStateService, periodService, chainHeight, List.of(new RevealOnChain(VOTE_REVEAL_TX_ID,
                BLIND_VOTE_TX_ID,
                123_456,
                VoteRevealConsensus.getOpReturnData(hashOfBlindVoteList, secretKey),
                blindVoteOpReturnDataOfRule(chainHeight))));
    }

    // A vote reveal transaction, the blind vote transaction whose stake it spends, and their OP_RETURN data.
    private record RevealOnChain(String voteRevealTxId,
                                 String blindVoteTxId,
                                 long stake,
                                 byte[] voteRevealOpReturnData,
                                 byte[] blindVoteOpReturnData) {
    }

    private static void configureVoteReveals(DaoStateService daoStateService,
                                             PeriodService periodService,
                                             int chainHeight,
                                             List<RevealOnChain> reveals) {
        Set<TxOutput> voteRevealTxOutputs = new HashSet<>();
        int blindVoteBlockHeight = chainHeight - 10;
        for (RevealOnChain reveal : reveals) {
            TxOutput voteRevealTxOutput = mock(TxOutput.class);
            when(voteRevealTxOutput.getTxId()).thenReturn(reveal.voteRevealTxId());
            when(voteRevealTxOutput.getOpReturnData()).thenReturn(reveal.voteRevealOpReturnData());
            voteRevealTxOutputs.add(voteRevealTxOutput);
            when(periodService.isTxInCorrectCycle(reveal.voteRevealTxId(), chainHeight)).thenReturn(true);
            when(periodService.isTxInPhase(reveal.voteRevealTxId(), DaoPhase.Phase.VOTE_REVEAL)).thenReturn(true);

            Tx voteRevealTx = mock(Tx.class);
            TxInput stakeTxInput = mock(TxInput.class);
            when(voteRevealTx.getTxInputs()).thenReturn(ImmutableList.of(stakeTxInput));
            when(daoStateService.getTx(reveal.voteRevealTxId())).thenReturn(Optional.of(voteRevealTx));

            TxOutput blindVoteStakeOutput = mock(TxOutput.class);
            when(blindVoteStakeOutput.getTxOutputType()).thenReturn(TxOutputType.BLIND_VOTE_LOCK_STAKE_OUTPUT);
            when(blindVoteStakeOutput.getTxId()).thenReturn(reveal.blindVoteTxId());
            when(blindVoteStakeOutput.getValue()).thenReturn(reveal.stake());
            when(daoStateService.getConnectedTxOutput(stakeTxInput)).thenReturn(Optional.of(blindVoteStakeOutput));
            when(periodService.isTxInPhaseAndCycle(reveal.blindVoteTxId(), DaoPhase.Phase.BLIND_VOTE, chainHeight))
                    .thenReturn(true);

            TxOutput blindVoteOpReturnOutput = mock(TxOutput.class);
            when(blindVoteOpReturnOutput.getOpReturnData()).thenReturn(reveal.blindVoteOpReturnData());
            Tx blindVoteTx = mock(Tx.class);
            when(blindVoteTx.getId()).thenReturn(reveal.blindVoteTxId());
            when(blindVoteTx.getBlockHeight()).thenReturn(blindVoteBlockHeight);
            when(blindVoteTx.getTxOutputs()).thenReturn(ImmutableList.of(blindVoteStakeOutput, blindVoteOpReturnOutput));
            when(blindVoteTx.getLastTxOutput()).thenReturn(blindVoteOpReturnOutput);
            when(daoStateService.getTx(reveal.blindVoteTxId())).thenReturn(Optional.of(blindVoteTx));
            when(daoStateService.getOptionalTxType(reveal.blindVoteTxId())).thenReturn(Optional.of(TxType.BLIND_VOTE));
        }
        when(daoStateService.getVoteRevealOpReturnTxOutputs()).thenReturn(voteRevealTxOutputs);
        when(periodService.getCurrentCycle()).thenReturn(mock(Cycle.class));
        when(periodService.isTxInCorrectCycle(blindVoteBlockHeight, chainHeight)).thenReturn(true);
        when(periodService.isInPhase(blindVoteBlockHeight, DaoPhase.Phase.BLIND_VOTE)).thenReturn(true);
    }

    // The OP_RETURN data of a blind vote transaction created with the rule of the cycle with the given result
    // evaluation height.
    private static byte[] blindVoteOpReturnDataOfRule(int resultEvaluationHeight) throws Exception {
        byte[] encryptedVotes = {0x01};
        byte[] encryptedMeritList = {0x02};
        return DaoHardFork.isBlindVotePayloadCommitmentActivated(resultEvaluationHeight) ?
                BlindVoteConsensus.getPayloadCommitmentOpReturnData(encryptedVotes, encryptedMeritList) :
                BlindVoteConsensus.getOpReturnData(BlindVoteConsensus.getHashOfEncryptedVotes(encryptedVotes));
    }

    private static TxOutput voteRevealTxOutput(SecretKey secretKey) throws Exception {
        return voteRevealTxOutput(secretKey, new byte[20]);
    }

    private static TxOutput voteRevealTxOutput(String voteRevealTxId, SecretKey secretKey) throws Exception {
        TxOutput voteRevealTxOutput = voteRevealTxOutput(secretKey);
        when(voteRevealTxOutput.getTxId()).thenReturn(voteRevealTxId);
        return voteRevealTxOutput;
    }

    private static TxOutput voteRevealTxOutput(SecretKey secretKey, byte[] hashOfBlindVoteList) throws Exception {
        TxOutput voteRevealTxOutput = mock(TxOutput.class);
        when(voteRevealTxOutput.getTxId()).thenReturn(VOTE_REVEAL_TX_ID);
        when(voteRevealTxOutput.getOpReturnData()).thenReturn(VoteRevealConsensus.getOpReturnData(hashOfBlindVoteList,
                secretKey));
        return voteRevealTxOutput;
    }

    private static DecryptedBallotsWithMerits decryptedBallotsWithMerits(Proposal proposal, boolean accepted) {
        BallotList ballotList = new BallotList(List.of(new Ballot(proposal, new Vote(accepted))));
        return new DecryptedBallotsWithMerits(HASH_OF_BLIND_VOTE_LIST,
                BLIND_VOTE_TX_ID,
                VOTE_REVEAL_TX_ID,
                123_456,
                ballotList,
                new MeritList(new ArrayList<>()));
    }

    private static BlindVote blindVote(SecretKey secretKey, boolean accepted) throws Exception {
        return blindVote(voteWithProposalTxIdListBytes(accepted), secretKey);
    }

    private static BlindVote blindVote(byte[] voteWithProposalTxIdListBytes, SecretKey secretKey) throws Exception {
        byte[] encryptedVotes = BlindVoteConsensus.getEncryptedVotes(voteWithProposalTxIdListBytes, secretKey);
        byte[] encryptedMeritList = BlindVoteConsensus.getEncryptedMeritList(protobuf.MeritList.newBuilder()
                        .build()
                        .toByteArray(),
                secretKey);
        return new BlindVote(encryptedVotes,
                BLIND_VOTE_TX_ID,
                123_456,
                encryptedMeritList,
                1_700_000_000_000L);
    }

    private static BlindVote blindVoteWithMalformedMerit(SecretKey secretKey, boolean accepted) throws Exception {
        BlindVote blindVote = blindVote(secretKey, accepted);
        return new BlindVote(blindVote.getEncryptedVotes(),
                blindVote.getTxId(),
                blindVote.getStake(),
                new byte[]{0x01},
                blindVote.getDate());
    }

    private static BlindVote blindVoteWithDuplicateProposalTxId(SecretKey secretKey) throws Exception {
        byte[] encryptedVotes = BlindVoteConsensus.getEncryptedVotes(
                voteWithDuplicateProposalTxIdListBytes(), secretKey);
        byte[] encryptedMeritList = BlindVoteConsensus.getEncryptedMeritList(
                protobuf.MeritList.newBuilder().build().toByteArray(), secretKey);
        return new BlindVote(encryptedVotes,
                BLIND_VOTE_TX_ID,
                123_456,
                encryptedMeritList,
                1_700_000_000_000L);
    }

    private static BlindVote withTxId(BlindVote blindVote, String txId) {
        return new BlindVote(blindVote.getEncryptedVotes(),
                txId,
                blindVote.getStake(),
                blindVote.getEncryptedMeritList(),
                blindVote.getDate());
    }

    private static BlindVote withStake(BlindVote blindVote, long stake) {
        return new BlindVote(blindVote.getEncryptedVotes(),
                blindVote.getTxId(),
                stake,
                blindVote.getEncryptedMeritList(),
                blindVote.getDate());
    }

    private static BlindVote withDate(BlindVote blindVote, long date) {
        return new BlindVote(blindVote.getEncryptedVotes(),
                blindVote.getTxId(),
                blindVote.getStake(),
                blindVote.getEncryptedMeritList(),
                date);
    }

    private static DecryptedBallotsWithMerits voteRevealData(String blindVoteTxId,
                                                              String voteRevealTxId,
                                                              Proposal proposal) {
        return new DecryptedBallotsWithMerits(HASH_OF_BLIND_VOTE_LIST,
                blindVoteTxId,
                voteRevealTxId,
                123_456,
                new BallotList(List.of(new Ballot(proposal, new Vote(true)))),
                new MeritList(new ArrayList<>()));
    }

    private static byte[] voteWithProposalTxIdListBytes(boolean accepted) {
        return protobuf.VoteWithProposalTxIdList.newBuilder()
                .addItem(protobuf.VoteWithProposalTxId.newBuilder()
                        .setProposalTxId(PROPOSAL_TX_ID)
                        .setVote(protobuf.Vote.newBuilder()
                                .setAccepted(accepted)))
                .build()
                .toByteArray();
    }

    private static byte[] voteWithDuplicateProposalTxIdListBytes() {
        return protobuf.VoteWithProposalTxIdList.newBuilder()
                .addItem(protobuf.VoteWithProposalTxId.newBuilder()
                        .setProposalTxId(PROPOSAL_TX_ID)
                        .setVote(protobuf.Vote.newBuilder().setAccepted(true)))
                .addItem(protobuf.VoteWithProposalTxId.newBuilder()
                        .setProposalTxId(PROPOSAL_TX_ID)
                        .setVote(protobuf.Vote.newBuilder().setAccepted(false)))
                .build()
                .toByteArray();
    }
}
