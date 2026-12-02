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

package bisq.core.dao.governance.blindvote;

import bisq.core.dao.DaoHardFork;
import bisq.core.dao.governance.ballot.BallotListService;
import bisq.core.dao.governance.param.Param;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.OpReturnType;
import bisq.core.dao.state.model.governance.Ballot;
import bisq.core.dao.state.model.governance.BallotList;

import bisq.common.app.Version;
import bisq.common.crypto.CryptoException;
import bisq.common.crypto.Encryption;
import bisq.common.crypto.Hash;
import bisq.common.util.Utilities;

import org.bitcoinj.core.Coin;

import com.google.common.primitives.Bytes;

import javax.crypto.SecretKey;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

import lombok.extern.slf4j.Slf4j;

/**
 * All consensus critical aspects are handled here.
 */
@Slf4j
public class BlindVoteConsensus {
    public static boolean hasOpReturnDataValidLength(byte[] opReturnData) {
        return opReturnData.length == 22;
    }

    /**
     * Whether blind-vote OP_RETURN data carries the version of the blind-vote payload commitment. The parser accepts a
     * blind vote transaction whatever its version byte, so that a vote reveal can always unlock its stake.
     */
    public static boolean hasPayloadCommitmentVersion(byte[] opReturnData) {
        return opReturnData != null &&
                hasOpReturnDataValidLength(opReturnData) &&
                opReturnData[1] == Version.BLIND_VOTE_PAYLOAD_COMMITMENT;
    }

    public static BallotList getSortedBallotList(BallotListService ballotListService) {
        List<Ballot> ballotList = ballotListService.getValidBallotsOfCycle().stream()
                .sorted(Comparator.comparing(Ballot::getTxId))
                .collect(Collectors.toList());
        log.info("Sorted ballotList: " + ballotList);
        return new BallotList(ballotList);
    }

    public static List<BlindVote> getSortedBlindVoteListOfCycle(BlindVoteListService blindVoteListService,
                                                                 int resultEvaluationHeight) {
        return getSortedBlindVoteListOfCycle(blindVoteListService.getBlindVotesInPhaseAndCycle(),
                resultEvaluationHeight);
    }

    public static List<BlindVote> getSortedBlindVoteListOfCycle(List<BlindVote> blindVoteList,
                                                                 int resultEvaluationHeight) {
        if (DaoHardFork.isBlindVotePayloadCommitmentActivated(resultEvaluationHeight)) {
            return getBlindVoteListEntries(blindVoteList);
        }

        Comparator<BlindVote> comparator = Comparator.comparing(BlindVote::getTxId);
        if (DaoHardFork.isBlindVoteMeritDecryptabilityActivated(resultEvaluationHeight)) {
            comparator = comparator.thenComparing(blindVote -> blindVote.encodeCanonical(),
                    Arrays::compareUnsigned);
        }
        return getSortedBlindVoteList(blindVoteList, comparator);
    }

    // From the payload commitment activation the transaction commits to both ciphertexts, which are all payload fields
    // the vote result reads. The list keeps one payload for each transaction ID and hash of the ciphertexts, the
    // canonically first, and orders the entries by these two values only, because anyone can change the other fields
    // of a payload between nodes. Payloads of one transaction with other ciphertexts need a collision of the
    // commitment and remain separate entries, so that the majority decides which one counts.
    private static List<BlindVote> getBlindVoteListEntries(List<BlindVote> blindVoteList) {
        List<ListEntry> sortedEntries = blindVoteList.stream()
                .map(ListEntry::new)
                .sorted(Comparator.comparing((ListEntry entry) -> entry.blindVote().getTxId())
                        .thenComparing(ListEntry::hashOfCiphertexts, Arrays::compareUnsigned)
                        .thenComparing(ListEntry::canonicalBytes, Arrays::compareUnsigned))
                .collect(Collectors.toList());
        List<BlindVote> blindVotes = new ArrayList<>();
        ListEntry previous = null;
        for (ListEntry entry : sortedEntries) {
            if (previous == null || !entry.isSameEntryAs(previous)) {
                blindVotes.add(entry.blindVote());
            }
            previous = entry;
        }
        return blindVotes;
    }

    private record ListEntry(BlindVote blindVote, byte[] hashOfCiphertexts, byte[] canonicalBytes) {
        private ListEntry(BlindVote blindVote) {
            this(blindVote, getHashOfCiphertexts(blindVote), blindVote.encodeCanonical());
        }

        private boolean isSameEntryAs(ListEntry other) {
            return blindVote.getTxId().equals(other.blindVote.getTxId()) &&
                    Arrays.equals(hashOfCiphertexts, other.hashOfCiphertexts);
        }
    }

    private static List<BlindVote> getSortedBlindVoteList(List<BlindVote> blindVoteList,
                                                           Comparator<BlindVote> comparator) {
        List<BlindVote> list = blindVoteList.stream()
                .sorted(comparator)
                .collect(Collectors.toList());
        log.debug("Sorted blindVote txId list: " + list.stream()
                .map(BlindVote::getTxId)
                .collect(Collectors.toList()));
        return list;
    }

    // 128 bit AES key is good enough for our use case
    public static SecretKey createSecretKey() {
        return Encryption.generateSecretKey(128);
    }

    public static byte[] getEncryptedVotes(byte[] voteWithProposalTxIdListBytes,
                                           SecretKey secretKey) throws CryptoException {
        byte[] encrypted = Encryption.encrypt(voteWithProposalTxIdListBytes, secretKey);
        log.info("EncryptedVotes: " + Utilities.bytesAsHexString(encrypted));
        return encrypted;
    }

    public static byte[] getEncryptedMeritList(byte[] meritListBytes, SecretKey secretKey) throws CryptoException {
        return Encryption.encrypt(meritListBytes, secretKey);
    }

    public static byte[] getHashOfEncryptedVotes(byte[] encryptedVotes) {
        return Hash.getSha256Ripemd160hash(encryptedVotes);
    }

    /**
     * Returns the hash which a blind vote transaction commits to from the blind-vote payload commitment activation: the
     * Sha256Ripemd160 hash of the Sha256Ripemd160 hash of the encrypted votes followed by the Sha256Ripemd160 hash of
     * the encrypted merit list. Both parts have a fixed length, so the boundary between the two ciphertexts is
     * unambiguous.
     */
    public static byte[] getHashOfPayloadCommitment(byte[] encryptedVotes, byte[] encryptedMeritList) {
        return Hash.getSha256Ripemd160hash(Bytes.concat(getHashOfEncryptedVotes(encryptedVotes),
                Hash.getSha256Ripemd160hash(encryptedMeritList)));
    }

    /**
     * Returns the hash of the two ciphertexts of a blind vote: the SHA-256 hash of the SHA-256 hash of the encrypted
     * votes followed by the SHA-256 hash of the encrypted merit list. Both parts have a fixed length, so the boundary
     * between the two ciphertexts is unambiguous. From the blind-vote payload commitment activation it identifies an
     * entry of the blind vote list together with the transaction ID.
     */
    public static byte[] getHashOfCiphertexts(BlindVote blindVote) {
        return Hash.getSha256Hash(Bytes.concat(Hash.getSha256Hash(blindVote.getEncryptedVotes()),
                Hash.getSha256Hash(blindVote.getEncryptedMeritList())));
    }

    /**
     * Returns the OP_RETURN data which the transaction of the given blind vote must carry in a cycle with the given
     * result evaluation height.
     */
    public static byte[] getExpectedOpReturnData(BlindVote blindVote, int resultEvaluationHeight) throws IOException {
        if (DaoHardFork.isBlindVotePayloadCommitmentActivated(resultEvaluationHeight)) {
            return getPayloadCommitmentOpReturnData(blindVote.getEncryptedVotes(), blindVote.getEncryptedMeritList());
        }
        return getOpReturnData(getHashOfEncryptedVotes(blindVote.getEncryptedVotes()));
    }

    public static byte[] getPayloadCommitmentOpReturnData(byte[] encryptedVotes, byte[] encryptedMeritList)
            throws IOException {
        return getOpReturnData(Version.BLIND_VOTE_PAYLOAD_COMMITMENT,
                getHashOfPayloadCommitment(encryptedVotes, encryptedMeritList));
    }

    // Before the blind-vote payload commitment activation the merit list is signed for the blind vote transaction ID,
    // so the transaction commits only to the encrypted votes.
    public static byte[] getOpReturnData(byte[] hashOfEncryptedVotes) throws IOException {
        return getOpReturnData(Version.BLIND_VOTE, hashOfEncryptedVotes);
    }

    private static byte[] getOpReturnData(byte version, byte[] hash) throws IOException {
        try (ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
            outputStream.write(OpReturnType.BLIND_VOTE.getType());
            outputStream.write(version);
            outputStream.write(hash);
            byte[] bytes = outputStream.toByteArray();
            log.debug("OpReturnData: " + Utilities.bytesAsHexString(bytes));
            return bytes;
        } catch (IOException e) {
            // Not expected to happen ever
            e.printStackTrace();
            log.error(e.toString());
            throw e;
        }
    }

    public static Coin getFee(DaoStateService daoStateService, int chainHeight) {
        return daoStateService.getParamValueAsCoin(Param.BLIND_VOTE_FEE, chainHeight);
    }
}
