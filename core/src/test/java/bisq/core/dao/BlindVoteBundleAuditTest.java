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

package bisq.core.dao;

import bisq.core.dao.governance.blindvote.BlindVote;
import bisq.core.dao.governance.blindvote.BlindVoteConsensus;
import bisq.core.dao.governance.blindvote.VoteWithProposalTxIdList;
import bisq.core.dao.governance.blindvote.storage.BlindVotePayload;
import bisq.core.dao.governance.merit.MeritConsensus;
import bisq.core.dao.governance.votereveal.VoteRevealConsensus;
import bisq.core.dao.state.model.DaoState;
import bisq.core.dao.state.model.blockchain.Tx;
import bisq.core.dao.state.model.governance.Cycle;
import bisq.core.dao.state.model.governance.DaoPhase;
import bisq.core.dao.state.model.governance.Issuance;
import bisq.core.dao.state.model.governance.IssuanceType;
import bisq.core.dao.state.model.governance.Merit;
import bisq.core.dao.state.model.governance.MeritList;

import bisq.common.config.BaseCurrencyNetwork;
import bisq.common.config.Config;

import com.google.common.collect.ImmutableList;
import com.google.protobuf.ByteString;

import javax.crypto.SecretKey;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mockStatic;

class BlindVoteBundleAuditTest {
    private static final String VOTE_ID = "01".repeat(32);
    private final DaoState state = new DaoState();
    private final SecretKey key = BlindVoteConsensus.createSecretKey();

    @Test
    void equivalentCommittedPayloadsCountOnceAndAnEligibleRevealNeedsItsPayload() throws Exception {
        Cycle cycle = addCycle(true);
        byte[] votes = BlindVoteConsensus.getEncryptedVotes(new VoteWithProposalTxIdList(List.of()).encodeCanonical(), key);
        byte[] merits = BlindVoteConsensus.getEncryptedMeritList(new MeritList(List.of()).encodeCanonical(), key);
        addBlindVote(cycle, BlindVoteConsensus.getPayloadCommitmentOpReturnData(votes, merits));
        List<Tx> reveals = List.of(reveal(cycle));
        var first = payload(votes, merits, 1);
        var second = payload(votes, merits, 2);

        assertEquals(new BlindVoteBundleAudit.Counts(1, 1, 1, 0, 0),
                BlindVoteBundleAudit.audit(state, List.of(first, second), reveals));
        assertThrows(AssertionError.class, () -> BlindVoteBundleAudit.audit(state, List.of(), reveals));
        assertThrows(AssertionError.class, () -> BlindVoteBundleAudit.audit(state, List.of(first, first), reveals));

        // A different merit ciphertext can decrypt with the same key and still violate the transaction commitment.
        Issuance issuance = new Issuance("03".repeat(32), cycle.getHeightOfFirstBlock() - 1,
                100, null, IssuanceType.COMPENSATION);
        MeritList otherClaims = new MeritList(List.of(new Merit(issuance, new byte[0])));
        byte[] differentMerits = BlindVoteConsensus.getEncryptedMeritList(otherClaims.encodeCanonical(), key);
        assertEquals(1, MeritConsensus.decryptMeritList(differentMerits, key).getList().size());
        assertThrows(AssertionError.class, () ->
                BlindVoteBundleAudit.audit(state, List.of(first, payload(votes, differentMerits, 3)), List.of()));
    }

    @Test
    void legacyRevealInAnActivatedCycleOnlyUnlocksStake() throws Exception {
        Cycle cycle = addCycle(true);
        addBlindVote(cycle, BlindVoteConsensus.getOpReturnData(new byte[20]));
        assertEquals(new BlindVoteBundleAudit.Counts(0, 0, 0, 0, 1),
                BlindVoteBundleAudit.audit(state, List.of(), List.of(reveal(cycle))));
    }

    @Test
    void historicalBundlesStillRequireUniqueTransactionIdsAndPayloadsForReveals() throws Exception {
        Cycle cycle = addCycle(false);
        byte[] votes = {1};
        byte[] merits = {2};
        addBlindVote(cycle, BlindVoteConsensus.getOpReturnData(BlindVoteConsensus.getHashOfEncryptedVotes(votes)));
        assertThrows(AssertionError.class, () ->
                BlindVoteBundleAudit.audit(state, List.of(payload(votes, merits, 1), payload(votes, merits, 2)), List.of()));
        assertThrows(AssertionError.class, () -> BlindVoteBundleAudit.audit(state, List.of(), List.of(reveal(cycle))));
    }

    private Cycle addCycle(boolean activated) {
        int activation;
        try (MockedStatic<Config> config = mockStatic(Config.class)) {
            config.when(Config::baseCurrencyNetwork).thenReturn(BaseCurrencyNetwork.BTC_MAINNET);
            activation = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        }
        Cycle cycle = new Cycle(activation - (activated ? 10 : 11), ImmutableList.of(
                new DaoPhase(DaoPhase.Phase.BLIND_VOTE, 5),
                new DaoPhase(DaoPhase.Phase.VOTE_REVEAL, 5),
                new DaoPhase(DaoPhase.Phase.RESULT, 1)));
        state.getCycles().add(cycle);
        state.setChainHeight(cycle.getHeightOfLastBlock());
        return cycle;
    }

    private void addBlindVote(Cycle cycle, byte[] commitment) {
        state.addToTxCache(Tx.fromProto(protobuf.BaseTx.newBuilder().setId(VOTE_ID)
                .setBlockHeight(cycle.getFirstBlockOfPhase(DaoPhase.Phase.BLIND_VOTE))
                .setTx(protobuf.Tx.newBuilder().setTxType(protobuf.TxType.BLIND_VOTE)
                        .addTxOutputs(output(protobuf.TxOutputType.BLIND_VOTE_LOCK_STAKE_OUTPUT, 0))
                        .addTxOutputs(output(protobuf.TxOutputType.BLIND_VOTE_OP_RETURN_OUTPUT, 1)
                                .setOpReturnData(ByteString.copyFrom(commitment)))).build()));
    }

    private Tx reveal(Cycle cycle) throws Exception {
        byte[] opReturn = VoteRevealConsensus.getOpReturnData(new byte[20], key);
        return Tx.fromProto(protobuf.BaseTx.newBuilder().setId("02".repeat(32))
                .setBlockHeight(cycle.getFirstBlockOfPhase(DaoPhase.Phase.VOTE_REVEAL))
                .addTxInputs(protobuf.TxInput.newBuilder().setConnectedTxOutputTxId(VOTE_ID))
                .setTx(protobuf.Tx.newBuilder().setTxType(protobuf.TxType.VOTE_REVEAL)
                        .addTxOutputs(output(protobuf.TxOutputType.VOTE_REVEAL_OP_RETURN_OUTPUT, 0)
                                .setOpReturnData(ByteString.copyFrom(opReturn)))).build());
    }

    private static protobuf.BaseTxOutput.Builder output(protobuf.TxOutputType type, int index) {
        return protobuf.BaseTxOutput.newBuilder().setIndex(index)
                .setTxOutput(protobuf.TxOutput.newBuilder().setTxOutputType(type));
    }

    private static protobuf.BlindVotePayload payload(byte[] votes, byte[] merits, long date) {
        return new BlindVotePayload(new BlindVote(votes, VOTE_ID, 100_000, merits, date)).toProtoBlindVotePayload();
    }
}
