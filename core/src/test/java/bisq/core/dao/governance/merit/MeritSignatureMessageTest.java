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
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.Tx;
import bisq.core.dao.state.model.blockchain.TxInput;
import bisq.core.dao.state.model.governance.Cycle;
import bisq.core.dao.state.model.governance.DaoPhase;
import bisq.core.dao.state.model.governance.Issuance;
import bisq.core.dao.state.model.governance.IssuanceType;
import bisq.core.dao.state.model.governance.Merit;
import bisq.core.dao.state.model.governance.MeritList;

import bisq.common.util.Utilities;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.params.MainNetParams;

import com.google.common.collect.ImmutableList;
import com.google.common.primitives.Bytes;

import java.nio.charset.StandardCharsets;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MeritSignatureMessageTest {
    private static final String BLIND_VOTE_TX_ID = txId("blind-vote-tx");
    private static final String EARLIER_BLIND_VOTE_TX_ID = txId("earlier-blind-vote-tx");
    private static final String SPENT_TX_ID = txId("spent-tx");
    private static final String OTHER_SPENT_TX_ID = txId("other-spent-tx");
    private static final long ISSUANCE_AMOUNT = 100_000;

    @Test
    void beforeActivationTheMessageIsTheBlindVoteTxId() {
        DaoStateService daoStateService = mock(DaoStateService.class);
        addBlindVoteTx(daoStateService, BLIND_VOTE_TX_ID, activationHeight() - 1, firstInput());

        assertEquals(Optional.of(Sha256Hash.wrap(BLIND_VOTE_TX_ID)),
                MeritConsensus.getMeritSignatureMessage(BLIND_VOTE_TX_ID, daoStateService));
    }

    @Test
    void fromActivationTheMessageIsTheTaggedOutPointOfTheFirstInput() {
        DaoStateService daoStateService = mock(DaoStateService.class);
        addBlindVoteTx(daoStateService, BLIND_VOTE_TX_ID, activationHeight(),
                firstInput(), new TxInput(OTHER_SPENT_TX_ID, 0, null));
        Sha256Hash expected = Sha256Hash.of(Bytes.concat(
                "Bisq DAO merit claim for the first input of a blind vote".getBytes(StandardCharsets.US_ASCII),
                Utilities.decodeFromHex(SPENT_TX_ID),
                new byte[]{0, 0, 0, 3}));

        assertEquals(Optional.of(expected), MeritConsensus.getMeritSignatureMessage(BLIND_VOTE_TX_ID, daoStateService));
    }

    @Test
    void thereIsNoMessageForABlindVoteTxMissingFromTheDaoState() {
        DaoStateService daoStateService = mock(DaoStateService.class);
        when(daoStateService.getTx(BLIND_VOTE_TX_ID)).thenReturn(Optional.empty());

        assertEquals(Optional.empty(), MeritConsensus.getMeritSignatureMessage(BLIND_VOTE_TX_ID, daoStateService));
    }

    @Test
    void creationAndVerificationDeriveTheSameMessageForARealTransaction() {
        NetworkParameters params = MainNetParams.get();
        Transaction fundingTx = new Transaction(params);
        fundingTx.addOutput(Coin.COIN, new ECKey());
        fundingTx.addOutput(Coin.COIN, new ECKey());
        Transaction blindVoteTx = new Transaction(params);
        blindVoteTx.addInput(fundingTx.getOutput(1));
        blindVoteTx.addInput(fundingTx.getOutput(0));
        Sha256Hash createdMessage = MeritConsensus.getFirstInputMeritSignatureMessage(
                blindVoteTx.getInput(0).getOutpoint());

        // The DAO state holds each input as the spent tx ID in its usual hex form and the output index.
        String fundingTxId = fundingTx.getTxId().toString();
        DaoStateService daoStateService = mock(DaoStateService.class);
        addBlindVoteTx(daoStateService, BLIND_VOTE_TX_ID, activationHeight(),
                new TxInput(fundingTxId, 1, null), new TxInput(fundingTxId, 0, null));

        assertEquals(Optional.of(createdMessage),
                MeritConsensus.getMeritSignatureMessage(BLIND_VOTE_TX_ID, daoStateService));
        assertNotEquals(createdMessage,
                MeritConsensus.getFirstInputMeritSignatureMessage(blindVoteTx.getInput(1).getOutpoint()));
    }

    @Test
    void fromActivationOnlyAClaimSignedForTheFirstInputEarnsMerit() {
        ECKey key = new ECKey();
        int blindVoteTxHeight = activationHeight() - 500;
        Issuance issuance = compensationIssuance(key, blindVoteTxHeight);
        DaoStateService daoStateService = daoStateService(issuance);
        addBlindVoteTx(daoStateService, BLIND_VOTE_TX_ID, blindVoteTxHeight, activationHeight(),
                firstInput(), new TxInput(OTHER_SPENT_TX_ID, 0, null));

        int resultEvaluationHeight = activationHeight();
        assertEquals(ISSUANCE_AMOUNT, meritStakeOfCycle(daoStateService, resultEvaluationHeight,
                merit(issuance, key, MeritConsensus.getFirstInputMeritSignatureMessage(SPENT_TX_ID, 3))));
        assertEquals(0, meritStakeOfCycle(daoStateService, resultEvaluationHeight,
                merit(issuance, key, Sha256Hash.wrap(BLIND_VOTE_TX_ID))));
        assertEquals(0, meritStakeOfCycle(daoStateService, resultEvaluationHeight,
                merit(issuance, key, MeritConsensus.getFirstInputMeritSignatureMessage(SPENT_TX_ID, 4))));
        assertEquals(0, meritStakeOfCycle(daoStateService, resultEvaluationHeight,
                merit(issuance, key, MeritConsensus.getFirstInputMeritSignatureMessage(OTHER_SPENT_TX_ID, 0))));
    }

    @Test
    void beforeActivationOnlyAClaimSignedForTheTxIdEarnsMerit() {
        ECKey key = new ECKey();
        int blindVoteTxHeight = activationHeight() - 500;
        Issuance issuance = compensationIssuance(key, blindVoteTxHeight);
        DaoStateService daoStateService = daoStateService(issuance);
        addBlindVoteTx(daoStateService, BLIND_VOTE_TX_ID, blindVoteTxHeight, activationHeight() - 1, firstInput());
        int resultEvaluationHeight = activationHeight() - 1;
        assertEquals(ISSUANCE_AMOUNT, meritStakeOfCycle(daoStateService, resultEvaluationHeight,
                merit(issuance, key, Sha256Hash.wrap(BLIND_VOTE_TX_ID))));
        assertEquals(0, meritStakeOfCycle(daoStateService, resultEvaluationHeight,
                merit(issuance, key, MeritConsensus.getFirstInputMeritSignatureMessage(SPENT_TX_ID, 3))));
    }

    @Test
    void displayedMeritUsesTheRuleOfTheCycleOfTheBlindVote() {
        ECKey key = new ECKey();
        int blindVoteTxHeight = activationHeight() - 500;
        int earlierBlindVoteTxHeight = blindVoteTxHeight - 4_680;
        Issuance issuance = compensationIssuance(key, earlierBlindVoteTxHeight);
        DaoStateService daoStateService = daoStateService(issuance);
        when(daoStateService.getChainHeight()).thenReturn(activationHeight() + 10_000);
        addBlindVoteTx(daoStateService, BLIND_VOTE_TX_ID, blindVoteTxHeight, activationHeight(), firstInput());
        addBlindVoteTx(daoStateService, EARLIER_BLIND_VOTE_TX_ID, earlierBlindVoteTxHeight,
                activationHeight() - 4_680, firstInput());

        assertEquals(MeritConsensusV2.getWeightedMeritAmount(issuance, blindVoteTxHeight),
                MeritConsensus.getMeritStake(BLIND_VOTE_TX_ID, new MeritList(List.of(
                        merit(issuance, key, MeritConsensus.getFirstInputMeritSignatureMessage(SPENT_TX_ID, 3)))),
                        daoStateService));
        assertEquals(0, MeritConsensus.getMeritStake(BLIND_VOTE_TX_ID, new MeritList(List.of(
                        merit(issuance, key, Sha256Hash.wrap(BLIND_VOTE_TX_ID)))),
                daoStateService));
        assertEquals(ISSUANCE_AMOUNT, MeritConsensus.getMeritStake(EARLIER_BLIND_VOTE_TX_ID, new MeritList(List.of(
                        merit(issuance, key, Sha256Hash.wrap(EARLIER_BLIND_VOTE_TX_ID)))),
                daoStateService));
    }

    @Test
    void legacyRulesUseTheMessageOfTheCycleOfTheBlindVote() {
        // On regtest the legacy rules still evaluate the merit at chain heights below the merit consensus V2
        // activation, when the blind-vote payload commitment is already active.
        ECKey key = new ECKey();
        int evaluationHeight = MeritConsensus.MERIT_CONSENSUS_V2_ACTIVATION_HEIGHT - 1;
        int blindVoteTxHeight = evaluationHeight - 100;
        int earlierBlindVoteTxHeight = blindVoteTxHeight - 1_000;
        Issuance issuance = compensationIssuance(key, blindVoteTxHeight - 4_680);
        DaoStateService daoStateService = daoStateService(issuance);
        addBlindVoteTx(daoStateService, BLIND_VOTE_TX_ID, blindVoteTxHeight, activationHeight(), firstInput());
        addBlindVoteTx(daoStateService, EARLIER_BLIND_VOTE_TX_ID, earlierBlindVoteTxHeight, activationHeight() - 1,
                firstInput());

        assertEquals(legacyWeightedMeritAmount(issuance, blindVoteTxHeight),
                MeritConsensus.getMeritStake(BLIND_VOTE_TX_ID, new MeritList(List.of(merit(issuance, key,
                                MeritConsensus.getFirstInputMeritSignatureMessage(SPENT_TX_ID, 3)))),
                        daoStateService, evaluationHeight));
        assertEquals(0, MeritConsensus.getMeritStake(BLIND_VOTE_TX_ID, new MeritList(List.of(
                        merit(issuance, key, Sha256Hash.wrap(BLIND_VOTE_TX_ID)))),
                daoStateService, evaluationHeight));
        assertEquals(legacyWeightedMeritAmount(issuance, earlierBlindVoteTxHeight),
                MeritConsensus.getMeritStake(EARLIER_BLIND_VOTE_TX_ID, new MeritList(List.of(
                                merit(issuance, key, Sha256Hash.wrap(EARLIER_BLIND_VOTE_TX_ID)))),
                        daoStateService, evaluationHeight));
    }

    private static long legacyWeightedMeritAmount(Issuance issuance, int blindVoteTxHeight) {
        return MeritConsensusLegacy.getWeightedMeritAmount(issuance.getAmount(), issuance.getChainHeight(),
                blindVoteTxHeight, 50_000);
    }

    private static long meritStakeOfCycle(DaoStateService daoStateService, int resultEvaluationHeight, Merit merit) {
        return MeritConsensus.getMeritStakeByBlindVoteTxId(
                        Map.of(BLIND_VOTE_TX_ID, new MeritList(List.of(merit))),
                        daoStateService,
                        resultEvaluationHeight)
                .get(BLIND_VOTE_TX_ID);
    }

    private static int activationHeight() {
        return DaoHardFork.getBlindVotePayloadCommitmentActivationHeight();
    }

    private static TxInput firstInput() {
        return new TxInput(SPENT_TX_ID, 3, null);
    }

    private static void addBlindVoteTx(DaoStateService daoStateService,
                                       String blindVoteTxId,
                                       int resultEvaluationHeight,
                                       TxInput... txInputs) {
        addBlindVoteTx(daoStateService, blindVoteTxId, resultEvaluationHeight - 500, resultEvaluationHeight, txInputs);
    }

    private static void addBlindVoteTx(DaoStateService daoStateService,
                                       String blindVoteTxId,
                                       int blindVoteTxHeight,
                                       int resultEvaluationHeight,
                                       TxInput... txInputs) {
        Tx blindVoteTx = mock(Tx.class);
        when(blindVoteTx.getBlockHeight()).thenReturn(blindVoteTxHeight);
        when(blindVoteTx.getTxInputs()).thenReturn(ImmutableList.copyOf(txInputs));
        when(daoStateService.getTx(blindVoteTxId)).thenReturn(Optional.of(blindVoteTx));
        Cycle cycle = mock(Cycle.class);
        when(cycle.getFirstBlockOfPhase(DaoPhase.Phase.RESULT)).thenReturn(resultEvaluationHeight);
        when(daoStateService.getCycle(blindVoteTxHeight)).thenReturn(Optional.of(cycle));
    }

    private static DaoStateService daoStateService(Issuance issuance) {
        DaoStateService daoStateService = mock(DaoStateService.class);
        when(daoStateService.getIssuance(issuance.getTxId(), IssuanceType.COMPENSATION))
                .thenReturn(Optional.of(issuance));
        return daoStateService;
    }

    private static Issuance compensationIssuance(ECKey key, int issuanceHeight) {
        return new Issuance(txId("compensation-tx"),
                issuanceHeight,
                ISSUANCE_AMOUNT,
                Utilities.encodeToHex(key.getPubKey()),
                IssuanceType.COMPENSATION);
    }

    private static Merit merit(Issuance issuance, ECKey key, Sha256Hash meritSignatureMessage) {
        return new Merit(issuance, key.sign(meritSignatureMessage).encodeToDER());
    }

    private static String txId(String seed) {
        return Sha256Hash.of(seed.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
