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

package bisq.core.dao.governance.myvote;

import bisq.core.dao.DaoHardFork;
import bisq.core.dao.governance.blindvote.BlindVote;
import bisq.core.dao.governance.blindvote.MyBlindVoteListService;
import bisq.core.dao.governance.merit.MeritConsensus;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.Tx;
import bisq.core.dao.state.model.blockchain.TxInput;
import bisq.core.dao.state.model.governance.Ballot;
import bisq.core.dao.state.model.governance.BallotList;
import bisq.core.dao.state.model.governance.Cycle;
import bisq.core.dao.state.model.governance.DaoPhase;
import bisq.core.dao.state.model.governance.GenericProposal;
import bisq.core.dao.state.model.governance.Issuance;
import bisq.core.dao.state.model.governance.IssuanceType;
import bisq.core.dao.state.model.governance.Merit;
import bisq.core.dao.state.model.governance.MeritList;
import bisq.core.dao.state.model.governance.Vote;

import bisq.common.util.Utilities;

import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.TransactionOutPoint;
import org.bitcoinj.params.MainNetParams;

import com.google.common.collect.ImmutableList;

import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MyVoteTest {
    private static final String BLIND_VOTE_TX_ID = txId("blind-vote-tx");
    private static final String SPENT_TX_ID = txId("spent-tx");

    @Test
    void toStringKeepsVoteReferencesAndOmitsBallotsAndKey() {
        String proposalTxId = txId("proposal");
        Vote vote = new Vote(true);
        Ballot ballot = new Ballot(new GenericProposal("proposal", "link", null).cloneProposal(proposalTxId), vote);
        byte[] key = "dummy-vote-key-1".getBytes(StandardCharsets.UTF_8);
        MyVote myVote = new MyVote(543210, new BallotList(List.of(ballot)), key,
                new BlindVote(new byte[]{1}, BLIND_VOTE_TX_ID, 100_000, new byte[]{2}, 1L));

        String description = myVote.toString();
        assertAll(
                () -> assertFalse(description.contains(Utilities.bytesAsHexString(key)), "vote key"),
                () -> assertFalse(description.contains(proposalTxId), "ballot proposal"),
                () -> assertTrue(description.contains(BLIND_VOTE_TX_ID), "blind vote transaction ID"),
                () -> assertTrue(description.contains("543210"), "height"));

        ballot.setVote(new Vote(false));
        assertEquals(description, myVote.toString(), "private vote choice");
        ballot.setVote(null);
        assertEquals(description, myVote.toString(), "abstention");

        String revealTxId = txId("reveal");
        myVote.setRevealTxId(revealTxId);
        assertTrue(myVote.toString().contains(revealTxId));
    }

    @Test
    void ownMeritIsSignedWithTheMessageOfTheCycleOfTheBlindVote() {
        int activationHeight = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        int blindVoteTxHeight = activationHeight - 500;
        ECKey key = new ECKey();
        Issuance issuance = new Issuance(txId("compensation-tx"),
                blindVoteTxHeight - 4_680,
                100_000,
                Utilities.encodeToHex(key.getPubKey()),
                IssuanceType.COMPENSATION);
        DaoStateService daoStateService = mock(DaoStateService.class);
        when(daoStateService.getChainHeight()).thenReturn(activationHeight + 10);
        when(daoStateService.getIssuance(issuance.getTxId(), IssuanceType.COMPENSATION))
                .thenReturn(Optional.of(issuance));
        Tx blindVoteTx = mock(Tx.class);
        when(blindVoteTx.getBlockHeight()).thenReturn(blindVoteTxHeight);
        when(blindVoteTx.getTxInputs()).thenReturn(ImmutableList.of(new TxInput(SPENT_TX_ID, 3, null)));
        when(daoStateService.getTx(BLIND_VOTE_TX_ID)).thenReturn(Optional.of(blindVoteTx));
        Cycle cycle = mock(Cycle.class);
        when(cycle.getFirstBlockOfPhase(DaoPhase.Phase.RESULT)).thenReturn(activationHeight);
        when(daoStateService.getCycle(blindVoteTxHeight)).thenReturn(Optional.of(cycle));
        List<Sha256Hash> signedMessages = new ArrayList<>();
        MyBlindVoteListService myBlindVoteListService = mock(MyBlindVoteListService.class);
        when(myBlindVoteListService.getMerits(any())).thenAnswer(invocation -> {
            Sha256Hash meritSignatureMessage = invocation.getArgument(0);
            signedMessages.add(meritSignatureMessage);
            return new MeritList(List.of(new Merit(issuance, key.sign(meritSignatureMessage).encodeToDER())));
        });
        MyVote myVote = new MyVote(blindVoteTxHeight,
                new BallotList(new ArrayList<>()),
                new byte[16],
                new BlindVote(new byte[]{0x01}, BLIND_VOTE_TX_ID, 100_000, new byte[]{0x02}, 1L));

        long merit = myVote.getMerit(myBlindVoteListService, daoStateService);

        assertEquals(List.of(MeritConsensus.getFirstInputMeritSignatureMessage(
                new TransactionOutPoint(MainNetParams.get(), 3, Sha256Hash.wrap(SPENT_TX_ID)))), signedMessages);
        assertTrue(merit > 0);
    }

    private static String txId(String seed) {
        return Sha256Hash.of(seed.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
