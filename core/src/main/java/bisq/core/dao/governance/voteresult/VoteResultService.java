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

package bisq.core.dao.governance.voteresult;

import bisq.core.dao.DaoHardFork;
import bisq.core.dao.DaoSetupService;
import bisq.core.dao.governance.ballot.BallotListService;
import bisq.core.dao.governance.blindvote.BlindVote;
import bisq.core.dao.governance.blindvote.BlindVoteConsensus;
import bisq.core.dao.governance.blindvote.BlindVoteListService;
import bisq.core.dao.governance.blindvote.VoteWithProposalTxId;
import bisq.core.dao.governance.blindvote.VoteWithProposalTxIdList;
import bisq.core.dao.governance.merit.MeritConsensus;
import bisq.core.dao.governance.param.Param;
import bisq.core.dao.governance.period.PeriodService;
import bisq.core.dao.governance.proposal.IssuanceProposal;
import bisq.core.dao.governance.voteresult.issuance.IssuanceService;
import bisq.core.dao.governance.votereveal.VoteRevealConsensus;
import bisq.core.dao.state.DaoStateListener;
import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.Block;
import bisq.core.dao.state.model.blockchain.Tx;
import bisq.core.dao.state.model.blockchain.TxOutput;
import bisq.core.dao.state.model.governance.Ballot;
import bisq.core.dao.state.model.governance.BallotList;
import bisq.core.dao.state.model.governance.ChangeParamProposal;
import bisq.core.dao.state.model.governance.ConfiscateBondProposal;
import bisq.core.dao.state.model.governance.Cycle;
import bisq.core.dao.state.model.governance.DaoArithmetics;
import bisq.core.dao.state.model.governance.DaoPhase;
import bisq.core.dao.state.model.governance.DecryptedBallotsWithMerits;
import bisq.core.dao.state.model.governance.EvaluatedProposal;
import bisq.core.dao.state.model.governance.MeritList;
import bisq.core.dao.state.model.governance.ParamChange;
import bisq.core.dao.state.model.governance.Proposal;
import bisq.core.dao.state.model.governance.ProposalVoteResult;
import bisq.core.dao.state.model.governance.RemoveAssetProposal;
import bisq.core.dao.state.model.governance.Role;
import bisq.core.dao.state.model.governance.RoleProposal;
import bisq.core.dao.state.model.governance.Vote;
import bisq.core.locale.CurrencyUtil;

import bisq.network.p2p.storage.P2PDataStorage;

import bisq.common.util.MathUtils;
import bisq.common.util.PermutationUtil;
import bisq.common.util.Utilities;

import javax.inject.Inject;

import com.google.common.annotations.VisibleForTesting;

import javafx.collections.FXCollections;
import javafx.collections.ObservableList;

import javax.crypto.SecretKey;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.Getter;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;

import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;

/**
 * Calculates the result of the voting at the VoteResult period.
 * We take all data from the bitcoin domain and additionally the blindVote list which we received from the p2p network.
 * Due to eventual consistency we use the hash of the data view of the voters (majority by merit+stake). If our local
 * blindVote list contains the blindVotes used by the voters we can calculate the result, otherwise we need to request
 * the missing blindVotes from the network.
 */
@Slf4j
public class VoteResultService implements DaoStateListener, DaoSetupService {
    // A separate budget keeps the full historical subset search available on a miss.
    private static final int MAX_SINGLE_TX_LIST_CHECKS = 1_000;

    private final DaoStateService daoStateService;
    private final PeriodService periodService;
    private final BallotListService ballotListService;
    private final BlindVoteListService blindVoteListService;
    private final IssuanceService issuanceService;
    private final MissingDataRequestService missingDataRequestService;
    @Getter
    private final ObservableList<VoteResultException> voteResultExceptions = FXCollections.observableArrayList();
    @Getter
    private Set<DecryptedBallotsWithMerits> invalidDecryptedBallotsWithMeritItems = new HashSet<>();


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    public VoteResultService(DaoStateService daoStateService,
                             PeriodService periodService,
                             BallotListService ballotListService,
                             BlindVoteListService blindVoteListService,
                             IssuanceService issuanceService,
                             MissingDataRequestService missingDataRequestService) {
        this.daoStateService = daoStateService;
        this.periodService = periodService;
        this.ballotListService = ballotListService;
        this.blindVoteListService = blindVoteListService;
        this.issuanceService = issuanceService;
        this.missingDataRequestService = missingDataRequestService;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // DaoSetupService
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public void addListeners() {
        daoStateService.addDaoStateListener(this);
    }

    @Override
    public void start() {
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // DaoStateListener
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    public void onParseBlockComplete(Block block) {
        maybeCalculateVoteResult(block.getHeight());
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Private
    ///////////////////////////////////////////////////////////////////////////////////////////

    private void maybeCalculateVoteResult(int chainHeight) {
        if (isInVoteResultPhase(chainHeight)) {
            log.info("CalculateVoteResult at chainHeight={}", chainHeight);
            Cycle currentCycle = periodService.getCurrentCycle();
            checkNotNull(currentCycle, "currentCycle must not be null");
            long startTs = System.currentTimeMillis();

            Set<DecryptedBallotsWithMerits> voteRevealDataSet = getVoteRevealDataSet(chainHeight);
            if (!voteRevealDataSet.isEmpty()) {
                // From the voteRevealDataSet we create a map with the hash of the blind vote list as key and the
                // aggregated stake as value (no merit as that is part of the P2P network data and might lead to inconsistency).
                // That map is used for calculating the majority of the blind vote lists.
                // There might be conflicting versions due the eventually consistency of the P2P network (if some blind
                // vote payloads do not arrive at all voters) which would lead to consensus failure in the result calculation.
                // To solve that problem we will only consider the blind votes valid which are matching the majority hash.
                // If multiple data views would have the same stake we sort additionally by the hex value of the
                // blind vote hash and use the first one in the sorted list as winner.
                // A node which has a local blindVote list which does not match the winner data view will try
                // permutations of his local list and if that does not succeed he need to recover it's
                // local blindVote list by requesting the correct list from other peers.
                try {
                    Map<P2PDataStorage.ByteArray, Long> stakeByHashOfBlindVoteListMap = getStakeByHashOfBlindVoteListMap(voteRevealDataSet, chainHeight);

                    // Get majority hash
                    byte[] majorityBlindVoteListHash = calculateMajorityBlindVoteListHash(stakeByHashOfBlindVoteListMap, chainHeight);

                    // Before the activated rule, malformed merit payloads were removed before majority matching.
                    // From activation, majority matching must use the complete committed list; merit decryptability
                    // is considered only when selecting among same-txid payloads after an exact match.
                    Map<String, byte[]> voteRevealOpReturnDataByBlindVoteTxId =
                            getVoteRevealOpReturnDataByBlindVoteTxId(voteRevealDataSet);
                    List<BlindVote> blindVoteListForMajorityHash =
                            getBlindVoteListForMajorityHash(voteRevealOpReturnDataByBlindVoteTxId, chainHeight);

                    // Is our local list matching the majority data view?
                    Optional<List<BlindVote>> optionalBlindVoteListMatchingMajorityHash =
                            findBlindVoteListMatchingMajorityHash(majorityBlindVoteListHash,
                                    blindVoteListForMajorityHash,
                                    chainHeight);
                    if (optionalBlindVoteListMatchingMajorityHash.isPresent()) {
                        List<BlindVote> blindVoteList = optionalBlindVoteListMatchingMajorityHash.get();
                        log.debug("blindVoteListMatchingMajorityHash: {}",
                                blindVoteList.stream()
                                        .map(e -> "blindVoteTxId=" + e.getTxId() + ", Stake=" + e.getStake())
                                        .collect(Collectors.toList()));

                        // We need to filter and decrypt the result list according to the exact blind vote payloads
                        // from the majority hash list. Before the payload commitment activation a txid-only match can
                        // keep a forged duplicate payload.
                        Set<DecryptedBallotsWithMerits> filteredDecryptedBallotsWithMeritsSet =
                                getDecryptedBallotsWithMeritsMatchingBlindVoteList(voteRevealDataSet,
                                        blindVoteList,
                                        currentCycle,
                                        chainHeight);

                        // Only if we have all blind vote payloads and know the right list matching the majority we add
                        // it to our state. Otherwise we are not in consensus with the network.
                        daoStateService.addDecryptedBallotsWithMeritsSet(filteredDecryptedBallotsWithMeritsSet);

                        Set<EvaluatedProposal> evaluatedProposals = getEvaluatedProposals(filteredDecryptedBallotsWithMeritsSet, chainHeight);
                        daoStateService.addEvaluatedProposalSet(evaluatedProposals);
                        Set<EvaluatedProposal> acceptedEvaluatedProposals = getAcceptedEvaluatedProposals(evaluatedProposals);
                        applyAcceptedProposals(acceptedEvaluatedProposals, chainHeight);
                        log.info("processAllVoteResults completed");
                    } else {
                        String msg = "We could not find a list which matches the majority so we cannot calculate the vote result. Please restart and resync the DAO state.";
                        log.warn(msg);
                        voteResultExceptions.add(new VoteResultException(currentCycle, new Exception(msg)));
                    }
                } catch (Throwable e) {
                    log.warn(e.toString());
                    log.warn("voteRevealDataSet " + voteRevealDataSet);
                    e.printStackTrace();
                    voteResultExceptions.add(new VoteResultException(currentCycle, e));
                }
            } else {
                log.info("There have not been any votes in that cycle. chainHeight={}", chainHeight);
            }
            log.info("Evaluating vote result took {} ms", System.currentTimeMillis() - startTs);
        }
    }

    @VisibleForTesting
    Set<DecryptedBallotsWithMerits> getVoteRevealDataSet(int chainHeight) {
        // We want all voteRevealTxOutputs which are in current cycle we are processing.
        return daoStateService.getVoteRevealOpReturnTxOutputs().stream()
                .filter(txOutput -> periodService.isTxInCorrectCycle(txOutput.getTxId(), chainHeight))
                .filter(this::isInVoteRevealPhase)
                .map(txOutputToVoteRevealData(chainHeight))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    private boolean isInVoteRevealPhase(TxOutput txOutput) {
        String voteRevealTx = txOutput.getTxId();
        boolean txInPhase = periodService.isTxInPhase(voteRevealTx, DaoPhase.Phase.VOTE_REVEAL);
        if (!txInPhase)
            log.warn("We got a vote reveal tx with was not in the correct phase of that cycle. voteRevealTxId={}", voteRevealTx);

        return txInPhase;
    }

    @NotNull
    private Function<TxOutput, DecryptedBallotsWithMerits> txOutputToVoteRevealData(int chainHeight) {
        return voteRevealTxOutput -> {
            String voteRevealTxId = voteRevealTxOutput.getTxId();
            Cycle currentCycle = periodService.getCurrentCycle();
            checkNotNull(currentCycle, "currentCycle must not be null");
            try {
                byte[] voteRevealOpReturnData = voteRevealTxOutput.getOpReturnData();
                Optional<Tx> optionalVoteRevealTx = daoStateService.getTx(voteRevealTxId);
                checkArgument(optionalVoteRevealTx.isPresent(), "optionalVoteRevealTx must be present. voteRevealTxId=" + voteRevealTxId);
                Tx voteRevealTx = optionalVoteRevealTx.get();

                // Here we use only blockchain tx data so far so we don't have risks with missing P2P network data.
                // We work back from the voteRealTx to the blindVoteTx to calculate the majority hash. From that we
                // will derive the blind vote list we will use for result calculation and as it was based on
                // blockchain data it will be consistent for all peers independent on their P2P network data state.
                TxOutput blindVoteStakeOutput = VoteResultConsensus.getConnectedBlindVoteStakeOutput(voteRevealTx, daoStateService);
                String blindVoteTxId = blindVoteStakeOutput.getTxId();

                // We ignore the reveal of a blind vote tx of an earlier cycle, which a voter who missed the vote
                // reveal phase publishes later, and of one which a client without the rule of the cycle created.
                // Such a reveal only unlocks the stake.
                if (!VoteResultConsensus.isBlindVoteTxOfCycle(blindVoteTxId, daoStateService, periodService,
                        chainHeight)) {
                    log.warn("We got a vote reveal of a blind vote tx which is not in the blind vote phase of the " +
                                    "cycle or lacks the OP_RETURN version of the cycle. We ignore that vote reveal. " +
                                    "voteRevealTxId={}, blindVoteTxId={}",
                            voteRevealTxId, blindVoteTxId);
                    return null;
                }

                VoteResultConsensus.validateBlindVoteTx(blindVoteTxId, daoStateService, periodService, chainHeight);

                byte[] hashOfBlindVoteList = VoteResultConsensus.getHashOfBlindVoteList(voteRevealOpReturnData);
                long blindVoteStake = blindVoteStakeOutput.getValue();

                // Majority selection must only depend on blockchain data. Decrypting a locally selected P2P payload
                // here would let malformed payload data remove this reveal and its stake before majority selection.
                return getVoteRevealData(voteRevealTxId, blindVoteTxId, hashOfBlindVoteList,
                        blindVoteStake);
            } catch (Throwable e) {
                log.error("Could not create DecryptedBallotsWithMerits from voteRevealTxId {} because of " +
                        "exception: {}", voteRevealTxId, e.toString());
                voteResultExceptions.add(new VoteResultException(currentCycle, e));
                return null;
            }
        };
    }

    @NotNull
    private DecryptedBallotsWithMerits getVoteRevealData(
            String voteRevealTxId, String blindVoteTxId, byte[] hashOfBlindVoteList, long blindVoteStake) {
        // Ballots and merits are populated only after resolving the exact majority blind vote list.
        BallotList emptyBallotList = new BallotList(new ArrayList<>());
        MeritList emptyMeritList = new MeritList(new ArrayList<>());
        return new DecryptedBallotsWithMerits(hashOfBlindVoteList, blindVoteTxId, voteRevealTxId,
                blindVoteStake, emptyBallotList, emptyMeritList);
    }

    @VisibleForTesting
    Set<DecryptedBallotsWithMerits> getDecryptedBallotsWithMeritsMatchingBlindVoteList(
            Set<DecryptedBallotsWithMerits> decryptedBallotsWithMeritsSet,
            List<BlindVote> blindVoteList,
            Cycle currentCycle,
            int chainHeight) {
        Map<String, List<BlindVote>> blindVotesByTxIdMap = blindVoteList.stream()
                .collect(Collectors.groupingBy(BlindVote::getTxId));
        Map<String, byte[]> voteRevealOpReturnDataByTxIdMap = daoStateService.getVoteRevealOpReturnTxOutputs().stream()
                .filter(txOutput -> txOutput.getOpReturnData() != null)
                .collect(Collectors.toMap(TxOutput::getTxId, TxOutput::getOpReturnData, (first, second) -> first));

        return decryptedBallotsWithMeritsSet.stream()
                .map(decryptedBallotsWithMerits -> getDecryptedBallotsWithMeritsMatchingBlindVoteListItem(
                        decryptedBallotsWithMerits,
                        blindVotesByTxIdMap,
                        voteRevealOpReturnDataByTxIdMap,
                        currentCycle,
                        chainHeight))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    @Nullable
    private DecryptedBallotsWithMerits getDecryptedBallotsWithMeritsMatchingBlindVoteListItem(
            DecryptedBallotsWithMerits decryptedBallotsWithMerits,
            Map<String, List<BlindVote>> blindVotesByTxIdMap,
            Map<String, byte[]> voteRevealOpReturnDataByTxIdMap,
            Cycle currentCycle,
            int chainHeight) {
        String blindVoteTxId = decryptedBallotsWithMerits.getBlindVoteTxId();
        List<BlindVote> blindVoteCandidates = blindVotesByTxIdMap.get(blindVoteTxId);
        if (blindVoteCandidates == null || blindVoteCandidates.isEmpty()) {
            invalidDecryptedBallotsWithMeritItems.add(decryptedBallotsWithMerits);
            return null;
        }

        String voteRevealTxId = decryptedBallotsWithMerits.getVoteRevealTxId();
        byte[] voteRevealOpReturnData = voteRevealOpReturnDataByTxIdMap.get(voteRevealTxId);
        if (voteRevealOpReturnData == null) {
            log.warn("We could not find vote reveal OP_RETURN data for voteRevealTxId={}", voteRevealTxId);
            invalidDecryptedBallotsWithMeritItems.add(decryptedBallotsWithMerits);
            return null;
        }

        BlindVote blindVote = selectBlindVotePayload(blindVoteCandidates, voteRevealOpReturnData, chainHeight);

        try {
            return getDecryptedBallotsWithMerits(voteRevealTxId,
                    currentCycle,
                    voteRevealOpReturnData,
                    blindVoteTxId,
                    decryptedBallotsWithMerits.getHashOfBlindVoteList(),
                    decryptedBallotsWithMerits.getStake(),
                    blindVote,
                    chainHeight);
        } catch (VoteResultException.MissingBallotException |
                 VoteResultException.DuplicateVoteProposalTxIdException exception) {
            log.error("Could not create DecryptedBallotsWithMerits from voteRevealTxId {} because of exception: {}",
                    voteRevealTxId,
                    exception.toString());
            voteResultExceptions.add(new VoteResultException(currentCycle, exception));
            return null;
        }
    }

    @Nullable
    private DecryptedBallotsWithMerits getDecryptedBallotsWithMerits(
            String voteRevealTxId, Cycle currentCycle, byte[] voteRevealOpReturnData, String blindVoteTxId,
            byte[] hashOfBlindVoteList, long blindVoteStake, BlindVote blindVote, int chainHeight)
            throws VoteResultException.MissingBallotException,
            VoteResultException.DuplicateVoteProposalTxIdException {
        SecretKey secretKey = VoteResultConsensus.getSecretKey(voteRevealOpReturnData);
        VoteWithProposalTxIdList voteWithProposalTxIdList;
        try {
            voteWithProposalTxIdList = VoteResultConsensus.decryptVotes(blindVote.getEncryptedVotes(), secretKey);
        } catch (VoteResultException.DecryptionException decryptionException) {
            log.error("Could not decrypt votes. This vote reveal and blind vote will be ignored. " +
                    "VoteRevealTxId={}. DecryptionException={}", voteRevealTxId, decryptionException.toString());
            voteResultExceptions.add(new VoteResultException(currentCycle, decryptionException));
            return null;
        }

        // We lookup for the proposals we have in our local list which match the txId from the
        // voteWithProposalTxIdList and create a ballot list with the proposal and the vote from
        // the voteWithProposalTxIdList
        BallotList ballotList = createBallotList(voteWithProposalTxIdList, chainHeight);
        MeritList meritList;
        try {
            meritList = MeritConsensus.decryptMeritList(blindVote.getEncryptedMeritList(), secretKey);
        } catch (VoteResultException.DecryptionException decryptionException) {
            // Before the payload commitment activation the blind vote transaction commits to the encrypted votes,
            // but not to the encrypted merit list, so a malformed merit duplicate must not remove the committed ballot
            // and stake. From activation only the voter can commit to a merit list which does not decrypt.
            log.error("Could not decrypt merit list. The ballot and stake remain valid with zero merit. " +
                    "VoteRevealTxId={}. DecryptionException={}", voteRevealTxId, decryptionException.toString());
            voteResultExceptions.add(new VoteResultException(currentCycle, decryptionException));
            meritList = new MeritList(new ArrayList<>());
        }

        log.debug("Add entry to decryptedBallotsWithMeritsSet: blindVoteTxId={}, voteRevealTxId={}, blindVoteStake={}, ballotList={}",
                blindVoteTxId, voteRevealTxId, blindVoteStake, ballotList);
        return new DecryptedBallotsWithMerits(hashOfBlindVoteList, blindVoteTxId, voteRevealTxId, blindVoteStake,
                ballotList, meritList);
    }

    private BallotList createBallotList(VoteWithProposalTxIdList voteWithProposalTxIdList, int chainHeight)
            throws VoteResultException.MissingBallotException,
            VoteResultException.DuplicateVoteProposalTxIdException {
        // voteWithProposalTxIdList is the list of ProposalTxId + vote from the blind vote (decrypted vote data)

        // We convert the list to a map with proposalTxId as key and the vote as value. As the vote can be null we
        // wrap it into an optional.
        Map<String, Optional<Vote>> voteByTxIdMap = getVoteByTxIdMap(voteWithProposalTxIdList, chainHeight);

        // We make a map with proposalTxId as key and the ballot as value out of our stored ballot list.
        // This can contain ballots which have been added later and have a null value for the vote. Identical
        // persisted proposals are harmless duplicates; conflicting canonical proposals indicate local corruption.
        Map<String, Ballot> ballotByTxIdMap = ballotListService.getValidBallotsOfCycle().stream()
                .collect(Collectors.toMap(Ballot::getTxId, ballot -> ballot, VoteResultService::mergeBallots));

        // It could be that we missed some proposalPayloads.
        // If we have votes with proposals which are not found in our ballots we add it to missingBallots.
        List<String> missingBallots = new ArrayList<>();
        List<Ballot> ballots = voteByTxIdMap.entrySet().stream()
                .map(entry -> {
                    String txId = entry.getKey();
                    if (ballotByTxIdMap.containsKey(txId)) {
                        Ballot ballot = ballotByTxIdMap.get(txId);
                        // We create a new Ballot with the proposal from the ballot list and the vote from our decrypted votes
                        // We clone the ballot instead applying the vote to the existing ballot from ballotListService
                        // The items from ballotListService.getBallotList() contains my votes.

                        if (ballot.getVote() != null) {
                            // If we had set a vote it was an own active vote
                            if (!entry.getValue().isPresent()) {
                                log.warn("We found a local vote but don't have that vote in the data from the " +
                                        "blind vote. ballot={}", ballot);
                            } else if (!ballot.getVote().equals(entry.getValue().get())) {
                                log.warn("We found a local vote but the vote from the " +
                                                "blind vote does not match. ballot={}, vote from blindVote data={}",
                                        ballot, entry.getValue().get());
                            }
                        }

                        // We only return accepted or rejected votes
                        return entry.getValue().map(vote -> new Ballot(ballot.getProposal(), vote)).orElse(null);
                    } else {
                        // We got a vote but we don't have the ballot (which includes the proposal)
                        // We add it to the missing list to handle it as exception later. We want all missing data so we
                        // do not throw here.
                        log.warn("missingBallot for proposal with txId={}. Optional tx={}", txId, daoStateService.getTx(txId));
                        missingBallots.add(txId);
                        return null;
                    }
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toList());

        if (!missingBallots.isEmpty())
            throw new VoteResultException.MissingBallotException(ballots, missingBallots);

        // If we received a proposal after we had already voted we consider it as a proposal withhold attack and
        // treat the proposal as it was voted with a rejected vote.
        ballotByTxIdMap.entrySet().stream()
                .filter(e -> !voteByTxIdMap.containsKey(e.getKey()))
                .map(Map.Entry::getValue)
                .forEach(ballot -> {
                    log.warn("We have a proposal which was not part of our blind vote and reject it. " +
                            "Proposal={}", ballot.getProposal());
                    ballots.add(new Ballot(ballot.getProposal(), new Vote(false)));
                });

        // Let's keep the data more deterministic by sorting it by txId. Though we are not using the sorting.
        ballots.sort(Comparator.comparing(Ballot::getTxId));
        return new BallotList(ballots);
    }

    private static Ballot mergeBallots(Ballot first, Ballot second) {
        if (!Arrays.equals(first.getProposal().encodeCanonical(), second.getProposal().encodeCanonical())) {
            throw new VoteResultException.ConflictingBallotProposalException(first.getTxId());
        }

        // The local vote is diagnostic only while reconstructing another voter's ballot list. Either ballot
        // therefore produces the same consensus proposal and the decrypted vote replaces the local vote below.
        return first;
    }

    private Map<String, Optional<Vote>> getVoteByTxIdMap(VoteWithProposalTxIdList voteWithProposalTxIdList,
                                                          int chainHeight)
            throws VoteResultException.DuplicateVoteProposalTxIdException {
        if (!DaoHardFork.isDuplicateVoteProposalTxIdValidationActivated(chainHeight)) {
            return voteWithProposalTxIdList.getList().stream()
                    .collect(Collectors.toMap(VoteWithProposalTxId::getProposalTxId,
                            voteWithProposalTxId -> Optional.ofNullable(voteWithProposalTxId.getVote())));
        }

        Map<String, Optional<Vote>> voteByTxIdMap = new HashMap<>();
        for (VoteWithProposalTxId voteWithProposalTxId : voteWithProposalTxIdList.getList()) {
            String proposalTxId = voteWithProposalTxId.getProposalTxId();
            if (voteByTxIdMap.containsKey(proposalTxId)) {
                throw new VoteResultException.DuplicateVoteProposalTxIdException(proposalTxId);
            }
            voteByTxIdMap.put(proposalTxId, Optional.ofNullable(voteWithProposalTxId.getVote()));
        }
        return voteByTxIdMap;
    }

    private Map<P2PDataStorage.ByteArray, Long> getStakeByHashOfBlindVoteListMap(Set<DecryptedBallotsWithMerits> decryptedBallotsWithMeritsSet, long chainHeight) {
        // Don't use byte[] as key as byte[] uses object identity for equals and hashCode
        Map<P2PDataStorage.ByteArray, Long> map = new HashMap<>();
        decryptedBallotsWithMeritsSet.forEach(decryptedBallotsWithMerits -> {
            P2PDataStorage.ByteArray hash = new P2PDataStorage.ByteArray(decryptedBallotsWithMerits.getHashOfBlindVoteList());
            map.putIfAbsent(hash, 0L);
            // We must not use the merit(stake) as that is from the P2P network data and it is not guaranteed that we
            // have received it. We must rely only on blockchain data. The stake is from the vote reveal tx input.
            long aggregatedStake = map.get(hash);
            long stake = decryptedBallotsWithMerits.getStake();
            aggregatedStake = addBlindVoteListStake(aggregatedStake, stake, chainHeight);
            map.put(hash, aggregatedStake);

            log.debug("blindVoteTxId={}, stake={}",
                    decryptedBallotsWithMerits.getBlindVoteTxId(), stake);
        });
        return map;
    }

    private byte[] calculateMajorityBlindVoteListHash(Map<P2PDataStorage.ByteArray, Long> stakes, long chainHeight)
            throws VoteResultException.ValidationException, VoteResultException.ConsensusException {
        List<HashWithStake> stakeList = stakes.entrySet().stream()
                .map(entry -> new HashWithStake(entry.getKey().bytes, entry.getValue()))
                .collect(Collectors.toList());
        return VoteResultConsensus.getMajorityHash(stakeList, chainHeight);
    }

    private Map<String, byte[]> getVoteRevealOpReturnDataByBlindVoteTxId(
            Set<DecryptedBallotsWithMerits> voteRevealDataSet) {
        Map<String, byte[]> voteRevealOpReturnDataByVoteRevealTxId = daoStateService.getVoteRevealOpReturnTxOutputs().stream()
                .filter(txOutput -> txOutput.getOpReturnData() != null)
                .collect(Collectors.toMap(TxOutput::getTxId, TxOutput::getOpReturnData, (first, second) -> first));
        Map<String, byte[]> result = new HashMap<>();
        voteRevealDataSet.forEach(voteRevealData -> {
            byte[] opReturnData = voteRevealOpReturnDataByVoteRevealTxId.get(voteRevealData.getVoteRevealTxId());
            if (opReturnData != null) {
                result.putIfAbsent(voteRevealData.getBlindVoteTxId(), opReturnData);
            }
        });
        return result;
    }

    @VisibleForTesting
    List<BlindVote> getBlindVoteListForMajorityHash(
            Map<String, byte[]> voteRevealOpReturnDataByBlindVoteTxId,
            int chainHeight) {
        List<BlindVote> sortedBlindVoteList =
                BlindVoteConsensus.getSortedBlindVoteListOfCycle(blindVoteListService, chainHeight);
        if (DaoHardFork.isBlindVoteMeritDecryptabilityActivated(chainHeight)) {
            return sortedBlindVoteList;
        }

        return sortedBlindVoteList.stream()
                .filter(blindVote -> canDecryptMeritBeforeMajorityMatching(blindVote,
                        voteRevealOpReturnDataByBlindVoteTxId))
                .collect(Collectors.toList());
    }

    private boolean canDecryptMeritBeforeMajorityMatching(
            BlindVote blindVote,
            Map<String, byte[]> voteRevealOpReturnDataByBlindVoteTxId) {
        byte[] voteRevealOpReturnData = voteRevealOpReturnDataByBlindVoteTxId.get(blindVote.getTxId());
        if (voteRevealOpReturnData == null) {
            // The vote reveal for this blind vote is not on-chain in the current cycle. We cannot yet judge
            // the payload, so we keep it: it may still be needed to reconstruct the majority hash, and no
            // attack is possible until the secret key has been revealed.
            return true;
        }
        boolean decryptable = canDecryptMerit(blindVote, voteRevealOpReturnData);
        if (!decryptable) {
            log.warn("Filtering out blind vote payload whose merit list does not decrypt under the on-chain " +
                            "secret key. blindVoteTxId={}",
                    blindVote.getTxId());
        }
        return decryptable;
    }

    private boolean canDecryptMerit(BlindVote blindVote, byte[] voteRevealOpReturnData) {
        try {
            SecretKey secretKey = VoteResultConsensus.getSecretKey(voteRevealOpReturnData);
            MeritConsensus.decryptMeritList(blindVote.getEncryptedMeritList(), secretKey);
            return true;
        } catch (VoteResultException.DecryptionException e) {
            return false;
        }
    }

    private BlindVote selectBlindVotePayload(List<BlindVote> blindVoteCandidates,
                                              byte[] voteRevealOpReturnData,
                                              int chainHeight) {
        if (!DaoHardFork.isBlindVoteMeritDecryptabilityActivated(chainHeight) ||
                blindVoteCandidates.size() == 1) {
            return blindVoteCandidates.get(0);
        }

        // From the payload commitment activation the candidates are ordered by the hash of their ciphertexts, so the
        // fields which anyone can change between nodes cannot decide which candidate counts.
        List<BlindVote> sortedCandidates =
                BlindVoteConsensus.getSortedBlindVoteListOfCycle(blindVoteCandidates, chainHeight);
        Optional<BlindVote> decryptableCandidate = sortedCandidates.stream()
                .filter(blindVote -> canDecryptMerit(blindVote, voteRevealOpReturnData))
                .findFirst();
        if (decryptableCandidate.isPresent()) {
            return decryptableCandidate.get();
        }

        log.warn("No same-txid blind vote payload has a decryptable merit list. The canonical payload will be " +
                        "used with zero merit. blindVoteTxId={}, candidateCount={}",
                sortedCandidates.get(0).getTxId(),
                sortedCandidates.size());
        return sortedCandidates.get(0);
    }

    private Optional<List<BlindVote>> findBlindVoteListMatchingMajorityHash(byte[] majorityVoteListHash,
                                                                            List<BlindVote> blindVotes,
                                                                            int resultEvaluationHeight) {
        if (isListMatchingMajority(majorityVoteListHash, blindVotes, resultEvaluationHeight, true))
            return Optional.of(blindVotes);

        Optional<List<BlindVote>> match = matchSingleTransactionVariants(majorityVoteListHash, blindVotes,
                resultEvaluationHeight, MAX_SINGLE_TX_LIST_CHECKS);
        if (match.isPresent())
            return match;

        match = findPermutatedListMatchingMajority(majorityVoteListHash, blindVotes, resultEvaluationHeight);
        if (match.isEmpty()) {
            log.warn("Could not reconstruct the majority blind-vote list. Requesting missing governance data.");
            missingDataRequestService.sendRepublishRequest();
        }
        return match;
    }

    // Equal transaction IDs are contiguous under both historical ordering rules. Try omitting a whole
    // group or keeping one of its members, preserving every other entry in its original position.
    @VisibleForTesting
    static Optional<List<BlindVote>> matchSingleTransactionVariants(byte[] majorityHash,
                                                                    List<BlindVote> sortedVotes,
                                                                    int resultEvaluationHeight,
                                                                    int checksLeft) {
        int start = 0;
        while (start < sortedVotes.size() && checksLeft > 0) {
            String txId = sortedVotes.get(start).getTxId();
            int end = start + 1;
            while (end < sortedVotes.size() && txId.equals(sortedVotes.get(end).getTxId()))
                end++;

            if (end - start > 1) {
                List<BlindVote> candidate = new ArrayList<>(sortedVotes.subList(0, start));
                candidate.addAll(sortedVotes.subList(end, sortedVotes.size()));
                checksLeft--;
                if (isListMatchingMajority(majorityHash, candidate, resultEvaluationHeight, false))
                    return Optional.of(candidate);

                candidate.add(start, sortedVotes.get(start));
                for (int i = start; i < end && checksLeft > 0; i++) {
                    candidate.set(start, sortedVotes.get(i));
                    checksLeft--;
                    if (isListMatchingMajority(majorityHash, candidate, resultEvaluationHeight, false))
                        return Optional.of(candidate);
                }
            }
            start = end;
        }
        return Optional.empty();
    }

    private Optional<List<BlindVote>> findPermutatedListMatchingMajority(byte[] majorityVoteListHash,
                                                                         List<BlindVote> list,
                                                                         int resultEvaluationHeight) {
        long ts = System.currentTimeMillis();

        BiPredicate<byte[], List<BlindVote>> predicate = (hash, variation) ->
                isListMatchingMajority(hash, variation, resultEvaluationHeight, false);

        List<BlindVote> result = PermutationUtil.findMatchingPermutation(majorityVoteListHash, list, predicate, 1000000);
        log.info("findPermutatedListMatchingMajority for {} items took {} ms.",
                list.size(), (System.currentTimeMillis() - ts));
        if (result.isEmpty()) {
            log.info("We did not find a variation of the blind vote list which matches the majority hash.");
            return Optional.empty();
        } else {
            log.info("We found a variation of the blind vote list which matches the majority hash. variation={}", result);
            return Optional.of(result);
        }
    }

    private static boolean isListMatchingMajority(byte[] majorityVoteListHash,
                                                  List<BlindVote> list,
                                                  int resultEvaluationHeight,
                                                  boolean doLog) {
        byte[] hashOfBlindVoteList = VoteRevealConsensus.getHashOfBlindVoteList(list, resultEvaluationHeight);
        if (doLog) {
            log.debug("majorityVoteListHash {}", Utilities.bytesAsHexString(majorityVoteListHash));
            log.debug("hashOfBlindVoteList {}", Utilities.bytesAsHexString(hashOfBlindVoteList));
            log.debug("List of blindVoteTxIds {}", list.stream().map(BlindVote::getTxId)
                    .collect(Collectors.joining(", ")));
        }
        return Arrays.equals(majorityVoteListHash, hashOfBlindVoteList);
    }

    private Set<EvaluatedProposal> getEvaluatedProposals(Set<DecryptedBallotsWithMerits> decryptedBallotsWithMeritsSet,
                                                         int chainHeight) {
        // We reorganize the data structure to have a map of proposals with a list of VoteWithStake objects
        Map<Proposal, List<VoteWithStake>> resultListByProposalMap = getVoteWithStakeListByProposalMap(decryptedBallotsWithMeritsSet,
                chainHeight);

        Set<EvaluatedProposal> evaluatedProposals = new HashSet<>();
        resultListByProposalMap.forEach((proposal, voteWithStakeList) -> {
            long requiredQuorum = daoStateService.getParamValueAsCoin(proposal.getQuorumParam(), chainHeight).value;
            long requiredVoteThreshold = getRequiredVoteThreshold(chainHeight, proposal);
            checkArgument(requiredVoteThreshold >= 5000,
                    "requiredVoteThreshold must be not be less then 50% otherwise we could have conflicting results.");

            // move to consensus class
            ProposalVoteResult proposalVoteResult = getResultPerProposal(voteWithStakeList, proposal, chainHeight);
            // Quorum is min. required BSQ stake to be considered valid
            long reachedQuorum = proposalVoteResult.getQuorum(chainHeight);
            log.debug("proposalTxId: {}, required requiredQuorum: {}, requiredVoteThreshold: {}",
                    proposal.getTxId(), requiredVoteThreshold / 100D, requiredQuorum);
            if (reachedQuorum >= requiredQuorum) {
                // We multiply by 10000 as we use a long for reachedThreshold and we want precision of 2 with
                // a % value. E.g. 50% is 5000.
                // Threshold is percentage of accepted to total stake
                long reachedThreshold = proposalVoteResult.getThreshold(chainHeight);

                log.debug("reached threshold: {} %, required threshold: {} %",
                        reachedThreshold / 100D,
                        requiredVoteThreshold / 100D);
                // We need to exceed requiredVoteThreshold e.g. 50% is not enough but 50.01%.
                // Otherwise we could have 50% vs 50%
                if (reachedThreshold > requiredVoteThreshold) {
                    evaluatedProposals.add(new EvaluatedProposal(true, proposalVoteResult));
                } else {
                    evaluatedProposals.add(new EvaluatedProposal(false, proposalVoteResult));
                    log.debug("Proposal did not reach the requiredVoteThreshold. reachedThreshold={} %, " +
                            "requiredVoteThreshold={} %", reachedThreshold / 100D, requiredVoteThreshold / 100D);
                }
            } else {
                evaluatedProposals.add(new EvaluatedProposal(false, proposalVoteResult));
                log.debug("Proposal did not reach the requiredQuorum. reachedQuorum={}, requiredQuorum={}",
                        reachedQuorum, requiredQuorum);
            }
        });

        // A proposal without any accept or reject vote gets no evaluated proposal. The result must not depend on
        // proposal lists kept for display (see dao/vote-result-validation.md in the specs).

        // Check if our issuance sum is not exceeding the limit
        long sumIssuance = getSumIssuance(evaluatedProposals, chainHeight);
        long limit = daoStateService.getParamValueAsCoin(Param.ISSUANCE_LIMIT, chainHeight).value;
        if (sumIssuance > limit) {
            Set<EvaluatedProposal> evaluatedProposals2 = new HashSet<>();
            evaluatedProposals.stream().filter(EvaluatedProposal::isAccepted)
                    .forEach(e -> evaluatedProposals2.add(new EvaluatedProposal(false, e.getProposalVoteResult())));
            String msg = "We have a total issuance amount of " + sumIssuance / 100 + " BSQ but our limit for a cycle is " + limit / 100 + " BSQ. " +
                    "We consider that cycle as invalid and have set all proposals as rejected.";
            log.warn(msg);

            checkNotNull(daoStateService.getCurrentCycle(), "daoStateService.getCurrentCycle() must not be null");
            voteResultExceptions.add(new VoteResultException(daoStateService.getCurrentCycle(), new VoteResultException.ConsensusException(msg)));
            return evaluatedProposals2;
        }

        return evaluatedProposals;
    }

    // We use long for calculation to avoid issues with rounding. So we multiply the % value as double (e.g. 0.5 = 50%)
    // by 100 to get the percentage value and again by 100 to get 2 decimal -> 5000 = 50.00%
    private long getRequiredVoteThreshold(int chainHeight, Proposal proposal) {
        double paramValueAsPercentDouble = daoStateService.getParamValueAsPercentDouble(proposal.getThresholdParam(), chainHeight);
        return MathUtils.roundDoubleToLong(paramValueAsPercentDouble * 10000);
    }

    @VisibleForTesting
    Map<Proposal, List<VoteWithStake>> getVoteWithStakeListByProposalMap(Set<DecryptedBallotsWithMerits> decryptedBallotsWithMeritsSet,
                                                                        int chainHeight) {
        // The merit stake belongs to the blind vote, not to the individual ballot, so it is the same value for every
        // ballot of that blind vote. From the activation of the cycle wide uniqueness rule it additionally depends on
        // the merit lists of the other blind votes, so it is derived for the whole cycle at once.
        Map<String, Long> meritStakeByBlindVoteTxId = getMeritStakeByBlindVoteTxId(decryptedBallotsWithMeritsSet,
                chainHeight);
        Map<Proposal, List<VoteWithStake>> voteWithStakeByProposalMap = new HashMap<>();
        decryptedBallotsWithMeritsSet.forEach(decryptedBallotsWithMerits -> {
            if (decryptedBallotsWithMerits.getBallotList().isEmpty()) {
                return;
            }
            long sumOfAllMerits = meritStakeByBlindVoteTxId.getOrDefault(decryptedBallotsWithMerits.getBlindVoteTxId(),
                    0L);
            decryptedBallotsWithMerits.getBallotList()
                    .forEach(ballot -> {
                        Proposal proposal = ballot.getProposal();
                        voteWithStakeByProposalMap.putIfAbsent(proposal, new ArrayList<>());
                        List<VoteWithStake> voteWithStakeList = voteWithStakeByProposalMap.get(proposal);
                        VoteWithStake voteWithStake = new VoteWithStake(ballot.getVote(), decryptedBallotsWithMerits.getStake(), sumOfAllMerits);
                        voteWithStakeList.add(voteWithStake);
                        log.debug("Add entry to voteWithStakeListByProposalMap: proposalTxId={}, voteWithStake={} ", proposal.getTxId(), voteWithStake);
                    });
        });
        return voteWithStakeByProposalMap;
    }

    private Map<String, Long> getMeritStakeByBlindVoteTxId(Set<DecryptedBallotsWithMerits> decryptedBallotsWithMeritsSet,
                                                           int chainHeight) {
        // Merit reaches the result only through ballots, so a blind vote which casts none is left out. That keeps the
        // merit derivation of the rules before the cycle wide uniqueness rule unchanged, and a duplicate hidden in a
        // blind vote without ballots could not add vote weight anyway.
        Map<String, MeritList> meritListByBlindVoteTxId = decryptedBallotsWithMeritsSet.stream()
                .filter(decryptedBallotsWithMerits -> !decryptedBallotsWithMerits.getBallotList().isEmpty())
                .collect(Collectors.toMap(DecryptedBallotsWithMerits::getBlindVoteTxId,
                        DecryptedBallotsWithMerits::getMeritList));
        return MeritConsensus.getMeritStakeByBlindVoteTxId(meritListByBlindVoteTxId, daoStateService, chainHeight);
    }


    private ProposalVoteResult getResultPerProposal(List<VoteWithStake> voteWithStakeList, Proposal proposal, int chainHeight) {
        int numAcceptedVotes = 0;
        int numRejectedVotes = 0;
        int numIgnoredVotes = 0;
        long stakeOfAcceptedVotes = 0;
        long stakeOfRejectedVotes = 0;

        for (VoteWithStake voteWithStake : voteWithStakeList) {
            long sumOfAllMerits = voteWithStake.getSumOfAllMerits();
            long stake = voteWithStake.getStake();
            long combinedStake = getCombinedStake(stake, sumOfAllMerits, chainHeight);
            log.debug("proposalTxId={}, stake={}, sumOfAllMerits={}, combinedStake={}",
                    proposal.getTxId(), stake, sumOfAllMerits, combinedStake);
            Vote vote = voteWithStake.getVote();
            if (vote != null) {
                if (vote.isAccepted()) {
                    stakeOfAcceptedVotes = addVoteStake(stakeOfAcceptedVotes, combinedStake, chainHeight);
                    numAcceptedVotes++;
                } else {
                    stakeOfRejectedVotes = addVoteStake(stakeOfRejectedVotes, combinedStake, chainHeight);
                    numRejectedVotes++;
                }
            } else {
                numIgnoredVotes++;
                log.debug("Voter ignored proposal");
            }
        }
        return new ProposalVoteResult(proposal, stakeOfAcceptedVotes, stakeOfRejectedVotes, numAcceptedVotes, numRejectedVotes, numIgnoredVotes);
    }

    @VisibleForTesting
    static long addBlindVoteListStake(long aggregatedStake, long stake, long chainHeight) {
        return DaoArithmetics.addLong(aggregatedStake, stake, chainHeight);
    }

    @VisibleForTesting
    static long getCombinedStake(long stake, long sumOfAllMerits, long chainHeight) {
        return DaoArithmetics.addLong(stake, sumOfAllMerits, chainHeight);
    }

    @VisibleForTesting
    static long addVoteStake(long currentStake, long combinedStake, long chainHeight) {
        return DaoArithmetics.addLong(currentStake, combinedStake, chainHeight);
    }

    @VisibleForTesting
    static long getSumIssuance(Set<EvaluatedProposal> evaluatedProposals, long chainHeight) {
        long sumIssuance = 0;
        for (EvaluatedProposal evaluatedProposal : evaluatedProposals) {
            if (evaluatedProposal.isAccepted() && evaluatedProposal.getProposal() instanceof IssuanceProposal issuanceProposal) {
                sumIssuance = DaoArithmetics.addLong(sumIssuance, issuanceProposal.getRequestedBsq().value, chainHeight);
            }
        }
        return sumIssuance;
    }

    private void applyAcceptedProposals(Set<EvaluatedProposal> acceptedEvaluatedProposals, int chainHeight) {
        applyIssuance(acceptedEvaluatedProposals, chainHeight);
        applyParamChange(acceptedEvaluatedProposals, chainHeight);
        applyBondedRole(acceptedEvaluatedProposals);
        applyConfiscateBond(acceptedEvaluatedProposals);
        applyRemoveAsset(acceptedEvaluatedProposals);
    }

    private void applyIssuance(Set<EvaluatedProposal> acceptedEvaluatedProposals, int chainHeight) {
        acceptedEvaluatedProposals.stream()
                .map(EvaluatedProposal::getProposal)
                .filter(proposal -> proposal instanceof IssuanceProposal)
                .forEach(proposal -> issuanceService.issueBsq((IssuanceProposal) proposal, chainHeight));
    }

    private void applyParamChange(Set<EvaluatedProposal> acceptedEvaluatedProposals, int chainHeight) {
        Map<String, List<EvaluatedProposal>> evaluatedProposalsByParam = new HashMap<>();
        acceptedEvaluatedProposals.forEach(evaluatedProposal -> {
            if (evaluatedProposal.getProposal() instanceof ChangeParamProposal) {
                ChangeParamProposal changeParamProposal = (ChangeParamProposal) evaluatedProposal.getProposal();
                ParamChange paramChange = getParamChange(changeParamProposal, chainHeight);
                if (paramChange != null) {
                    String paramName = paramChange.getParamName();
                    evaluatedProposalsByParam.putIfAbsent(paramName, new ArrayList<>());
                    evaluatedProposalsByParam.get(paramName).add(evaluatedProposal);
                }
            }
        });

        evaluatedProposalsByParam.forEach((key, list) -> {
            if (list.size() == 1) {
                applyAcceptedChangeParamProposal((ChangeParamProposal) list.get(0).getProposal(), chainHeight);
            } else if (list.size() > 1) {
                log.warn("There have been multiple winning param change proposals with the same item. " +
                        "This is a sign of a social consensus failure. " +
                        "We treat all requests as failed in such a case.");
            }
        });
    }

    private void applyAcceptedChangeParamProposal(ChangeParamProposal changeParamProposal, int chainHeight) {
        @SuppressWarnings("StringBufferReplaceableByString")
        StringBuilder sb = new StringBuilder();
        sb.append("\n################################################################################\n");
        sb.append("We changed a parameter. ProposalTxId=").append(changeParamProposal.getTxId())
                .append("\nParam: ").append(changeParamProposal.getParam().name())
                .append(" new value: ").append(changeParamProposal.getParamValue())
                .append("\n################################################################################\n");
        log.info(sb.toString());

        daoStateService.setNewParam(chainHeight, changeParamProposal.getParam(), changeParamProposal.getParamValue());
    }

    private ParamChange getParamChange(ChangeParamProposal changeParamProposal, int chainHeight) {
        return daoStateService.getStartHeightOfNextCycle(chainHeight)
                .map(heightOfNewCycle -> new ParamChange(changeParamProposal.getParam().name(),
                        changeParamProposal.getParamValue(),
                        heightOfNewCycle))
                .orElse(null);
    }

    private void applyBondedRole(Set<EvaluatedProposal> acceptedEvaluatedProposals) {
        acceptedEvaluatedProposals.forEach(evaluatedProposal -> {
            if (evaluatedProposal.getProposal() instanceof RoleProposal) {
                RoleProposal roleProposal = (RoleProposal) evaluatedProposal.getProposal();
                Role role = roleProposal.getRole();
                @SuppressWarnings("StringBufferReplaceableByString")
                StringBuilder sb = new StringBuilder();
                sb.append("\n################################################################################\n");
                sb.append("We added a bonded role. ProposalTxId=").append(roleProposal.getTxId())
                        .append("\nRole: ").append(role.getDisplayString())
                        .append("\n################################################################################\n");
                log.info(sb.toString());
            }
        });
    }

    private void applyConfiscateBond(Set<EvaluatedProposal> acceptedEvaluatedProposals) {
        acceptedEvaluatedProposals.forEach(evaluatedProposal -> {
            if (evaluatedProposal.getProposal() instanceof ConfiscateBondProposal) {
                ConfiscateBondProposal confiscateBondProposal = (ConfiscateBondProposal) evaluatedProposal.getProposal();
                daoStateService.confiscateBond(confiscateBondProposal.getLockupTxId());

                @SuppressWarnings("StringBufferReplaceableByString")
                StringBuilder sb = new StringBuilder();
                sb.append("\n################################################################################\n");
                sb.append("We confiscated a bond. ProposalTxId=").append(confiscateBondProposal.getTxId())
                        .append("\nLockupTxId: ").append(confiscateBondProposal.getLockupTxId())
                        .append("\n################################################################################\n");
                log.info(sb.toString());
            }
        });
    }

    private void applyRemoveAsset(Set<EvaluatedProposal> acceptedEvaluatedProposals) {
        acceptedEvaluatedProposals.forEach(evaluatedProposal -> {
            if (evaluatedProposal.getProposal() instanceof RemoveAssetProposal) {
                RemoveAssetProposal removeAssetProposal = (RemoveAssetProposal) evaluatedProposal.getProposal();
                String tickerSymbol = removeAssetProposal.getTickerSymbol();
                @SuppressWarnings("StringBufferReplaceableByString")
                StringBuilder sb = new StringBuilder();
                sb.append("\n################################################################################\n");
                sb.append("We removed an asset. ProposalTxId=").append(removeAssetProposal.getTxId())
                        .append("\nAsset: ").append(CurrencyUtil.getNameByCode(tickerSymbol))
                        .append("\n################################################################################\n");
                log.info(sb.toString());
            }
        });
    }

    private Set<EvaluatedProposal> getAcceptedEvaluatedProposals(Set<EvaluatedProposal> evaluatedProposals) {
        return evaluatedProposals.stream()
                .filter(EvaluatedProposal::isAccepted)
                .collect(Collectors.toSet());
    }

    private boolean isInVoteResultPhase(int chainHeight) {
        return periodService.getFirstBlockOfPhase(chainHeight, DaoPhase.Phase.RESULT) == chainHeight;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Inner classes
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Value
    public static class HashWithStake {
        private final byte[] hash;
        private final long stake;

        HashWithStake(byte[] hash, long stake) {
            this.hash = hash;
            this.stake = stake;
        }

        @Override
        public String toString() {
            return "HashWithStake{" +
                    "\n     hash=" + Utilities.bytesAsHexString(hash) +
                    ",\n     stake=" + stake +
                    "\n}";
        }
    }

    @Value
    @VisibleForTesting
    static class VoteWithStake {
        @Nullable
        private final Vote vote;
        private final long stake;
        private final long sumOfAllMerits;

        VoteWithStake(@Nullable Vote vote, long stake, long sumOfAllMerits) {
            this.vote = vote;
            this.stake = stake;
            this.sumOfAllMerits = sumOfAllMerits;
        }

        @Override
        public String toString() {
            return "VoteWithStake{" +
                    "\n     vote=" + vote +
                    ",\n     stake=" + stake +
                    ",\n     sumOfAllMerits=" + sumOfAllMerits +
                    "\n}";
        }
    }
}
