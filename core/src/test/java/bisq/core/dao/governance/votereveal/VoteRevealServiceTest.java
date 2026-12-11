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

package bisq.core.dao.governance.votereveal;

import bisq.core.btc.exceptions.TxBroadcastException;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.TxBroadcaster;
import bisq.core.btc.wallet.WalletsManager;
import bisq.core.dao.DaoHardFork;
import bisq.core.dao.governance.LogCapture;
import bisq.core.dao.governance.blindvote.BlindVote;
import bisq.core.dao.governance.blindvote.BlindVoteConsensus;
import bisq.core.dao.governance.blindvote.BlindVoteListService;
import bisq.core.dao.governance.myvote.MyVote;
import bisq.core.dao.governance.myvote.MyVoteList;
import bisq.core.dao.governance.myvote.MyVoteListService;
import bisq.core.dao.governance.period.PeriodService;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.Block;
import bisq.core.dao.state.model.blockchain.TxOutput;
import bisq.core.dao.state.model.blockchain.TxType;
import bisq.core.dao.state.model.governance.Ballot;
import bisq.core.dao.state.model.governance.BallotList;
import bisq.core.dao.state.model.governance.DaoPhase;
import bisq.core.dao.state.model.governance.GenericProposal;
import bisq.core.dao.state.model.governance.Vote;

import bisq.common.crypto.Hash;
import bisq.common.persistence.PersistenceManager;
import bisq.common.util.Utilities;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.script.ScriptBuilder;

import com.google.common.primitives.Bytes;

import javax.crypto.SecretKey;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VoteRevealServiceTest {
    private static final String BLIND_VOTE_TX_ID =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    void blindVoteListOrderingUsesResultEvaluationHeight() {
        int resultEvaluationHeight = DaoHardFork.getBlindVoteMeritDecryptabilityActivationHeight();
        int revealHeight = resultEvaluationHeight - 10;
        BlindVote first = blindVote((byte) 0x01);
        BlindVote second = blindVote((byte) 0x02);
        List<BlindVote> canonicalOrder = BlindVoteConsensus.getSortedBlindVoteListOfCycle(
                List.of(first, second), resultEvaluationHeight);
        List<BlindVote> reverseOrder = List.of(canonicalOrder.get(1), canonicalOrder.get(0));
        VoteRevealService voteRevealService = voteRevealService(reverseOrder, revealHeight, resultEvaluationHeight);

        byte[] result = voteRevealService.getHashOfBlindVoteList(revealHeight);

        assertArrayEquals(VoteRevealConsensus.getHashOfBlindVoteList(canonicalOrder, resultEvaluationHeight), result);
    }

    @Test
    void fromPayloadCommitmentActivationTheRevealCommitsToTheEntriesOfTheCycleList() {
        int resultEvaluationHeight = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        int revealHeight = resultEvaluationHeight - 10;
        VoteRevealService voteRevealService = voteRevealService(List.of(blindVote((byte) 0x02),
                blindVote((byte) 0x01), blindVote((byte) 0x02)), revealHeight, resultEvaluationHeight);

        byte[] result = voteRevealService.getHashOfBlindVoteList(revealHeight);

        // The two payloads carry other ciphertexts, so each one is an entry, in the order of the entry bytes.
        List<byte[]> entries = Stream.of((byte) 0x01, (byte) 0x02)
                .map(marker -> Bytes.concat(Utilities.decodeFromHex(BLIND_VOTE_TX_ID),
                        Hash.getSha256Hash(Bytes.concat(Hash.getSha256Hash(new byte[]{marker}),
                                Hash.getSha256Hash(new byte[]{marker})))))
                .sorted(Arrays::compareUnsigned)
                .toList();
        assertArrayEquals(Hash.getSha256Ripemd160hash(Bytes.concat(entries.get(0), entries.get(1))), result);
    }

    // A blind vote which the wallet created before the update to a release with the payload commitment carries the
    // earlier OP_RETURN version, so its payload is not in the list of valid blind votes of an activated cycle and its
    // reveal does not count. The wallet still reveals it, which unlocks the stake.
    @Test
    void theWalletRevealsItsBlindVoteAlsoIfItsPayloadIsNotInTheListOfTheCycle() throws Exception {
        int resultEvaluationHeight = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        int revealHeight = resultEvaluationHeight - 10;
        SecretKey secretKey = BlindVoteConsensus.createSecretKey();
        MyVote myVote = mock(MyVote.class);
        when(myVote.getBlindVoteTxId()).thenReturn(BLIND_VOTE_TX_ID);
        when(myVote.getSecretKey()).thenReturn(secretKey);
        MyVoteList myVoteList = mock(MyVoteList.class);
        when(myVoteList.stream()).thenAnswer(invocation -> Stream.of(myVote));
        MyVoteListService myVoteListService = mock(MyVoteListService.class);
        when(myVoteListService.getMyVoteList()).thenReturn(myVoteList);

        List<BlindVote> blindVotesOfCycle = List.of(new BlindVote(new byte[]{0x01},
                "1111111111111111111111111111111111111111111111111111111111111111",
                123_456,
                new byte[]{0x01},
                1_700_000_000_000L));
        BlindVoteListService blindVoteListService = mock(BlindVoteListService.class);
        when(blindVoteListService.getBlindVotesInPhaseAndCycle()).thenReturn(blindVotesOfCycle);
        PeriodService periodService = mock(PeriodService.class);
        when(periodService.getPhaseForHeight(revealHeight)).thenReturn(DaoPhase.Phase.VOTE_REVEAL);
        when(periodService.getLastBlockOfPhase(revealHeight, DaoPhase.Phase.VOTE_REVEAL)).thenReturn(revealHeight + 5);
        when(periodService.isTxInPhaseAndCycle(BLIND_VOTE_TX_ID, DaoPhase.Phase.BLIND_VOTE, revealHeight))
                .thenReturn(true);
        when(periodService.getFirstBlockOfPhase(revealHeight, DaoPhase.Phase.RESULT))
                .thenReturn(resultEvaluationHeight);

        TxOutput stakeTxOutput = mock(TxOutput.class);
        when(stakeTxOutput.getTxId()).thenReturn(BLIND_VOTE_TX_ID);
        DaoStateService daoStateService = mock(DaoStateService.class);
        when(daoStateService.getUnspentBlindVoteStakeTxOutputs()).thenReturn(Set.of(stakeTxOutput));
        Transaction preparedTx = mock(Transaction.class);
        Transaction voteRevealTx = new Transaction(MainNetParams.get());
        voteRevealTx.addInput(Sha256Hash.ZERO_HASH, 0, new ScriptBuilder().build());
        BsqWalletService bsqWalletService = mock(BsqWalletService.class);
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        when(bsqWalletService.getPreparedVoteRevealTx(stakeTxOutput)).thenReturn(preparedTx);
        when(btcWalletService.completePreparedVoteRevealTx(eq(preparedTx), any(), any())).thenAnswer(invocation -> {
            byte[] opReturnData = invocation.getArgument(1);
            voteRevealTx.addOutput(Coin.ZERO, ScriptBuilder.createOpReturnScript(opReturnData));
            return voteRevealTx;
        });
        when(bsqWalletService.signTxAndVerifyNoDustOutputs(voteRevealTx)).thenReturn(voteRevealTx);
        WalletsManager walletsManager = mock(WalletsManager.class);
        VoteRevealService voteRevealService = new VoteRevealService(daoStateService,
                blindVoteListService,
                periodService,
                myVoteListService,
                bsqWalletService,
                btcWalletService,
                walletsManager);
        Block block = mock(Block.class);
        when(block.getHeight()).thenReturn(revealHeight);

        voteRevealService.addListeners();
        List<String> preparation = LogCapture.captureMessages(VoteRevealService.class,
                () -> voteRevealService.onParseBlockCompleteAfterBatchProcessing(block));

        verify(btcWalletService).completePreparedVoteRevealTx(eq(preparedTx), eq(VoteRevealConsensus.getOpReturnData(
                VoteRevealConsensus.getHashOfBlindVoteList(blindVotesOfCycle, resultEvaluationHeight), secretKey)),
                any());
        ArgumentCaptor<TxBroadcaster.Callback> callback = ArgumentCaptor.forClass(TxBroadcaster.Callback.class);
        verify(walletsManager).publishAndCommitBsqTx(eq(voteRevealTx), eq(TxType.VOTE_REVEAL), callback.capture());
        String txId = voteRevealTx.getTxId().toString();
        verify(myVoteListService).applyRevealTxId(myVote, txId);

        List<String> failure = LogCapture.captureMessages(VoteRevealService.class,
                () -> callback.getValue().onFailure(new TxBroadcastException("Broadcast failed")));
        String keyHex = Utilities.bytesAsHexString(secretKey.getEncoded());
        assertTrue(Utilities.bytesAsHexString(voteRevealTx.bitcoinSerialize()).contains(keyHex), "fixture carries the vote key");
        assertAll(
                () -> assertTrue(preparation.stream().anyMatch(message -> message.contains(txId)), "prepared tx ID"),
                () -> assertFalse(preparation.stream().anyMatch(message -> message.contains(keyHex)), "preparation key"),
                () -> assertTrue(failure.stream().anyMatch(message -> message.contains(txId)), "failed tx ID"),
                () -> assertFalse(failure.stream().anyMatch(message -> message.contains(keyHex)), "failure key"));
    }

    @Test
    void missingStakeExceptionOmitsPrivateSavedVoteData() throws Exception {
        SecretKey key = BlindVoteConsensus.createSecretKey();
        String proposalTxId = "ab".repeat(32);
        Ballot ballot = new Ballot(new GenericProposal("proposal", "link", null).cloneProposal(proposalTxId),
                new Vote(false));
        @SuppressWarnings("unchecked")
        PersistenceManager<MyVoteList> persistence = mock(PersistenceManager.class);
        MyVoteListService votes = new MyVoteListService(mock(DaoStateService.class), persistence);
        votes.createAndAddMyVote(new BallotList(List.of(ballot)), key, blindVote((byte) 1));
        MyVote savedVote = votes.getMyVoteList().getList().get(0);

        VoteRevealException exception = new VoteRevealException("Missing stake output", savedVote);
        String message = exception.toString();
        ballot.setVote(null);

        assertAll(
                () -> assertEquals(message, exception.toString(), "local choice"),
                () -> assertTrue(message.contains(BLIND_VOTE_TX_ID), "blind vote transaction ID"),
                () -> assertFalse(message.contains(Utilities.bytesAsHexString(key.getEncoded())), "vote key"),
                () -> assertFalse(message.contains(proposalTxId), "ballot proposal"));
    }

    private static VoteRevealService voteRevealService(List<BlindVote> blindVotesOfCycle,
                                                       int revealHeight,
                                                       int resultEvaluationHeight) {
        BlindVoteListService blindVoteListService = mock(BlindVoteListService.class);
        PeriodService periodService = mock(PeriodService.class);
        when(blindVoteListService.getBlindVotesInPhaseAndCycle()).thenReturn(blindVotesOfCycle);
        when(periodService.getFirstBlockOfPhase(revealHeight, DaoPhase.Phase.RESULT))
                .thenReturn(resultEvaluationHeight);
        return new VoteRevealService(mock(DaoStateService.class),
                blindVoteListService,
                periodService,
                mock(MyVoteListService.class),
                mock(BsqWalletService.class),
                mock(BtcWalletService.class),
                mock(WalletsManager.class));
    }

    private static BlindVote blindVote(byte marker) {
        return new BlindVote(new byte[]{marker},
                BLIND_VOTE_TX_ID,
                123_456,
                new byte[]{marker},
                1_700_000_000_000L + marker);
    }
}
