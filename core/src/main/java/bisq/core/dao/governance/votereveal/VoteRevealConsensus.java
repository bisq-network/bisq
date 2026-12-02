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
import bisq.core.dao.governance.blindvote.BlindVoteConsensus;
import bisq.core.dao.state.model.blockchain.OpReturnType;

import bisq.common.app.Version;
import bisq.common.crypto.Hash;
import bisq.common.util.Utilities;

import com.google.common.primitives.Bytes;

import javax.crypto.SecretKey;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;

import lombok.extern.slf4j.Slf4j;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * All consensus critical aspects are handled here.
 */
@Slf4j
public class VoteRevealConsensus {

    /**
     * Returns the hash of the blind vote list which a vote reveal commits to, for a cycle with the given result
     * evaluation height.
     * <p>
     * From the blind-vote payload commitment activation the hash covers the distinct entries of the list in ascending
     * order. An entry is the transaction ID, as the 32 bytes which its hex form encodes, followed by the hash of the
     * two ciphertexts of the payload ({@link BlindVoteConsensus#getHashOfCiphertexts}). The transaction commits to
     * both ciphertexts, so payloads of one transaction which differ only in other fields give the same hash. Before the
     * activation it covers the canonical bytes of every payload in list order.
     */
    public static byte[] getHashOfBlindVoteList(List<BlindVote> blindVotes, int resultEvaluationHeight) {
        if (DaoHardFork.isBlindVotePayloadCommitmentActivated(resultEvaluationHeight)) {
            return getHashOfBlindVoteListEntries(blindVotes);
        }
        return getHashOfBlindVotePayloads(blindVotes);
    }

    private static byte[] getHashOfBlindVoteListEntries(List<BlindVote> blindVotes) {
        Collection<byte[]> entries = new TreeSet<>(Arrays::compareUnsigned);
        blindVotes.forEach(blindVote -> entries.add(getListEntry(blindVote)));
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        entries.forEach(outputStream::writeBytes);
        return Hash.getSha256Ripemd160hash(outputStream.toByteArray());
    }

    private static byte[] getListEntry(BlindVote blindVote) {
        byte[] txIdBytes = Utilities.decodeFromHex(blindVote.getTxId());
        checkArgument(txIdBytes.length == 32, "Blind vote tx ID must have 32 bytes. txId=%s", blindVote.getTxId());
        return Bytes.concat(txIdBytes, BlindVoteConsensus.getHashOfCiphertexts(blindVote));
    }

    private static byte[] getHashOfBlindVotePayloads(List<BlindVote> blindVotes) {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        blindVotes.forEach(blindVote -> {
            byte[] data = blindVote.encodeCanonical();
            try {
                outputStream.write(data);
            } catch (IOException e) {
                e.printStackTrace();
            }
        });
        return Hash.getSha256Ripemd160hash(outputStream.toByteArray());
    }

    public static byte[] getOpReturnData(byte[] hashOfBlindVoteList, SecretKey secretKey) throws IOException {
        try (ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
            outputStream.write(OpReturnType.VOTE_REVEAL.getType());
            outputStream.write(Version.VOTE_REVEAL);
            outputStream.write(hashOfBlindVoteList);     // hash is 20 bytes
            outputStream.write(secretKey.getEncoded()); // encoded secretKey has 16 bytes
            return outputStream.toByteArray();
        } catch (IOException e) {
            // Not expected to happen ever
            e.printStackTrace();
            log.error(e.toString());
            throw e;
        }
    }
}
