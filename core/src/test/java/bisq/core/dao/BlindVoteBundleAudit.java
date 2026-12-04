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
import bisq.core.dao.governance.blindvote.BlindVoteValidator;
import bisq.core.dao.governance.blindvote.VoteWithProposalTxId;
import bisq.core.dao.governance.blindvote.VoteWithProposalTxIdList;
import bisq.core.dao.governance.blindvote.storage.BlindVotePayload;
import bisq.core.dao.governance.merit.MeritConsensus;
import bisq.core.dao.governance.period.PeriodService;
import bisq.core.dao.governance.voteresult.VoteResultConsensus;
import bisq.core.dao.governance.voteresult.VoteResultException;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.DaoState;
import bisq.core.dao.state.model.blockchain.Tx;
import bisq.core.dao.state.model.blockchain.TxInput;
import bisq.core.dao.state.model.blockchain.TxOutput;
import bisq.core.dao.state.model.blockchain.TxOutputType;
import bisq.core.dao.state.model.governance.Cycle;
import bisq.core.dao.state.model.governance.DaoPhase;

import bisq.common.config.BaseCurrencyNetwork;
import bisq.common.config.Config;

import com.google.protobuf.ByteString;

import javax.crypto.SecretKey;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

final class BlindVoteBundleAudit {
    record Counts(int entries, int decryptedEntries, int equivalentPayloads, int ignoredPayloads, int unlockOnlyReveals) {
    }

    static Counts audit(DaoState voteState, List<protobuf.BlindVotePayload> payloads, List<Tx> reveals) {
        // The resources describe mainnet even when an earlier test selected another network for this JVM.
        try (MockedStatic<Config> config = mockStatic(Config.class, CALLS_REAL_METHODS)) {
            config.when(Config::baseCurrencyNetwork).thenReturn(BaseCurrencyNetwork.BTC_MAINNET);
            return auditMainnet(new DaoStateService(voteState, null, null), payloads, reveals);
        }
    }

    private static Counts auditMainnet(DaoStateService state,
                                      List<protobuf.BlindVotePayload> payloads,
                                      List<Tx> reveals) {
        PeriodService periods = new PeriodService(state);
        BlindVoteValidator validator = new BlindVoteValidator(state, periods);
        Set<ByteString> storageKeys = new HashSet<>();
        Map<String, List<BlindVote>> byTxId = new HashMap<>();
        for (protobuf.BlindVotePayload payload : payloads) {
            BlindVote vote = BlindVotePayload.fromProto(payload).getBlindVote();
            assertTrue(storageKeys.add(payload.getHash()), "duplicate blind-vote payload hash");
            byTxId.computeIfAbsent(vote.getTxId(), key -> new ArrayList<>()).add(vote);
        }
        Map<String, List<BlindVote>> entriesByTxId = new HashMap<>();
        int equivalentPayloads = 0;
        int ignoredPayloads = 0;
        int snapshotResultHeight = resultHeight(state, state.getChainHeight());
        for (var group : byTxId.entrySet()) {
            String txId = group.getKey();
            List<BlindVote> candidates = group.getValue();
            var tx = state.getTx(txId);
            // A payload whose transaction is missing has no known cycle. Historical bundles
            // required its ID to be unique. In a bundle spanning activation it has no proven entry.
            int resultHeight = tx.map(vote -> resultHeight(state, vote.getBlockHeight())).orElse(snapshotResultHeight);
            if (!DaoHardFork.isBlindVotePayloadCommitmentActivated(resultHeight)) {
                assertEquals(1, candidates.size(), "duplicate blind-vote transaction id: " + txId);
                entriesByTxId.put(txId, candidates);
                continue;
            }
            if (!VoteResultConsensus.isBlindVoteTxOfCycle(txId, state, periods, resultHeight)) {
                ignoredPayloads += candidates.size();
                continue;
            }
            for (BlindVote candidate : candidates) {
                assertTrue(validator.areDataFieldsValidAndTxConfirmed(candidate),
                        "bundled blind-vote payload fails the committed transaction's validation: " + txId);
            }
            List<BlindVote> entries = BlindVoteConsensus.getSortedBlindVoteListOfCycle(candidates, resultHeight);
            equivalentPayloads += candidates.size() - entries.size();
            entriesByTxId.put(txId, entries);
        }

        int decryptedEntries = 0;
        int unlockOnlyReveals = 0;
        Set<String> revealedTxIds = new HashSet<>();
        for (Tx reveal : reveals) {
            assertFalse(reveal.getTxInputs().isEmpty(), "vote reveal has no stake input: " + reveal.getId());
            TxInput input = reveal.getTxInputs().getFirst();
            String blindVoteTxId = input.getConnectedTxOutputTxId();
            byte[] opReturn = reveal.getTxOutputs().stream()
                    .filter(output -> output.getTxOutputType() == TxOutputType.VOTE_REVEAL_OP_RETURN_OUTPUT)
                    .map(TxOutput::getOpReturnData)
                    .findFirst().orElseThrow(() -> new AssertionError("vote reveal has no parsed OP_RETURN: " + reveal.getId()));
            assertTrue(VoteResultConsensus.hasOpReturnDataValidLength(opReturn),
                    "invalid vote-reveal OP_RETURN: " + reveal.getId());

            int resultHeight = resultHeight(state, reveal.getBlockHeight());
            if (DaoHardFork.isBlindVotePayloadCommitmentActivated(resultHeight) &&
                    (!periods.isInPhase(reveal.getBlockHeight(), DaoPhase.Phase.VOTE_REVEAL) ||
                            !VoteResultConsensus.isBlindVoteTxOfCycle(blindVoteTxId, state, periods, resultHeight) ||
                            state.getConnectedTxOutput(input).map(TxOutput::getTxOutputType)
                                    .orElse(null) != TxOutputType.BLIND_VOTE_LOCK_STAKE_OUTPUT)) {
                unlockOnlyReveals++;
                continue;
            }
            assertTrue(revealedTxIds.add(blindVoteTxId), "blind vote has more than one reveal: " + blindVoteTxId);
            List<BlindVote> entries = entriesByTxId.getOrDefault(blindVoteTxId, List.of());
            assertFalse(entries.isEmpty(), "vote reveal has no matching bundled blind-vote payload: " + reveal.getId());
            SecretKey secretKey = VoteResultConsensus.getSecretKey(opReturn);
            for (BlindVote entry : entries) {
                checkDecryption(entry, secretKey);
                decryptedEntries++;
            }
        }
        int entryCount = entriesByTxId.values().stream().mapToInt(List::size).sum();
        return new Counts(entryCount, decryptedEntries, equivalentPayloads, ignoredPayloads, unlockOnlyReveals);
    }

    private static int resultHeight(DaoStateService state, int height) {
        Cycle cycle = state.getCycle(height)
                .orElseThrow(() -> new AssertionError("no bundled DAO cycle at " + height));
        return cycle.getFirstBlockOfPhase(DaoPhase.Phase.RESULT);
    }

    private static void checkDecryption(BlindVote blindVote, SecretKey secretKey) {
        String blindVoteTxId = blindVote.getTxId();
        try {
            VoteWithProposalTxIdList voteList = VoteResultConsensus.decryptVotes(
                    blindVote.getEncryptedVotes(), secretKey);
            Set<String> proposalTxIds = new HashSet<>();
            for (VoteWithProposalTxId vote : voteList.getList()) {
                assertTrue(proposalTxIds.add(vote.getProposalTxId()),
                        "duplicate proposal transaction id in blind vote " + blindVoteTxId);
            }
            MeritConsensus.decryptMeritList(blindVote.getEncryptedMeritList(), secretKey);
        } catch (VoteResultException.DecryptionException exception) {
            throw new AssertionError(
                    "bundled blind-vote payload does not decrypt: " + blindVoteTxId, exception);
        }
    }
}
