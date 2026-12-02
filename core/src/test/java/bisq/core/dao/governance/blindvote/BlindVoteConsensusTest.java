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

import bisq.core.dao.DaoHardFork;
import bisq.core.dao.state.model.blockchain.OpReturnType;

import bisq.common.crypto.Hash;

import com.google.common.primitives.Bytes;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlindVoteConsensusTest {
    private static final String BLIND_VOTE_TX_ID =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    void equalTxIdsPreserveInputOrderBeforeMeritDecryptabilityActivation() {
        BlindVote first = blindVote((byte) 0x01);
        BlindVote second = blindVote((byte) 0x02);
        List<BlindVote> input = List.of(second, first);

        List<BlindVote> result = BlindVoteConsensus.getSortedBlindVoteListOfCycle(input,
                DaoHardFork.getBlindVoteMeritDecryptabilityActivationHeight() - 1);

        assertEquals(input, result);
    }

    @Test
    void equalTxIdsUseCanonicalPayloadOrderFromMeritDecryptabilityActivation() {
        BlindVote first = blindVote((byte) 0x01);
        BlindVote second = blindVote((byte) 0x02);
        List<BlindVote> expected = Arrays.compareUnsigned(first.encodeCanonical(), second.encodeCanonical()) < 0
                ? List.of(first, second)
                : List.of(second, first);

        List<BlindVote> forward = BlindVoteConsensus.getSortedBlindVoteListOfCycle(List.of(first, second),
                DaoHardFork.getBlindVoteMeritDecryptabilityActivationHeight());
        List<BlindVote> reverse = BlindVoteConsensus.getSortedBlindVoteListOfCycle(List.of(second, first),
                DaoHardFork.getBlindVoteMeritDecryptabilityActivationHeight());

        assertEquals(expected, forward);
        assertEquals(expected, reverse);
    }

    @Test
    void payloadCommitmentOpReturnCommitsToBothCiphertextsUnderANewVersion() throws Exception {
        byte[] encryptedVotes = {0x01, 0x02, 0x03};
        byte[] encryptedMeritList = {0x04, 0x05};

        byte[] opReturnData = BlindVoteConsensus.getPayloadCommitmentOpReturnData(encryptedVotes, encryptedMeritList);

        byte[] commitment = Hash.getSha256Ripemd160hash(Bytes.concat(Hash.getSha256Ripemd160hash(encryptedVotes),
                Hash.getSha256Ripemd160hash(encryptedMeritList)));
        assertArrayEquals(Bytes.concat(new byte[]{OpReturnType.BLIND_VOTE.getType(), 0x02}, commitment), opReturnData);
        assertTrue(BlindVoteConsensus.hasOpReturnDataValidLength(opReturnData));
    }

    @Test
    void earlierOpReturnCommitsToTheEncryptedVotesOnly() throws Exception {
        byte[] encryptedVotes = {0x01, 0x02, 0x03};

        byte[] opReturnData = BlindVoteConsensus.getOpReturnData(
                BlindVoteConsensus.getHashOfEncryptedVotes(encryptedVotes));

        assertArrayEquals(Bytes.concat(new byte[]{OpReturnType.BLIND_VOTE.getType(), 0x01},
                Hash.getSha256Ripemd160hash(encryptedVotes)), opReturnData);
    }

    @Test
    void payloadCommitmentKeepsTheBoundaryBetweenTheCiphertexts() {
        assertFalse(Arrays.equals(BlindVoteConsensus.getHashOfPayloadCommitment(new byte[]{1, 2}, new byte[]{3}),
                BlindVoteConsensus.getHashOfPayloadCommitment(new byte[]{1}, new byte[]{2, 3})));
    }

    @Test
    void expectedOpReturnDataChangesAtThePayloadCommitmentActivation() throws Exception {
        BlindVote blindVote = blindVote((byte) 0x01);
        int activationHeight = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();

        assertArrayEquals(BlindVoteConsensus.getOpReturnData(
                        BlindVoteConsensus.getHashOfEncryptedVotes(blindVote.getEncryptedVotes())),
                BlindVoteConsensus.getExpectedOpReturnData(blindVote, activationHeight - 1));
        assertArrayEquals(BlindVoteConsensus.getPayloadCommitmentOpReturnData(blindVote.getEncryptedVotes(),
                        blindVote.getEncryptedMeritList()),
                BlindVoteConsensus.getExpectedOpReturnData(blindVote, activationHeight));
    }

    private static BlindVote blindVote(byte marker) {
        return new BlindVote(new byte[]{marker},
                BLIND_VOTE_TX_ID,
                123_456,
                new byte[]{marker},
                1_700_000_000_000L + marker);
    }
}
