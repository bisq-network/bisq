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

package bisq.core.dao.governance.merit;

import bisq.core.dao.DaoHardFork;
import bisq.core.dao.governance.voteresult.VoteResultException;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.Tx;
import bisq.core.dao.state.model.blockchain.TxInput;
import bisq.core.dao.state.model.governance.DaoArithmetics;
import bisq.core.dao.state.model.governance.DaoPhase;
import bisq.core.dao.state.model.governance.MeritList;

import bisq.common.crypto.Encryption;
import bisq.common.util.Utilities;

import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.TransactionOutPoint;

import com.google.common.primitives.Bytes;
import com.google.common.primitives.Ints;

import javax.crypto.SecretKey;

import java.nio.charset.StandardCharsets;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import lombok.extern.slf4j.Slf4j;

import static com.google.common.base.Preconditions.checkArgument;

@Slf4j
public class MeritConsensus {
    public static final int MERIT_CONSENSUS_V2_ACTIVATION_HEIGHT = 954_200;

    // Keeps the signed digest apart from any other message signed with an issuance key.
    private static final byte[] FIRST_INPUT_MERIT_SIGNATURE_TAG =
            "Bisq DAO merit claim for the first input of a blind vote".getBytes(StandardCharsets.US_ASCII);

    public static MeritList decryptMeritList(byte[] encryptedMeritList, SecretKey secretKey)
            throws VoteResultException.DecryptionException {
        try {
            byte[] decrypted = Encryption.decrypt(encryptedMeritList, secretKey);
            return MeritList.getMeritListFromBytes(decrypted);
        } catch (Throwable t) {
            throw new VoteResultException.DecryptionException(t);
        }
    }

    public static long getMeritStake(String blindVoteTxId, MeritList meritList, DaoStateService daoStateService) {
        return getMeritStake(blindVoteTxId, meritList, daoStateService, daoStateService.getChainHeight());
    }

    public static long getMeritStake(String blindVoteTxId,
                                     MeritList meritList,
                                     DaoStateService daoStateService,
                                     int evaluationBlockHeight) {
        if (isMeritConsensusV2Activated(evaluationBlockHeight)) {
            return MeritConsensusV2.getMeritStake(blindVoteTxId, meritList, daoStateService);
        } else {
            return MeritConsensusLegacy.getMeritStake(blindVoteTxId, meritList, daoStateService);
        }
    }

    public static boolean isMeritConsensusV2Activated(int blockHeight) {
        return blockHeight >= MERIT_CONSENSUS_V2_ACTIVATION_HEIGHT;
    }

    /**
     * Returns the merit stake of every given blind vote, keyed by blind vote transaction id.
     * <p>
     * From the activation of the cycle wide uniqueness rule the merit of a blind vote depends on the other blind votes
     * of the same cycle, so the merit lists of the whole cycle have to be evaluated together. Before that height each
     * blind vote keeps being evaluated on its own.
     */
    public static Map<String, Long> getMeritStakeByBlindVoteTxId(Map<String, MeritList> untrustedMeritListByBlindVoteTxId,
                                                                 DaoStateService daoStateService,
                                                                 int evaluationBlockHeight) {
        if (isCycleWideMeritUniquenessActivated(evaluationBlockHeight)) {
            return MeritConsensusV3.getMeritStakeByBlindVoteTxId(untrustedMeritListByBlindVoteTxId, daoStateService);
        }

        Map<String, Long> meritStakeByBlindVoteTxId = new HashMap<>();
        // Sorted, so that a fault which aborts the vote result calculation is raised at the same blind vote on every
        // node.
        new TreeMap<>(untrustedMeritListByBlindVoteTxId).forEach((blindVoteTxId, untrustedMeritList) ->
                meritStakeByBlindVoteTxId.put(blindVoteTxId,
                        getMeritStake(blindVoteTxId, untrustedMeritList, daoStateService, evaluationBlockHeight)));
        return meritStakeByBlindVoteTxId;
    }

    /**
     * An issuance may back merit at most once per cycle. This is a DAO consensus change and activates with hard fork 3,
     * because the merit consensus V2 activation height has already passed and cycles have been evaluated under its
     * rules, which must keep their result.
     */
    public static boolean isCycleWideMeritUniquenessActivated(int blockHeight) {
        return DaoHardFork.isHardFork3Activated(blockHeight);
    }

    /**
     * Returns the message which the merit claims of a blind vote must sign, or empty if the blind vote transaction is
     * not in the DAO state.
     * <p>
     * The rule is selected by the result evaluation height of the cycle of the blind vote transaction, like the other
     * rules for its payload. Before the blind-vote payload commitment activation the message is the transaction ID.
     * From activation it is derived from the outpoint which the first input of the transaction spends. That outpoint
     * is fixed before the transaction ID exists, so the transaction can commit to the signed merit list, and only one
     * transaction can spend it, so a claim cannot be used for another blind vote.
     */
    public static Optional<Sha256Hash> getMeritSignatureMessage(String blindVoteTxId, DaoStateService daoStateService) {
        return daoStateService.getTx(blindVoteTxId)
                .flatMap(blindVoteTx -> getMeritSignatureMessage(blindVoteTxId, blindVoteTx, daoStateService));
    }

    static Optional<Sha256Hash> getMeritSignatureMessage(String blindVoteTxId,
                                                         Tx blindVoteTx,
                                                         DaoStateService daoStateService) {
        int resultEvaluationHeight = daoStateService.getCycle(blindVoteTx.getBlockHeight())
                .map(cycle -> cycle.getFirstBlockOfPhase(DaoPhase.Phase.RESULT))
                .orElse(0);
        if (!DaoHardFork.isBlindVotePayloadCommitmentActivated(resultEvaluationHeight)) {
            return Optional.of(Sha256Hash.wrap(blindVoteTxId));
        }
        List<TxInput> txInputs = blindVoteTx.getTxInputs();
        if (txInputs.isEmpty()) {
            return Optional.empty();
        }
        TxInput firstTxInput = txInputs.get(0);
        return Optional.of(getFirstInputMeritSignatureMessage(firstTxInput.getConnectedTxOutputTxId(),
                firstTxInput.getConnectedTxOutputIndex()));
    }

    /**
     * Returns the merit signature message, from the blind-vote payload commitment activation, of a blind vote
     * transaction whose first input spends the given outpoint.
     */
    public static Sha256Hash getFirstInputMeritSignatureMessage(TransactionOutPoint spentOutPoint) {
        return getFirstInputMeritSignatureMessage(spentOutPoint.getHash().toString(), spentOutPoint.getIndex());
    }

    /**
     * The merit signature message from the blind-vote payload commitment activation: the SHA-256 hash of the domain
     * tag, the 32 bytes of the ID of the transaction whose output the first input of the blind vote transaction spends,
     * in the byte order of its usual hex form, and the index of that output as 4 bytes, big-endian.
     */
    static Sha256Hash getFirstInputMeritSignatureMessage(String spentTxId, long spentOutputIndex) {
        byte[] spentTxIdBytes = Utilities.decodeFromHex(spentTxId);
        checkArgument(spentTxIdBytes.length == 32, "Spent tx ID must have 32 bytes. spentTxId=%s", spentTxId);
        checkArgument(spentOutputIndex >= 0 && spentOutputIndex <= 0xFFFFFFFFL,
                "Spent output index is out of range. spentOutputIndex=%s", spentOutputIndex);
        return Sha256Hash.of(Bytes.concat(FIRST_INPUT_MERIT_SIGNATURE_TAG,
                spentTxIdBytes,
                Ints.toByteArray((int) spentOutputIndex)));
    }

    public static long getCurrentlyAvailableMerit(MeritList meritList, int currentChainHeight) {
        if (isMeritConsensusV2Activated(currentChainHeight)) {
            return MeritConsensusV2.getCurrentlyAvailableMerit(meritList, currentChainHeight);
        } else {
            return MeritConsensusLegacy.getCurrentlyAvailableMerit(meritList, currentChainHeight);
        }
    }
}
