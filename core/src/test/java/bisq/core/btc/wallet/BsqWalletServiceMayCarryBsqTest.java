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

package bisq.core.btc.wallet;

import bisq.core.btc.setup.WalletsSetup;
import bisq.core.dao.governance.param.Param;
import bisq.core.dao.governance.period.PeriodService;
import bisq.core.dao.governance.proposal.ProposalConsensus;
import bisq.core.dao.monitoring.DaoStateMonitoringService;
import bisq.core.dao.node.full.RawBlock;
import bisq.core.dao.node.full.RawTx;
import bisq.core.dao.node.full.RawTxOutput;
import bisq.core.dao.node.parser.BlockParser;
import bisq.core.dao.node.parser.TxParser;
import bisq.core.dao.node.parser.exceptions.BlockHashNotConnectingException;
import bisq.core.dao.node.parser.exceptions.BlockHeightNotConnectingException;
import bisq.core.dao.state.DaoStateListener;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.GenesisTxInfo;
import bisq.core.dao.state.model.DaoState;
import bisq.core.dao.state.model.blockchain.OpReturnType;
import bisq.core.dao.state.model.blockchain.Tx;
import bisq.core.dao.state.model.blockchain.TxInput;
import bisq.core.dao.state.model.blockchain.TxOutput;
import bisq.core.dao.state.model.blockchain.TxOutputKey;
import bisq.core.dao.state.model.blockchain.TxOutputType;
import bisq.core.dao.state.model.blockchain.TxType;
import bisq.core.dao.state.model.governance.Cycle;
import bisq.core.dao.state.model.governance.DaoPhase;
import bisq.core.dao.state.model.governance.DecryptedBallotsWithMerits;
import bisq.core.dao.state.model.governance.EvaluatedProposal;
import bisq.core.dao.state.model.governance.Vote;
import bisq.core.user.Preferences;
import bisq.core.util.coin.BsqFormatter;

import bisq.common.app.Version;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.Context;
import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.SegwitAddress;
import org.bitcoinj.core.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionConfidence;
import org.bitcoinj.core.TransactionOutput;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.script.Script;
import org.bitcoinj.script.ScriptBuilder;
import org.bitcoinj.script.ScriptPattern;
import org.bitcoinj.wallet.Wallet;

import com.google.common.collect.ImmutableList;

import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * Which outputs of the BTC wallet a tx with BSQ inputs must not spend as BTC inputs, and which outputs the BSQ wallet
 * sends as BTC, against a DAO state which the production parser builds from blocks. See
 * docs/specifications/dao/btc-inputs-of-bsq-transactions.md.
 */
class BsqWalletServiceMayCarryBsqTest {
    private static final NetworkParameters PARAMS = MainNetParams.get();
    // Above the activation heights of the hard forks, so the current parser rules apply
    private static final int GENESIS_HEIGHT = 900_000;
    private static final long GENESIS_SUPPLY = 1_000_000;
    private static final String GENESIS_TX_ID = hash("genesis tx");
    private static final int CYCLE_DURATION = 10;
    private static final long BSQ_AMOUNT = 400_000;

    private final PeriodService periodService = mock(PeriodService.class);
    private final DaoStateMonitoringService monitor = mock(DaoStateMonitoringService.class);
    private DaoStateService daoStateService;
    private BlockParser blockParser;
    private BsqWalletService bsqWalletService;
    private NonBsqCoinSelector nonBsqCoinSelector;
    private Wallet btcWallet;
    private int nextHeight;

    @BeforeEach
    void setUp() {
        // Transactions look up their confidence in the context of the thread
        Context.propagate(new Context(PARAMS));
        daoStateService = spy(new DaoStateService(new DaoState(),
                new GenesisTxInfo(GENESIS_TX_ID, GENESIS_HEIGHT, GENESIS_SUPPLY), new BsqFormatter()));
        blockParser = new BlockParser(new TxParser(periodService, daoStateService), daoStateService);
        // Like the CycleService, which starts a new cycle in the first block of the cycle
        daoStateService.addDaoStateListener(new DaoStateListener() {
            @Override
            public void onNewBlockHeight(int blockHeight) {
                if ((blockHeight - GENESIS_HEIGHT) % CYCLE_DURATION == 0) {
                    daoStateService.addCycle(new Cycle(blockHeight,
                            ImmutableList.of(new DaoPhase(DaoPhase.Phase.PROPOSAL, CYCLE_DURATION - 1),
                                    new DaoPhase(DaoPhase.Phase.VOTE_REVEAL, 1))));
                }
            }
        });
        btcWallet = Wallet.createBasic(PARAMS);
        WalletsSetup walletsSetup = mock(WalletsSetup.class);
        when(walletsSetup.getBtcWallet()).thenReturn(btcWallet);
        nonBsqCoinSelector = new NonBsqCoinSelector(daoStateService, monitor);
        bsqWalletService = new BsqWalletService(walletsSetup, null, nonBsqCoinSelector,
                daoStateService, monitor, null, null, null, null, null);
        // The BSQ wallet passes its preferences to the selector, the tests need them only for the dust threshold
        nonBsqCoinSelector.setPreferences(mock(Preferences.class));

        nextHeight = GENESIS_HEIGHT;
        RawTxOutput genesisOutput = new RawTxOutput(0, GENESIS_SUPPLY, GENESIS_TX_ID, null, "genesis address", null,
                GENESIS_HEIGHT);
        parseRawBlock(new RawTx(GENESIS_TX_ID, GENESIS_HEIGHT, blockHash(GENESIS_HEIGHT), 1000L * GENESIS_HEIGHT,
                ImmutableList.of(), ImmutableList.of(genesisOutput)));
    }

    @Test
    void excludesBsqOutputOfParsedTx() {
        Transaction bsqTx = bsqTransferWithBtcChange();
        parseBlock(bsqTx);

        assertEquals(TxOutputType.BSQ_OUTPUT, txOutputType(bsqTx, 0));
        assertTrue(bsqWalletService.mayCarryBsq(bsqTx.getOutput(0)));
    }

    @Test
    void selectsBtcOutputOfParsedBsqTx() {
        Transaction bsqTx = bsqTransferWithBtcChange();
        parseBlock(bsqTx);

        assertEquals(TxOutputType.BTC_OUTPUT, txOutputType(bsqTx, 1));
        assertFalse(bsqWalletService.mayCarryBsq(bsqTx.getOutput(1)));
    }

    @Test
    void selectsOutputOfParsedBtcTx() {
        Transaction btcTx = btcTx();
        parseBlock(btcTx);

        assertFalse(daoStateService.getTx(btcTx.getTxId().toString()).isPresent());
        assertFalse(bsqWalletService.mayCarryBsq(btcTx.getOutput(0)));
    }

    @Test
    void selectsOutputOfTxBeforeTheGenesisBlock() {
        Transaction btcTx = btcTx();
        confirm(btcTx, GENESIS_HEIGHT - 1, blockHash(GENESIS_HEIGHT - 1));

        assertFalse(bsqWalletService.mayCarryBsq(btcTx.getOutput(0)));
    }

    @Test
    void failedCheckpointAlsoExcludesOutputsFromBeforeGenesis() {
        Transaction btcTx = btcTx();
        confirm(btcTx, GENESIS_HEIGHT - 1, blockHash(GENESIS_HEIGHT - 1));
        when(monitor.isCheckpointFailed()).thenReturn(true);

        assertTrue(bsqWalletService.mayCarryBsq(btcTx.getOutput(0)));
    }

    @Test
    void excludesOutputOfUnconfirmedTx() {
        Transaction bsqTx = bsqTransferWithBtcChange();
        bsqTx.getConfidence().setSource(TransactionConfidence.Source.NETWORK);
        bsqTx.getConfidence().setConfidenceType(TransactionConfidence.ConfidenceType.PENDING);

        // Once confirmed, the DAO parser would count output 0 as BSQ
        assertTrue(bsqWalletService.mayCarryBsq(bsqTx.getOutput(0)));
        assertTrue(bsqWalletService.mayCarryBsq(bsqTx.getOutput(1)));
    }

    @Test
    void excludesOutputOfBlockWhichTheDaoStateHasNotParsed() {
        Transaction bsqTx = bsqTransferWithBtcChange();
        confirm(bsqTx, nextHeight, blockHash(nextHeight));

        assertEquals(nextHeight - 1, daoStateService.getChainHeight());
        assertTrue(bsqWalletService.mayCarryBsq(bsqTx.getOutput(0)));
        assertTrue(bsqWalletService.mayCarryBsq(bsqTx.getOutput(1)));
    }

    @Test
    void excludesOutputOfAnotherBlockAtAParsedHeight() {
        // At a reorg the wallet can see the tx in a block which replaces the block the DAO state has parsed
        Transaction bsqTx = bsqTransferWithBtcChange();
        int height = nextHeight;
        parseBlock();
        confirm(bsqTx, height, hash("block of the other chain at " + height));

        assertTrue(bsqWalletService.mayCarryBsq(bsqTx.getOutput(0)));
        assertTrue(bsqWalletService.mayCarryBsq(bsqTx.getOutput(1)));
    }

    @Test
    void excludesEveryOutputWhenTheDaoCheckpointFailed() {
        Transaction btcTx = btcTx();
        parseBlock(btcTx);

        when(monitor.isCheckpointFailed()).thenReturn(true);

        assertTrue(bsqWalletService.mayCarryBsq(btcTx.getOutput(0)));
    }

    @Test
    void requiresBestChainAgreementWhenTheParentAppearsOnTwoBranches() {
        int height = nextHeight;
        Transaction btcTx = btcTx();
        parseBlock(btcTx);
        String otherHash = hash("other block");
        confirm(btcTx, height, otherHash);
        btcWallet.setLastBlockSeenHash(Sha256Hash.wrap(otherHash));

        assertTrue(bsqWalletService.mayCarryBsq(btcTx.getOutput(0)));

        btcWallet.setLastBlockSeenHash(Sha256Hash.wrap(blockHash(height)));
        assertFalse(bsqWalletService.mayCarryBsq(btcTx.getOutput(0)));
    }

    @Test
    void excludesAnOutputTheDaoRecordsAsSpentBsq() {
        Transaction parent = bsqTransferWithBtcChange();
        parseBlock(parent);
        Transaction spend = new Transaction(PARAMS);
        spend.addInput(parent.getOutput(0));
        spend.addOutput(parent.getOutput(0).getValue(), SegwitAddress.fromKey(PARAMS, new ECKey()));
        parseBlock(spend);

        // The BTC wallet still sees the parent but has switched away from the block containing the spend.
        btcWallet.setLastBlockSeenHash(Sha256Hash.wrap(hash("other tip")));
        assertFalse(daoStateService.isUnspent(new TxOutputKey(parent.getTxId().toString(), 0)));
        assertTrue(bsqWalletService.mayCarryBsq(parent.getOutput(0)));
        assertFalse(bsqWalletService.mayCarryBsq(parent.getOutput(1)));
    }

    @Test
    void excludesOutputWithoutParentTx() {
        TransactionOutput output = new TransactionOutput(PARAMS, null, Coin.valueOf(10_000),
                SegwitAddress.fromKey(PARAMS, new ECKey()));

        assertTrue(bsqWalletService.mayCarryBsq(output));
    }

    @Test
    void excludesIssuanceCandidateOfUndecidedRequest() {
        Transaction request = compensationRequest();
        parseBlock(request);

        assertEquals(TxType.COMPENSATION_REQUEST, daoStateService.getTx(request.getTxId().toString())
                .map(Tx::getTxType).orElseThrow());
        assertEquals(TxOutputType.ISSUANCE_CANDIDATE_OUTPUT, txOutputType(request, 1));
        // The output becomes BSQ only if the voting accepts the request
        assertFalse(daoStateService.isUnspent(new TxOutputKey(request.getTxId().toString(), 1)));
        assertTrue(bsqWalletService.mayCarryBsq(request.getOutput(1)));
    }

    @Test
    void selectsIssuanceCandidateAfterACycleWithoutVoteReveals() {
        Transaction request = compensationRequest();
        parseBlock(request);
        startNextCycle();

        assertTrue(daoStateService.isRejectedIssuanceOutput(new TxOutputKey(request.getTxId().toString(), 1)));
        assertFalse(bsqWalletService.mayCarryBsq(request.getOutput(1)));

        btcWallet.setLastBlockSeenHash(Sha256Hash.wrap(hash("other cycle result")));
        assertTrue(bsqWalletService.mayCarryBsq(request.getOutput(1)));

        // A shared block before the decision cannot establish the voting result either.
        btcWallet.setLastBlockSeenHeight(GENESIS_HEIGHT + 1);
        btcWallet.setLastBlockSeenHash(Sha256Hash.wrap(blockHash(GENESIS_HEIGHT + 1)));
        assertTrue(bsqWalletService.mayCarryBsq(request.getOutput(1)));
    }

    @Test
    void requiresTheRequestResultWhenItsCycleHadVoteReveals() {
        Transaction request = compensationRequest();
        String requestId = request.getTxId().toString();
        parseBlock(request);
        startNextCycle();
        TxOutput reveal = mock(TxOutput.class);
        String revealId = hash("cycle reveal");
        when(reveal.getBlockHeight()).thenReturn(GENESIS_HEIGHT + CYCLE_DURATION - 1);
        when(reveal.getTxId()).thenReturn(revealId);
        doReturn(Set.of(reveal)).when(daoStateService).getVoteRevealOpReturnTxOutputs();

        assertTrue(bsqWalletService.mayCarryBsq(request.getOutput(1)));

        DecryptedBallotsWithMerits ballots = mock(DecryptedBallotsWithMerits.class);
        doReturn(List.of(ballots)).when(daoStateService).getDecryptedBallotsWithMeritsList();
        when(ballots.getVoteRevealTxId()).thenReturn(hash("unrelated reveal"));
        assertTrue(bsqWalletService.mayCarryBsq(request.getOutput(1)));
        when(ballots.getVoteRevealTxId()).thenReturn(revealId);
        when(ballots.getVote(requestId)).thenReturn(Optional.empty());
        assertFalse(bsqWalletService.mayCarryBsq(request.getOutput(1)));
        when(ballots.getVote(requestId)).thenReturn(Optional.of(new Vote(true)));
        assertTrue(bsqWalletService.mayCarryBsq(request.getOutput(1)));

        EvaluatedProposal result = mock(EvaluatedProposal.class);
        when(result.getProposalTxId()).thenReturn(requestId);
        doReturn(List.of(result)).when(daoStateService).getEvaluatedProposalList();
        when(result.isAccepted()).thenReturn(true);
        assertTrue(bsqWalletService.mayCarryBsq(request.getOutput(1)));
        when(result.isAccepted()).thenReturn(false);
        assertFalse(bsqWalletService.mayCarryBsq(request.getOutput(1)));
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // BTC sent from the BSQ wallet
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Test
    void btcSendOfTheBsqWalletSkipsBsqOfABlockWhichTheDaoStateHasNotParsed() {
        Transaction bsqTx = bsqTransferWithBtcChange();
        confirm(bsqTx, nextHeight, blockHash(nextHeight));

        // Until the DAO state has parsed the block, it does not hold the BSQ output
        assertFalse(daoStateService.existsTxOutput(new TxOutputKey(bsqTx.getTxId().toString(), 0)));
        assertTrue(selectForBtcSend(bsqTx.getOutput(0)).isEmpty());

        parseBlock(bsqTx);
        assertTrue(selectForBtcSend(bsqTx.getOutput(0)).isEmpty());
    }

    @Test
    void btcSendOfTheBsqWalletSelectsBtcOnceTheDaoStateHasParsedItsBlock() {
        Transaction btcTx = btcTx();
        confirm(btcTx, nextHeight, blockHash(nextHeight));
        assertTrue(selectForBtcSend(btcTx.getOutput(0)).isEmpty());

        parseBlock(btcTx);
        assertEquals(List.of(btcTx.getOutput(0)), selectForBtcSend(btcTx.getOutput(0)));
    }

    @Test
    void btcSendOfTheBsqWalletAppliesTheDaoCheckToTheInputsWhichTheUserChose() {
        Transaction btcTx = btcTx();
        confirm(btcTx, nextHeight, blockHash(nextHeight));
        nonBsqCoinSelector.setUtxoCandidates(Set.of(btcTx.getOutput(0)));
        assertTrue(selectForBtcSend().isEmpty());

        parseBlock(btcTx);
        assertEquals(List.of(btcTx.getOutput(0)), selectForBtcSend());
    }

    // Unlike the rule for the BTC wallet, the BTC send of the BSQ wallet needs no known voting result, only the end of
    // the request's cycle
    @Test
    void btcSendOfTheBsqWalletSelectsARejectedCandidateWithoutAKnownResult() {
        Transaction request = compensationRequest();
        parseBlock(request);
        startNextCycle();
        TxOutput reveal = mock(TxOutput.class);
        when(reveal.getBlockHeight()).thenReturn(GENESIS_HEIGHT + CYCLE_DURATION - 1);
        when(reveal.getTxId()).thenReturn(hash("unaccounted reveal"));
        doReturn(Set.of(reveal)).when(daoStateService).getVoteRevealOpReturnTxOutputs();

        assertTrue(bsqWalletService.mayCarryBsq(request.getOutput(1)));
        assertEquals(List.of(request.getOutput(1)), selectForBtcSend(request.getOutput(1)));
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Helpers
    ///////////////////////////////////////////////////////////////////////////////////////////

    // Selects as the BTC send of the BSQ wallet does, from the given outputs or else from the inputs the user chose
    private List<TransactionOutput> selectForBtcSend(TransactionOutput... outputs) {
        return new ArrayList<>(nonBsqCoinSelector.select(NetworkParameters.MAX_MONEY, List.of(outputs)).gathered);
    }

    private void startNextCycle() {
        while ((nextHeight - GENESIS_HEIGHT) % CYCLE_DURATION != 0) {
            parseBlock();
        }
        parseBlock();
    }

    // Spends the genesis output: output 0 gets the BSQ, output 1 gets the rest of the input value as BTC
    private static Transaction bsqTransferWithBtcChange() {
        Transaction tx = new Transaction(PARAMS);
        tx.addInput(Sha256Hash.wrap(GENESIS_TX_ID), 0, ScriptBuilder.createEmpty());
        tx.addInput(Sha256Hash.wrap(hash("BTC input")), 0, ScriptBuilder.createEmpty());
        tx.addOutput(Coin.valueOf(GENESIS_SUPPLY), SegwitAddress.fromKey(PARAMS, new ECKey()));
        tx.addOutput(Coin.valueOf(BSQ_AMOUNT), SegwitAddress.fromKey(PARAMS, new ECKey()));
        return tx;
    }

    private static Transaction btcTx() {
        Transaction tx = new Transaction(PARAMS);
        tx.addInput(Sha256Hash.wrap(hash("BTC input")), 0, ScriptBuilder.createEmpty());
        tx.addOutput(Coin.valueOf(BSQ_AMOUNT), SegwitAddress.fromKey(PARAMS, new ECKey()));
        return tx;
    }

    // Like the request of the CompensationProposalFactory: the BSQ inputs pay the proposal fee, output 0 is the BSQ
    // change, output 1 the issuance candidate, which the BTC inputs fund
    private Transaction compensationRequest() {
        when(periodService.isInPhase(anyInt(), eq(DaoPhase.Phase.PROPOSAL))).thenReturn(true);
        long fee = daoStateService.getParamValueAsCoin(Param.PROPOSAL_FEE, nextHeight).value;
        byte[] opReturnData = ProposalConsensus.getOpReturnData(new byte[20],
                OpReturnType.COMPENSATION_REQUEST.getType(), Version.COMPENSATION_REQUEST);
        Transaction tx = new Transaction(PARAMS);
        tx.addInput(Sha256Hash.wrap(GENESIS_TX_ID), 0, ScriptBuilder.createEmpty());
        tx.addInput(Sha256Hash.wrap(hash("BTC input")), 0, ScriptBuilder.createEmpty());
        tx.addOutput(Coin.valueOf(GENESIS_SUPPLY - fee), SegwitAddress.fromKey(PARAMS, new ECKey()));
        tx.addOutput(Coin.valueOf(BSQ_AMOUNT), SegwitAddress.fromKey(PARAMS, new ECKey()));
        tx.addOutput(new TransactionOutput(PARAMS, tx, Coin.ZERO,
                ScriptBuilder.createOpReturnScript(opReturnData).getProgram()));
        return tx;
    }

    private TxOutputType txOutputType(Transaction transaction, int index) {
        return daoStateService.getTx(transaction.getTxId().toString())
                .map(tx -> tx.getTxOutputs().get(index).getTxOutputType())
                .orElseThrow();
    }

    // Parses the next block with the txs and confirms them in the wallet in that block
    private void parseBlock(Transaction... transactions) {
        int height = nextHeight;
        parseRawBlock(Arrays.stream(transactions)
                .map(transaction -> rawTx(transaction, height))
                .toArray(RawTx[]::new));
        for (Transaction transaction : transactions) {
            confirm(transaction, height, blockHash(height));
        }
        btcWallet.setLastBlockSeenHeight(height);
        btcWallet.setLastBlockSeenHash(Sha256Hash.wrap(blockHash(height)));
    }

    private void parseRawBlock(RawTx... rawTxs) {
        int height = nextHeight;
        protobuf.RawBlock.Builder rawBlock = protobuf.RawBlock.newBuilder();
        for (RawTx rawTx : rawTxs) {
            rawBlock.addRawTxs(rawTx.toProtoMessage());
        }
        RawBlock block = RawBlock.fromProto(protobuf.BaseBlock.newBuilder()
                .setHeight(height)
                .setTime(1000L * height)
                .setHash(blockHash(height))
                .setPreviousBlockHash(blockHash(height - 1))
                .setRawBlock(rawBlock)
                .build());
        try {
            blockParser.parseBlock(block);
        } catch (BlockHashNotConnectingException | BlockHeightNotConnectingException e) {
            throw new AssertionError(e);
        }
        nextHeight++;
    }

    // The DAO state gets the tx with the id, inputs and outputs which Bitcoin Core reports
    private static RawTx rawTx(Transaction transaction, int height) {
        String txId = transaction.getTxId().toString();
        List<TxInput> inputs = transaction.getInputs().stream()
                .map(input -> new TxInput(input.getOutpoint().getHash().toString(),
                        (int) input.getOutpoint().getIndex(), null))
                .collect(Collectors.toList());
        List<RawTxOutput> outputs = new ArrayList<>();
        for (TransactionOutput output : transaction.getOutputs()) {
            Script script = output.getScriptPubKey();
            byte[] opReturnData = ScriptPattern.isOpReturn(script) ? script.getChunks().get(1).data : null;
            outputs.add(new RawTxOutput(output.getIndex(), output.getValue().value, txId, null,
                    opReturnData == null ? "address" + output.getIndex() : null, opReturnData, height));
        }
        return new RawTx(txId, height, blockHash(height), 1000L * height,
                ImmutableList.copyOf(inputs), ImmutableList.copyOf(outputs));
    }

    // As the wallet records a tx which it sees in a block of the best chain
    private static void confirm(Transaction transaction, int height, String blockHash) {
        transaction.addBlockAppearance(Sha256Hash.wrap(blockHash), 0);
        transaction.getConfidence().setAppearedAtChainHeight(height);
    }

    private static String blockHash(int height) {
        return hash("block " + height);
    }

    private static String hash(String text) {
        return Sha256Hash.of(text.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
