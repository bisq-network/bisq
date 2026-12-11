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

import bisq.core.btc.exceptions.TransactionVerificationException;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.WalletsManager;
import bisq.core.dao.DaoHardFork;
import bisq.core.dao.exceptions.PublishToP2PNetworkException;
import bisq.core.dao.governance.LogCapture;
import bisq.core.dao.governance.ballot.BallotListService;
import bisq.core.dao.governance.blindvote.storage.BlindVotePayload;
import bisq.core.dao.governance.merit.MeritConsensus;
import bisq.core.dao.governance.myvote.MyVote;
import bisq.core.dao.governance.myvote.MyVoteList;
import bisq.core.dao.governance.myvote.MyVoteListService;
import bisq.core.dao.governance.param.Param;
import bisq.core.dao.governance.period.PeriodService;
import bisq.core.dao.governance.proposal.MyProposalListService;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.TxType;
import bisq.core.dao.state.model.governance.Ballot;
import bisq.core.dao.state.model.governance.CompensationProposal;
import bisq.core.dao.state.model.governance.DaoPhase;
import bisq.core.dao.state.model.governance.GenericProposal;
import bisq.core.dao.state.model.governance.Issuance;
import bisq.core.dao.state.model.governance.IssuanceType;
import bisq.core.dao.state.model.governance.Merit;
import bisq.core.dao.state.model.governance.Proposal;
import bisq.core.dao.state.model.governance.Vote;

import bisq.network.p2p.P2PService;

import bisq.common.handlers.ExceptionHandler;
import bisq.common.handlers.ResultHandler;
import bisq.common.persistence.PersistenceManager;
import bisq.common.util.Utilities;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionOutput;
import org.bitcoinj.crypto.DeterministicKey;
import org.bitcoinj.crypto.HDKeyDerivation;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.script.ScriptBuilder;

import javax.crypto.SecretKey;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MyBlindVoteListServiceTest {
    private static final NetworkParameters PARAMS = MainNetParams.get();
    private static final String ISSUANCE_TX_ID = "9876543210fedcba9876543210fedcba9876543210fedcba9876543210fedcba";
    private static final int CHAIN_HEIGHT = 1_000;
    private static final Coin FEE = Coin.valueOf(200);
    private static final Coin STAKE = Coin.valueOf(10_000);

    private final DeterministicKey issuanceKey = issuanceKey();
    private final Transaction fundingTx = fundingTx();
    private final P2PService p2PService = mock(P2PService.class);
    private final DaoStateService daoStateService = mock(DaoStateService.class);
    private final PeriodService periodService = mock(PeriodService.class);
    private final WalletsManager walletsManager = mock(WalletsManager.class);
    private final BsqWalletService bsqWalletService = mock(BsqWalletService.class);
    private final BtcWalletService btcWalletService = mock(BtcWalletService.class);
    private final BallotListService ballotListService = mock(BallotListService.class);
    @SuppressWarnings("unchecked")
    private final PersistenceManager<MyVoteList> votePersistence = mock(PersistenceManager.class);
    private final MyVoteListService myVoteListService = spy(new MyVoteListService(daoStateService, votePersistence));
    private final ExceptionHandler exceptionHandler = mock(ExceptionHandler.class);

    @ParameterizedTest
    @ValueSource(classes = {BlindVoteConsensus.class, MyBlindVoteListService.class, MyVoteListService.class})
    void publicationLogsOmitPlaintextBallots(Class<?> logSource) throws Exception {
        MyBlindVoteListService service = service(DaoHardFork.getBlindVotePayloadCommitmentActivationHeight());
        completeWithBtcInputAfterBsqInputs();
        String proposalTxId = "ab".repeat(32);
        Vote vote = new Vote(false);
        Ballot ballot = new Ballot(new GenericProposal("proposal", "link", null).cloneProposal(proposalTxId), vote);
        when(ballotListService.getValidBallotsOfCycle()).thenReturn(List.of(ballot));

        List<String> messages = LogCapture.captureMessages(logSource,
                () -> service.publishBlindVote(STAKE, () -> {}, exceptionHandler));

        verifyNoInteractions(exceptionHandler);
        MyVote savedVote = myVoteListService.getMyVoteList().getList().get(0);
        String keyHex = Utilities.bytesAsHexString(savedVote.getSecretKey().getEncoded());
        String sortedBallots = List.of(ballot).toString();
        String plaintextVotes = new VoteWithProposalTxIdList(
                List.of(new VoteWithProposalTxId(proposalTxId, vote))).toString();
        assertFalse(messages.stream().anyMatch(message -> message.contains(keyHex)), "vote key");
        assertFalse(messages.stream().anyMatch(message -> message.contains(sortedBallots)), "sorted ballots");
        assertFalse(messages.stream().anyMatch(message -> message.contains(plaintextVotes)), "plaintext vote list");
        assertFalse(messages.stream().anyMatch(message -> message.contains("accepted=false")), "vote choice");
        if (logSource == MyVoteListService.class) {
            assertTrue(messages.stream().anyMatch(message -> message.contains(savedVote.getBlindVoteTxId())));
        }
    }

    @Test
    void voteSerializationMismatchReportsOnlyWhatFailed() throws Exception {
        MyBlindVoteListService service = service(DaoHardFork.getBlindVotePayloadCommitmentActivationHeight(), true);
        Vote vote = mock(Vote.class);
        when(vote.isAccepted()).thenReturn(true);
        when(vote.toProtoMessage()).thenReturn(protobuf.Vote.getDefaultInstance());
        Ballot ballot = new Ballot(new GenericProposal("proposal", "link", null).cloneProposal("ab".repeat(32)), vote);
        when(ballotListService.getValidBallotsOfCycle()).thenReturn(List.of(ballot));

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> service.publishBlindVote(STAKE, () -> {}, exceptionHandler));

        assertEquals("Canonical blind vote encrypted votes plaintext serialization differs " +
                        "from legacy protobuf serialization.",
                exception.getMessage());
    }

    @Test
    void fromActivationTheMeritListIsSignedForTheFirstInputAndCommittedInTheTx() throws Exception {
        MyBlindVoteListService service = service(DaoHardFork.getBlindVotePayloadCommitmentActivationHeight());
        completeWithBtcInputAfterBsqInputs();

        service.publishBlindVote(STAKE, () -> {
        }, exceptionHandler);

        verifyNoInteractions(exceptionHandler);
        BlindVote blindVote = publishedBlindVote();
        assertArrayEquals(BlindVoteConsensus.getPayloadCommitmentOpReturnData(blindVote.getEncryptedVotes(),
                blindVote.getEncryptedMeritList()), committedOpReturnData());
        Sha256Hash firstInputMessage = MeritConsensus.getFirstInputMeritSignatureMessage(
                fundingTx.getOutput(1).getOutPointFor());
        assertTrue(issuanceKey.verify(firstInputMessage, ECKey.ECDSASignature.decodeFromDER(
                publishedMerit().getSignature())));
    }

    @Test
    void beforeActivationTheMeritListIsSignedForTheTxIdAndOnlyTheVotesAreCommitted() throws Exception {
        MyBlindVoteListService service = service(DaoHardFork.getBlindVotePayloadCommitmentActivationHeight() - 1);
        completeWithBtcInputAfterBsqInputs();

        service.publishBlindVote(STAKE, () -> {
        }, exceptionHandler);

        verifyNoInteractions(exceptionHandler);
        BlindVote blindVote = publishedBlindVote();
        assertArrayEquals(BlindVoteConsensus.getOpReturnData(
                        BlindVoteConsensus.getHashOfEncryptedVotes(blindVote.getEncryptedVotes())),
                committedOpReturnData());
        assertTrue(issuanceKey.verify(Sha256Hash.wrap(blindVote.getTxId()), ECKey.ECDSASignature.decodeFromDER(
                publishedMerit().getSignature())));
    }

    @Test
    void fromActivationCreationStopsIfTheCompletedTxSpendsAnotherOutPointFirst() throws Exception {
        MyBlindVoteListService service = service(DaoHardFork.getBlindVotePayloadCommitmentActivationHeight());
        when(btcWalletService.completePreparedBlindVoteTx(any(), any(), any())).thenAnswer(invocation -> {
            Transaction preparedTx = invocation.getArgument(0);
            Transaction tx = new Transaction(PARAMS);
            tx.addInput(fundingTx.getOutput(0));
            preparedTx.getInputs().forEach(tx::addInput);
            preparedTx.getOutputs().forEach(tx::addOutput);
            return tx;
        });

        service.publishBlindVote(STAKE, () -> {
        }, exceptionHandler);

        ArgumentCaptor<Throwable> exception = ArgumentCaptor.forClass(Throwable.class);
        verify(exceptionHandler).handleException(exception.capture());
        assertInstanceOf(TransactionVerificationException.class, exception.getValue());
        verifyNoInteractions(p2PService, myVoteListService, walletsManager);
    }

    @Test
    void creationStopsIfTheCycleOfTheChainHeightIsUnknown() throws Exception {
        MyBlindVoteListService service = service(0);

        service.publishBlindVote(STAKE, () -> {
        }, exceptionHandler);

        ArgumentCaptor<Throwable> exception = ArgumentCaptor.forClass(Throwable.class);
        verify(exceptionHandler).handleException(exception.capture());
        assertInstanceOf(IllegalStateException.class, exception.getValue());
        verify(bsqWalletService, never()).getPreparedBlindVoteTx(any(), any());
        verifyNoInteractions(p2PService, myVoteListService, walletsManager);
    }

    private MyBlindVoteListService service(int resultEvaluationHeight) throws Exception {
        return service(resultEvaluationHeight, false);
    }

    private MyBlindVoteListService service(int resultEvaluationHeight, boolean verifyVotesSerialization) throws Exception {
        when(daoStateService.getChainHeight()).thenReturn(CHAIN_HEIGHT);
        when(periodService.getChainHeight()).thenReturn(CHAIN_HEIGHT);
        when(periodService.getFirstBlockOfPhase(CHAIN_HEIGHT, DaoPhase.Phase.RESULT))
                .thenReturn(resultEvaluationHeight);
        when(daoStateService.getParamValueAsCoin(Param.BLIND_VOTE_FEE, CHAIN_HEIGHT)).thenReturn(FEE);

        // One merit from an own compensation request of a past cycle.
        Proposal compensationProposal = new CompensationProposal("name",
                "link",
                Coin.valueOf(10_000),
                "B123",
                null).cloneProposal(ISSUANCE_TX_ID);
        MyProposalListService myProposalListService = mock(MyProposalListService.class);
        when(myProposalListService.getList()).thenReturn(List.of(compensationProposal));
        when(periodService.isTxInPastCycle(ISSUANCE_TX_ID, CHAIN_HEIGHT)).thenReturn(true);
        when(daoStateService.getIssuanceSetForType(IssuanceType.COMPENSATION)).thenReturn(Set.of(new Issuance(
                ISSUANCE_TX_ID, 500, 100_000, Utilities.encodeToHex(issuanceKey.getPubKey()),
                IssuanceType.COMPENSATION)));
        when(bsqWalletService.findKeyFromPubKey(any())).thenReturn(issuanceKey);

        Transaction preparedTx = new Transaction(PARAMS);
        preparedTx.addInput(fundingTx.getOutput(1));
        preparedTx.addOutput(STAKE, new ECKey());
        when(bsqWalletService.getPreparedBlindVoteTx(FEE, STAKE)).thenReturn(preparedTx);
        when(bsqWalletService.signTxAndVerifyNoDustOutputs(any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(p2PService.addPersistableNetworkPayload(any(), anyBoolean())).thenReturn(true);

        @SuppressWarnings("unchecked")
        PersistenceManager<MyBlindVoteList> persistenceManager = mock(PersistenceManager.class);
        return new MyBlindVoteListService(p2PService,
                daoStateService,
                periodService,
                walletsManager,
                persistenceManager,
                bsqWalletService,
                btcWalletService,
                ballotListService,
                myVoteListService,
                myProposalListService,
                verifyVotesSerialization,
                false);
    }

    private void completeWithBtcInputAfterBsqInputs() throws Exception {
        when(btcWalletService.completePreparedBlindVoteTx(any(), any(), any())).thenAnswer(invocation -> {
            Transaction preparedTx = invocation.getArgument(0);
            byte[] opReturnData = invocation.getArgument(1);
            Transaction tx = new Transaction(PARAMS);
            preparedTx.getInputs().forEach(tx::addInput);
            tx.addInput(fundingTx.getOutput(0));
            preparedTx.getOutputs().forEach(tx::addOutput);
            tx.addOutput(new TransactionOutput(PARAMS, tx, Coin.ZERO,
                    ScriptBuilder.createOpReturnScript(opReturnData).getProgram()));
            return tx;
        });
    }

    private byte[] committedOpReturnData() throws Exception {
        ArgumentCaptor<byte[]> opReturnData = ArgumentCaptor.forClass(byte[].class);
        verify(btcWalletService).completePreparedBlindVoteTx(any(), opReturnData.capture(), any());
        return opReturnData.getValue();
    }

    private BlindVote publishedBlindVote() {
        ArgumentCaptor<BlindVote> blindVote = ArgumentCaptor.forClass(BlindVote.class);
        verify(myVoteListService).createAndAddMyVote(any(), any(), blindVote.capture());
        return blindVote.getValue();
    }

    private Merit publishedMerit() throws Exception {
        ArgumentCaptor<SecretKey> secretKey = ArgumentCaptor.forClass(SecretKey.class);
        ArgumentCaptor<BlindVote> blindVote = ArgumentCaptor.forClass(BlindVote.class);
        verify(myVoteListService).createAndAddMyVote(any(), secretKey.capture(), blindVote.capture());
        List<Merit> merits = MeritConsensus.decryptMeritList(blindVote.getValue().getEncryptedMeritList(),
                secretKey.getValue()).getList();
        assertEquals(1, merits.size());
        return merits.get(0);
    }

    private static DeterministicKey issuanceKey() {
        byte[] seed = new byte[32];
        Arrays.fill(seed, (byte) 0x07);
        return HDKeyDerivation.createMasterPrivateKey(seed);
    }

    private static Transaction fundingTx() {
        Transaction fundingTx = new Transaction(PARAMS);
        fundingTx.addOutput(Coin.COIN, new ECKey());
        fundingTx.addOutput(Coin.COIN, new ECKey());
        return fundingTx;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @SuppressWarnings("unchecked")
    void publishesTransactionOnlyAfterPayloadAdmission(boolean admitted) throws Exception {
        P2PService p2p = mock(P2PService.class);
        PeriodService periods = mock(PeriodService.class);
        when(periods.getFirstBlockOfPhase(0, DaoPhase.Phase.RESULT)).thenReturn(1);
        BsqWalletService bsq = mock(BsqWalletService.class);
        BtcWalletService btc = mock(BtcWalletService.class);
        WalletsManager wallets = mock(WalletsManager.class);
        MyVoteListService votes = mock(MyVoteListService.class);
        MyBlindVoteListService service = new MyBlindVoteListService(p2p, mock(DaoStateService.class),
                periods, wallets, mock(PersistenceManager.class), bsq, btc,
                mock(BallotListService.class), votes, mock(MyProposalListService.class), false, false);
        Transaction tx = mock(Transaction.class);
        when(bsq.getPreparedBlindVoteTx(any(), eq(Coin.COIN))).thenReturn(tx);
        when(btc.completePreparedBlindVoteTx(eq(tx), any(), any())).thenReturn(tx);
        when(bsq.signTxAndVerifyNoDustOutputs(tx)).thenReturn(tx);
        when(tx.getTxId()).thenReturn(Sha256Hash.ZERO_HASH);
        when(p2p.addPersistableNetworkPayload(any(BlindVotePayload.class), eq(true))).thenReturn(admitted);
        ResultHandler success = mock(ResultHandler.class);
        ExceptionHandler error = mock(ExceptionHandler.class);

        service.publishBlindVote(Coin.COIN, success, error);

        verify(p2p).addPersistableNetworkPayload(any(BlindVotePayload.class), eq(true));
        if (admitted) {
            assertEquals(1, service.getMyBlindVoteList().getList().size());
            verify(votes).createAndAddMyVote(any(), any(), any());
            verify(wallets).publishAndCommitBsqTx(eq(tx), eq(TxType.BLIND_VOTE), any());
            verifyNoInteractions(error);
        } else {
            verify(error).handleException(any(PublishToP2PNetworkException.class));
            verifyNoInteractions(wallets, votes, success);
            assertEquals(0, service.getMyBlindVoteList().getList().size());
        }
    }
}
