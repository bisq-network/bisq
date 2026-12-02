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
import bisq.common.util.Utilities;

import com.google.common.primitives.Bytes;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlindVoteConsensusTest {
    private static final String BLIND_VOTE_TX_ID =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String OTHER_BLIND_VOTE_TX_ID =
            "1111111111111111111111111111111111111111111111111111111111111111";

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
    void fromPayloadCommitmentActivationTheCycleListHoldsOnePayloadForEachTxAndCiphertexts() {
        BlindVote payload = blindVote((byte) 0x01);
        BlindVote furtherPayload = new BlindVote(payload.getEncryptedVotes(),
                payload.getTxId(),
                1,
                payload.getEncryptedMeritList(),
                payload.getDate() + 1);
        BlindVote otherCiphertexts = blindVote((byte) 0x02);
        BlindVote otherTx = new BlindVote(new byte[]{0x03},
                OTHER_BLIND_VOTE_TX_ID,
                123_456,
                new byte[]{0x03},
                1_700_000_000_000L);
        BlindVote canonicallyFirst = Arrays.compareUnsigned(payload.encodeCanonical(),
                furtherPayload.encodeCanonical()) < 0 ? payload : furtherPayload;
        List<BlindVote> entriesOfTx = Arrays.compareUnsigned(BlindVoteConsensus.getHashOfCiphertexts(payload),
                BlindVoteConsensus.getHashOfCiphertexts(otherCiphertexts)) < 0
                ? List.of(canonicallyFirst, otherCiphertexts)
                : List.of(otherCiphertexts, canonicallyFirst);
        List<BlindVote> expected = List.of(entriesOfTx.get(0), entriesOfTx.get(1), otherTx);
        int activationHeight = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();

        assertEquals(expected, BlindVoteConsensus.getSortedBlindVoteListOfCycle(
                List.of(otherTx, furtherPayload, otherCiphertexts, payload), activationHeight));
        assertEquals(expected, BlindVoteConsensus.getSortedBlindVoteListOfCycle(
                List.of(payload, otherCiphertexts, otherTx, furtherPayload), activationHeight));
        assertEquals(4, BlindVoteConsensus.getSortedBlindVoteListOfCycle(
                List.of(otherTx, furtherPayload, otherCiphertexts, payload), activationHeight - 1).size());
    }

    @Test
    void fromPayloadCommitmentActivationEntriesOfOneTxAreOrderedByTheHashOfTheirCiphertexts() {
        // Equal encrypted votes, so that the stake field, which anyone can change, decides the canonical order.
        BlindVote first = new BlindVote(new byte[]{0x01}, BLIND_VOTE_TX_ID, 1, new byte[]{0x01}, 1L);
        BlindVote second = new BlindVote(new byte[]{0x01}, BLIND_VOTE_TX_ID, 9, new byte[]{0x02}, 1L);
        List<String> expected = Stream.of(first, second)
                .map(BlindVoteConsensus::getHashOfCiphertexts)
                .sorted(Arrays::compareUnsigned)
                .map(Utilities::encodeToHex)
                .toList();
        int activationHeight = DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();

        assertEquals(expected, hashesOfCiphertexts(BlindVoteConsensus.getSortedBlindVoteListOfCycle(
                List.of(first, second), activationHeight)));
        assertEquals(expected, hashesOfCiphertexts(BlindVoteConsensus.getSortedBlindVoteListOfCycle(
                List.of(withStake(first, 9), withStake(second, 1)), activationHeight)));
    }

    @Test
    void hashOfCiphertextsCoversBothCiphertextsWithAnUnambiguousBoundary() {
        BlindVote blindVote = new BlindVote(new byte[]{1, 2}, BLIND_VOTE_TX_ID, 123_456, new byte[]{3}, 1L);
        BlindVote movedBoundary = new BlindVote(new byte[]{1}, BLIND_VOTE_TX_ID, 123_456, new byte[]{2, 3}, 1L);

        assertArrayEquals(Hash.getSha256Hash(Bytes.concat(Hash.getSha256Hash(new byte[]{1, 2}),
                        Hash.getSha256Hash(new byte[]{3}))),
                BlindVoteConsensus.getHashOfCiphertexts(blindVote));
        assertFalse(Arrays.equals(BlindVoteConsensus.getHashOfCiphertexts(blindVote),
                BlindVoteConsensus.getHashOfCiphertexts(movedBoundary)));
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

    private static BlindVote withStake(BlindVote blindVote, long stake) {
        return new BlindVote(blindVote.getEncryptedVotes(),
                blindVote.getTxId(),
                stake,
                blindVote.getEncryptedMeritList(),
                blindVote.getDate());
    }

    private static List<String> hashesOfCiphertexts(List<BlindVote> blindVotes) {
        return blindVotes.stream()
                .map(BlindVoteConsensus::getHashOfCiphertexts)
                .map(Utilities::encodeToHex)
                .toList();
    }
}
