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

package bisq.core.dao.governance.votereveal;

import bisq.core.dao.DaoHardFork;
import bisq.core.dao.governance.blindvote.BlindVote;

import bisq.common.crypto.Hash;
import bisq.common.util.Utilities;

import com.google.common.primitives.Bytes;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class VoteRevealConsensusTest {
    private static final String FIRST_TX_ID = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String SECOND_TX_ID = "1111111111111111111111111111111111111111111111111111111111111111";

    @Test
    void fromPayloadCommitmentActivationTheListHashCoversTheSortedDistinctEntries() {
        List<BlindVote> blindVotes = List.of(blindVote(SECOND_TX_ID, 1),
                blindVote(FIRST_TX_ID, 2),
                blindVote(SECOND_TX_ID, 3));

        byte[] expected = Hash.getSha256Ripemd160hash(Bytes.concat(entry(FIRST_TX_ID), entry(SECOND_TX_ID)));
        assertArrayEquals(expected, VoteRevealConsensus.getHashOfBlindVoteList(blindVotes,
                DaoHardFork.getBlindVotePayloadCommitmentActivationHeight()));
    }

    @Test
    void fromPayloadCommitmentActivationTheEntriesAreInUnsignedByteOrder() {
        // The first bytes 0x7f and 0x80 compare the other way round as signed Java bytes.
        String belowSignBit = "7f" + "00".repeat(31);
        String fromSignBit = "80" + "00".repeat(31);
        List<BlindVote> blindVotes = List.of(blindVote(fromSignBit, 1), blindVote(belowSignBit, 2));

        byte[] expected = Hash.getSha256Ripemd160hash(Bytes.concat(entry(belowSignBit), entry(fromSignBit)));
        assertArrayEquals(expected, VoteRevealConsensus.getHashOfBlindVoteList(blindVotes,
                DaoHardFork.getBlindVotePayloadCommitmentActivationHeight()));
    }

    @Test
    void fromPayloadCommitmentActivationPayloadsOfOneTxWithTheSameCiphertextsGiveTheSameListHash() {
        int height = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        BlindVote blindVote = blindVote(FIRST_TX_ID, 1);
        BlindVote otherPayloadOfTx = blindVote(FIRST_TX_ID, 2);

        byte[] hash = VoteRevealConsensus.getHashOfBlindVoteList(List.of(blindVote), height);
        assertArrayEquals(hash, VoteRevealConsensus.getHashOfBlindVoteList(List.of(otherPayloadOfTx), height));
        assertArrayEquals(hash, VoteRevealConsensus.getHashOfBlindVoteList(List.of(otherPayloadOfTx, blindVote),
                height));
    }

    @Test
    void fromPayloadCommitmentActivationPayloadsOfOneTxWithOtherCiphertextsGiveAnotherListHash() {
        int height = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
        BlindVote blindVote = blindVote(FIRST_TX_ID, 1);
        BlindVote otherCiphertexts = new BlindVote(blindVote.getEncryptedVotes(),
                FIRST_TX_ID,
                blindVote.getStake(),
                new byte[]{0x03},
                blindVote.getDate());

        byte[] hash = VoteRevealConsensus.getHashOfBlindVoteList(List.of(blindVote), height);
        byte[] otherHash = VoteRevealConsensus.getHashOfBlindVoteList(List.of(otherCiphertexts), height);
        byte[] hashOfBoth = VoteRevealConsensus.getHashOfBlindVoteList(List.of(otherCiphertexts, blindVote), height);
        assertFalse(Arrays.equals(hash, otherHash));
        assertFalse(Arrays.equals(hash, hashOfBoth));
        assertFalse(Arrays.equals(otherHash, hashOfBoth));
    }

    @Test
    void beforePayloadCommitmentActivationTheListHashCoversEveryPayloadInListOrder() {
        int height = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight() - 1;
        BlindVote blindVote = blindVote(FIRST_TX_ID, 1);
        BlindVote otherPayloadOfTx = blindVote(FIRST_TX_ID, 2);

        assertArrayEquals(Hash.getSha256Ripemd160hash(Bytes.concat(blindVote.encodeCanonical(),
                        otherPayloadOfTx.encodeCanonical())),
                VoteRevealConsensus.getHashOfBlindVoteList(List.of(blindVote, otherPayloadOfTx), height));
        assertFalse(Arrays.equals(VoteRevealConsensus.getHashOfBlindVoteList(List.of(blindVote), height),
                VoteRevealConsensus.getHashOfBlindVoteList(List.of(otherPayloadOfTx), height)));
    }

    // The entry of a payload made by blindVote(txId, marker): the transaction ID followed by the hash of its two
    // ciphertexts.
    private static byte[] entry(String txId) {
        return Bytes.concat(Utilities.decodeFromHex(txId), Hash.getSha256Hash(Bytes.concat(
                Hash.getSha256Hash(new byte[]{0x01}),
                Hash.getSha256Hash(new byte[]{0x02}))));
    }

    private static BlindVote blindVote(String txId, int marker) {
        return new BlindVote(new byte[]{0x01},
                txId,
                123_456,
                new byte[]{0x02},
                1_700_000_000_000L + marker);
    }
}
