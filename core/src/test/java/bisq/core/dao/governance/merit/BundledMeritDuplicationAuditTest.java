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
import bisq.core.dao.state.model.blockchain.SpentInfo;
import bisq.core.dao.state.model.governance.Cycle;
import bisq.core.dao.state.model.governance.DaoPhase;
import bisq.core.dao.state.model.governance.Issuance;
import bisq.core.dao.state.model.governance.IssuanceType;
import bisq.core.dao.state.model.governance.Merit;

import bisq.common.util.Utilities;

import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.Sha256Hash;

import com.google.protobuf.CodedInputStream;

import com.google.common.collect.ImmutableList;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Audits the shipped mainnet DAO state for merit issuances which are claimed by more than one blind vote of the same
 * cycle, which is what {@link MeritConsensusV3} rejects from the hard fork 3 activation height on.
 * <p>
 * The audit establishes whether the weakness was ever exploited. Replay compatibility follows from selecting the rule
 * by the evaluation height of each cycle, not from this audit. It runs over the bundled resource rather than over a
 * synced node, so it covers history up to the height of that resource; the already evaluated cycles after that height
 * still have to be checked against a synced node before release, and new cycles have to be monitored until activation.
 * <p>
 * The claims are validated with the production rules, so the audit cannot disagree with the implementation about which
 * claim counts. Each claim is checked against the message of the rule of its cycle: the blind vote transaction id
 * before the blind-vote payload commitment activation, and from it the digest of the outpoint which the first input of
 * the blind vote transaction spends. The audit takes that outpoint from the spent info of the bundled state, which
 * records the outputs spent by BSQ inputs. The wallet always spends BSQ with the first input, so a blind vote whose
 * first input spends no BSQ output was built by other software; the audit reports it and compares its claims only
 * without validation.
 * <p>
 * Two relaxations make the result an upper bound on the real set of counted claims, which is what an audit for the
 * absence of duplicates needs:
 * <ul>
 *     <li>the blind vote height is taken from the vote reveal transaction which spent the blind vote stake output,
 *     which lies in the same cycle but slightly later, so the rule that an issuance must not be younger than the
 *     blind vote is applied slightly permissively;</li>
 *     <li>merit consensus V2 applies only from its activation height, so claims of earlier cycles were not validated
 *     at all when their result was derived. Validating them here can only remove claims from the comparison, so the
 *     audit additionally reports the duplicates found without any validation.</li>
 * </ul>
 */
class BundledMeritDuplicationAuditTest {
    private static final String DAO_STATE_RESOURCE = "/DaoStateStore_BTC_MAINNET";

    @Test
    void bundledDaoStateHasNoIssuanceClaimedBySeveralBlindVotesOfOneCycle()
            throws IOException, ReflectiveOperationException {
        protobuf.DaoState daoState = readBundledDaoState();
        MeritAudit audit = audit(daoState, mainnetPayloadCommitmentActivationHeight());

        Map<String, protobuf.Issuance> issuanceByTxId = daoState.getIssuanceMapMap();
        System.out.println("Merit duplication audit of the bundled mainnet DAO state"
                + "\n  chainHeight=" + daoState.getChainHeight()
                + "\n  cycles=" + daoState.getCyclesCount()
                + "\n  compensation issuances=" + issuanceByTxId.values().stream()
                .filter(issuance -> IssuanceType.COMPENSATION.name().equals(issuance.getIssuanceType())).count()
                + "\n  decrypted blind votes=" + daoState.getDecryptedBallotsWithMeritsListCount()
                + "\n  cycles with votes=" + audit.cyclesWithVotes()
                + "\n  blind votes without a resolvable vote reveal=" + audit.unresolvedBlindVoteTxIds().size()
                + "\n  blind votes whose claims sign their first input=" + audit.blindVotesSigningTheirFirstInput()
                + "\n  of these, without a first input which spends BSQ=" +
                audit.blindVoteTxIdsWithoutBsqFirstInput().size()
                + "\n  merit claims=" + audit.meritClaims()
                + "\n  merit claims passing the V2 validation=" + audit.validatedMeritClaims()
                + "\n  most blind votes in one cycle=" + audit.mostBlindVotesInOneCycle()
                + "\n  issuances claimed in several cycles=" + audit.issuancesClaimedInSeveralCycles()
                + "\n  issuances claimed by several blind votes of one cycle, validated=" + audit.duplicates().size()
                + "\n  issuances claimed by several blind votes of one cycle, unvalidated=" +
                audit.unvalidatedDuplicates().size()
                + (audit.unvalidatedDuplicates().isEmpty() ? "" :
                "\n  " + String.join("\n  ", audit.unvalidatedDuplicates()))
                + (audit.blindVoteTxIdsWithoutBsqFirstInput().isEmpty() ? "" :
                "\n  first input without BSQ: " + audit.blindVoteTxIdsWithoutBsqFirstInput()));

        // A grouping which put every blind vote into its own group would report no duplicates whatever the data
        // contains. These two numbers show that the grouping aggregates, and that issuances really are claimed again
        // in later cycles, which is legitimate and is exactly what the per cycle grouping has to tolerate.
        assertTrue(audit.mostBlindVotesInOneCycle() > 1,
                "the cycle grouping does not aggregate, so it cannot show the absence of duplicates");
        assertTrue(audit.issuancesClaimedInSeveralCycles() > 0,
                "no issuance is claimed again in a later cycle, so the data cannot show that the grouping " +
                        "distinguishes cycles");

        assertTrue(daoState.getDecryptedBallotsWithMeritsListCount() > 0, "no decrypted blind votes in the resource");
        assertTrue(audit.unresolvedBlindVoteTxIds().isEmpty(),
                "blind votes whose cycle could not be resolved: " + audit.unresolvedBlindVoteTxIds());
        assertEquals(List.of(), audit.duplicates(),
                "an issuance is claimed by several blind votes of one cycle, so activating the cycle wide uniqueness " +
                        "rule would change an already derived vote result");
        assertEquals(List.of(), audit.unvalidatedDuplicates(),
                "an issuance is claimed by several blind votes of one cycle even without validating the claims");
        assertFalse(audit.validatedMeritClaims() == 0, "no merit claim passed the validation, the audit proves nothing");
    }

    // A state with one cycle evaluated before and one from the activation of the payload commitment. Each claim
    // validates only with the message of the rule of its cycle, and two claims of one issuance in the activated cycle
    // are found among the validated claims. The vote reveals of the activated cycle precede the activation height,
    // because the rule follows the result evaluation height of the cycle.
    @Test
    void theAuditValidatesEachClaimWithTheMessageOfTheRuleOfItsCycle() {
        int activationHeight = 1_000;
        Cycle earlierCycle = cycleStartingAt(880);
        Cycle activatedCycle = cycleStartingAt(950);
        assertTrue(earlierCycle.getFirstBlockOfPhase(DaoPhase.Phase.RESULT) < activationHeight);
        assertTrue(activatedCycle.getFirstBlockOfPhase(DaoPhase.Phase.RESULT) >= activationHeight);
        assertTrue(activatedCycle.getLastBlockOfPhase(DaoPhase.Phase.VOTE_REVEAL) < activationHeight);
        ECKey key = new ECKey();
        Issuance issuance = new Issuance(txId('1'), 500, 100_000, Utilities.encodeToHex(key.getPubKey()),
                IssuanceType.COMPENSATION);
        int revealHeightOfEarlierCycle = earlierCycle.getFirstBlockOfPhase(DaoPhase.Phase.VOTE_REVEAL);
        int revealHeightOfActivatedCycle = activatedCycle.getFirstBlockOfPhase(DaoPhase.Phase.VOTE_REVEAL);
        int blindVoteHeightOfActivatedCycle = activatedCycle.getFirstBlockOfPhase(DaoPhase.Phase.BLIND_VOTE);

        protobuf.DaoState.Builder daoState = protobuf.DaoState.newBuilder()
                .setChainHeight(activatedCycle.getLastBlockOfPhase(DaoPhase.Phase.RESULT))
                .addCycles(earlierCycle.toProtoMessage())
                .addCycles(activatedCycle.toProtoMessage())
                .putIssuanceMap(issuance.getTxId(), issuance.toProtoMessage());
        // Before the activation the claim signs the blind vote transaction id
        String earlierBlindVoteTxId = txId('a');
        addBlindVote(daoState, earlierBlindVoteTxId, revealHeightOfEarlierCycle,
                new Merit(issuance, key.sign(Sha256Hash.wrap(earlierBlindVoteTxId)).encodeToDER()));
        // From the activation the claims sign the outpoint which the first input spends
        String firstBlindVoteTxId = txId('b');
        String secondBlindVoteTxId = txId('c');
        addBlindVote(daoState, firstBlindVoteTxId, revealHeightOfActivatedCycle,
                new Merit(issuance, key.sign(MeritConsensus.getFirstInputMeritSignatureMessage(txId('2'), 1))
                        .encodeToDER()));
        addInput(daoState, firstBlindVoteTxId, 0, txId('2') + ":1", blindVoteHeightOfActivatedCycle);
        addInput(daoState, firstBlindVoteTxId, 1, txId('6') + ":3", blindVoteHeightOfActivatedCycle);
        addBlindVote(daoState, secondBlindVoteTxId, revealHeightOfActivatedCycle,
                new Merit(issuance, key.sign(MeritConsensus.getFirstInputMeritSignatureMessage(txId('3'), 0))
                        .encodeToDER()));
        addInput(daoState, secondBlindVoteTxId, 0, txId('3') + ":0", blindVoteHeightOfActivatedCycle);
        // A claim of an activated cycle which signs the transaction id does not count
        String txIdSigningBlindVoteTxId = txId('d');
        addBlindVote(daoState, txIdSigningBlindVoteTxId, revealHeightOfActivatedCycle,
                new Merit(issuance, key.sign(Sha256Hash.wrap(txIdSigningBlindVoteTxId)).encodeToDER()));
        addInput(daoState, txIdSigningBlindVoteTxId, 0, txId('4') + ":2", blindVoteHeightOfActivatedCycle);
        // The first input of this blind vote spends no BSQ output, so the spent info records only its second input
        String withoutBsqFirstInputBlindVoteTxId = txId('e');
        addBlindVote(daoState, withoutBsqFirstInputBlindVoteTxId, revealHeightOfActivatedCycle,
                new Merit(issuance, key.sign(MeritConsensus.getFirstInputMeritSignatureMessage(txId('7'), 1))
                        .encodeToDER()));
        addInput(daoState, withoutBsqFirstInputBlindVoteTxId, 1, txId('7') + ":1", blindVoteHeightOfActivatedCycle);

        MeritAudit audit = audit(daoState.build(), activationHeight);

        assertEquals(5, audit.meritClaims());
        assertEquals(3, audit.validatedMeritClaims());
        assertEquals(4, audit.blindVotesSigningTheirFirstInput());
        assertEquals(List.of(withoutBsqFirstInputBlindVoteTxId), audit.blindVoteTxIdsWithoutBsqFirstInput());
        assertEquals(List.of(), audit.unresolvedBlindVoteTxIds());
        assertEquals(List.of(duplicate(1, issuance, firstBlindVoteTxId, secondBlindVoteTxId)), audit.duplicates());
        assertEquals(List.of(duplicate(1, issuance, firstBlindVoteTxId, secondBlindVoteTxId,
                        txIdSigningBlindVoteTxId, withoutBsqFirstInputBlindVoteTxId)),
                audit.unvalidatedDuplicates());
    }

    record MeritAudit(List<String> duplicates,
                      List<String> unvalidatedDuplicates,
                      List<String> unresolvedBlindVoteTxIds,
                      List<String> blindVoteTxIdsWithoutBsqFirstInput,
                      int blindVotesSigningTheirFirstInput,
                      int meritClaims,
                      int validatedMeritClaims,
                      int cyclesWithVotes,
                      int mostBlindVotesInOneCycle,
                      long issuancesClaimedInSeveralCycles) {
    }

    static MeritAudit audit(protobuf.DaoState daoState, int payloadCommitmentActivationHeight) {
        Map<String, protobuf.Issuance> issuanceByTxId = daoState.getIssuanceMapMap();
        List<Cycle> cycles = daoState.getCyclesList().stream().map(Cycle::fromProto).toList();
        DaoStateService daoStateService = daoStateServiceOf(issuanceByTxId);

        // Cycle of a blind vote, resolved through the vote reveal transaction which spent its stake output. The stake
        // output of a blind vote transaction is always its first output. The spent info also records the outpoint
        // which the first input of a transaction spends, if that input spends BSQ.
        Map<String, Long> voteRevealHeightByBlindVoteTxId = new HashMap<>();
        Map<String, String> outpointOfFirstInputByTxId = new HashMap<>();
        daoState.getSpentInfoMapMap().forEach((txOutputKey, spentInfo) -> {
            int separator = txOutputKey.lastIndexOf(':');
            if (separator > 0 && "0".equals(txOutputKey.substring(separator + 1))) {
                voteRevealHeightByBlindVoteTxId.put(txOutputKey.substring(0, separator), spentInfo.getBlockHeight());
            }
            if (spentInfo.getInputIndex() == 0) {
                outpointOfFirstInputByTxId.put(spentInfo.getTxId(), txOutputKey);
            }
        });

        Map<Integer, Map<String, Set<String>>> blindVoteTxIdsByIssuanceTxIdByCycle = new TreeMap<>();
        Map<Integer, Map<String, Set<String>>> unvalidatedBlindVoteTxIdsByIssuanceTxIdByCycle = new TreeMap<>();
        List<String> unresolvedBlindVoteTxIds = new ArrayList<>();
        List<String> blindVoteTxIdsWithoutBsqFirstInput = new ArrayList<>();
        int blindVotesSigningTheirFirstInput = 0;
        int meritClaims = 0;
        int validatedMeritClaims = 0;

        for (protobuf.DecryptedBallotsWithMerits decryptedBallotsWithMerits :
                daoState.getDecryptedBallotsWithMeritsListList()) {
            String blindVoteTxId = decryptedBallotsWithMerits.getBlindVoteTxId();
            Long voteRevealHeight = voteRevealHeightByBlindVoteTxId.get(blindVoteTxId);
            if (voteRevealHeight == null) {
                unresolvedBlindVoteTxIds.add(blindVoteTxId);
                continue;
            }
            int cycleIndex = cycleIndexOf(cycles, voteRevealHeight);
            int resultEvaluationHeight = cycles.get(cycleIndex).getFirstBlockOfPhase(DaoPhase.Phase.RESULT);
            Optional<Sha256Hash> meritSignatureMessage;
            if (resultEvaluationHeight >= payloadCommitmentActivationHeight) {
                blindVotesSigningTheirFirstInput++;
                String outpoint = outpointOfFirstInputByTxId.get(blindVoteTxId);
                if (outpoint == null) {
                    blindVoteTxIdsWithoutBsqFirstInput.add(blindVoteTxId);
                    meritSignatureMessage = Optional.empty();
                } else {
                    int separator = outpoint.lastIndexOf(':');
                    meritSignatureMessage = Optional.of(MeritConsensus.getFirstInputMeritSignatureMessage(
                            outpoint.substring(0, separator), Long.parseLong(outpoint.substring(separator + 1))));
                }
            } else {
                meritSignatureMessage = Optional.of(Sha256Hash.wrap(blindVoteTxId));
            }
            Map<String, Set<String>> blindVoteTxIdsByIssuanceTxId = blindVoteTxIdsByIssuanceTxIdByCycle
                    .computeIfAbsent(cycleIndex, index -> new LinkedHashMap<>());
            Map<String, Set<String>> unvalidatedBlindVoteTxIdsByIssuanceTxId = unvalidatedBlindVoteTxIdsByIssuanceTxIdByCycle
                    .computeIfAbsent(cycleIndex, index -> new LinkedHashMap<>());

            Set<String> alreadyUsedIssuanceTxIds = new HashSet<>();
            for (protobuf.Merit meritProto : decryptedBallotsWithMerits.getMeritList().getMeritList()) {
                Merit merit = Merit.fromProto(meritProto);
                meritClaims++;
                unvalidatedBlindVoteTxIdsByIssuanceTxId
                        .computeIfAbsent(merit.getIssuanceTxId(), issuanceTxId -> new HashSet<>())
                        .add(blindVoteTxId);
                if (meritSignatureMessage.isEmpty()) {
                    continue;
                }

                Optional<Issuance> validated = MeritConsensusV2.validateMeritClaim(merit,
                        meritSignatureMessage.get(),
                        daoStateService,
                        Math.toIntExact(voteRevealHeight),
                        alreadyUsedIssuanceTxIds);
                if (validated.isPresent()) {
                    validatedMeritClaims++;
                    blindVoteTxIdsByIssuanceTxId
                            .computeIfAbsent(validated.get().getTxId(), issuanceTxId -> new HashSet<>())
                            .add(blindVoteTxId);
                }
            }
        }

        int mostBlindVotesInOneCycle = blindVoteTxIdsByIssuanceTxIdByCycle.values().stream()
                .mapToInt(blindVoteTxIdsByIssuanceTxId -> blindVoteTxIdsByIssuanceTxId.values().stream()
                        .flatMap(Set::stream)
                        .collect(Collectors.toSet())
                        .size())
                .max()
                .orElse(0);
        Map<String, Integer> cycleCountByIssuanceTxId = new HashMap<>();
        blindVoteTxIdsByIssuanceTxIdByCycle.values().forEach(blindVoteTxIdsByIssuanceTxId ->
                blindVoteTxIdsByIssuanceTxId.keySet().forEach(issuanceTxId ->
                        cycleCountByIssuanceTxId.merge(issuanceTxId, 1, Integer::sum)));
        long issuancesClaimedInSeveralCycles = cycleCountByIssuanceTxId.values().stream()
                .filter(cycleCount -> cycleCount > 1)
                .count();

        return new MeritAudit(duplicates(blindVoteTxIdsByIssuanceTxIdByCycle),
                duplicates(unvalidatedBlindVoteTxIdsByIssuanceTxIdByCycle),
                unresolvedBlindVoteTxIds,
                blindVoteTxIdsWithoutBsqFirstInput,
                blindVotesSigningTheirFirstInput,
                meritClaims,
                validatedMeritClaims,
                blindVoteTxIdsByIssuanceTxIdByCycle.size(),
                mostBlindVotesInOneCycle,
                issuancesClaimedInSeveralCycles);
    }

    private static List<String> duplicates(Map<Integer, Map<String, Set<String>>> blindVoteTxIdsByIssuanceTxIdByCycle) {
        List<String> duplicates = new ArrayList<>();
        blindVoteTxIdsByIssuanceTxIdByCycle.forEach((cycleIndex, blindVoteTxIdsByIssuanceTxId) ->
                blindVoteTxIdsByIssuanceTxId.forEach((issuanceTxId, blindVoteTxIds) -> {
                    if (blindVoteTxIds.size() > 1) {
                        duplicates.add(duplicate(cycleIndex, issuanceTxId, blindVoteTxIds));
                    }
                }));
        return duplicates;
    }

    private static String duplicate(int cycleIndex, String issuanceTxId, Set<String> blindVoteTxIds) {
        return "cycleIndex=" + cycleIndex + ", issuanceTxId=" + issuanceTxId + ", blindVoteTxIds=" +
                blindVoteTxIds.stream().sorted().toList();
    }

    private static String duplicate(int cycleIndex, Issuance issuance, String... blindVoteTxIds) {
        return duplicate(cycleIndex, issuance.getTxId(), new HashSet<>(Arrays.asList(blindVoteTxIds)));
    }

    private static int cycleIndexOf(List<Cycle> cycles, long height) {
        for (int i = cycles.size() - 1; i >= 0; i--) {
            if (height >= cycles.get(i).getHeightOfFirstBlock()) {
                return i;
            }
        }
        return -1;
    }

    private static DaoStateService daoStateServiceOf(Map<String, protobuf.Issuance> issuanceByTxId) {
        Map<String, Issuance> compensationIssuanceByTxId = new HashMap<>();
        issuanceByTxId.forEach((txId, issuanceProto) -> {
            Issuance issuance = Issuance.fromProto(issuanceProto);
            if (issuance.getIssuanceType() == IssuanceType.COMPENSATION) {
                compensationIssuanceByTxId.put(txId, issuance);
            }
        });

        DaoStateService daoStateService = mock(DaoStateService.class);
        when(daoStateService.getIssuance(anyString(), any())).thenAnswer(invocation -> {
            if (invocation.getArgument(1) != IssuanceType.COMPENSATION) {
                return Optional.empty();
            }
            return Optional.ofNullable(compensationIssuanceByTxId.get((String) invocation.getArgument(0)));
        });
        return daoStateService;
    }

    private static Cycle cycleStartingAt(int heightOfFirstBlock) {
        ImmutableList<DaoPhase> phases = Arrays.stream(DaoPhase.Phase.values())
                .filter(phase -> phase != DaoPhase.Phase.UNDEFINED)
                .map(phase -> new DaoPhase(phase, 10))
                .collect(ImmutableList.toImmutableList());
        return new Cycle(heightOfFirstBlock, phases);
    }

    // A blind vote with one merit claim, whose stake output a vote reveal at the given height spent
    private static void addBlindVote(protobuf.DaoState.Builder daoState,
                                     String blindVoteTxId,
                                     int voteRevealHeight,
                                     Merit merit) {
        daoState.addDecryptedBallotsWithMeritsList(protobuf.DecryptedBallotsWithMerits.newBuilder()
                .setBlindVoteTxId(blindVoteTxId)
                .setMeritList(protobuf.MeritList.newBuilder().addMerit(merit.toProtoMessage())));
        String voteRevealTxId = "f" + blindVoteTxId.substring(1);
        daoState.putSpentInfoMap(blindVoteTxId + ":0",
                new SpentInfo(voteRevealHeight, voteRevealTxId, 0).toProtoMessage());
    }

    // An input of the blind vote transaction which spends a BSQ output
    private static void addInput(protobuf.DaoState.Builder daoState,
                                 String blindVoteTxId,
                                 int inputIndex,
                                 String spentOutputKey,
                                 int blindVoteHeight) {
        daoState.putSpentInfoMap(spentOutputKey,
                new SpentInfo(blindVoteHeight, blindVoteTxId, inputIndex).toProtoMessage());
    }

    private static String txId(char hexDigit) {
        return String.valueOf(hexDigit).repeat(64);
    }

    // The resource holds mainnet data, so the audit reads the mainnet height and not the network which an earlier test
    // of the same JVM may have left in Config.
    private static int mainnetPayloadCommitmentActivationHeight() throws ReflectiveOperationException {
        Field field = DaoHardFork.class.getDeclaredField("BLIND_VOTE_PAYLOAD_COMMITMENT_ACTIVATION_HEIGHT_MAINNET");
        field.setAccessible(true);
        return field.getInt(null);
    }

    private static protobuf.DaoState readBundledDaoState() throws IOException {
        try (InputStream inputStream = BundledMeritDuplicationAuditTest.class.getResourceAsStream(DAO_STATE_RESOURCE)) {
            assertTrue(inputStream != null, "resource not found: " + DAO_STATE_RESOURCE);
            // The store is written with writeDelimitedTo and exceeds the default size limit for stream input.
            CodedInputStream codedInputStream = CodedInputStream.newInstance(inputStream);
            codedInputStream.setSizeLimit(Integer.MAX_VALUE);
            int size = codedInputStream.readRawVarint32();
            int oldLimit = codedInputStream.pushLimit(size);
            protobuf.PersistableEnvelope envelope = protobuf.PersistableEnvelope.parser()
                    .parseFrom(codedInputStream);
            codedInputStream.popLimit(oldLimit);
            return envelope.getDaoStateStore().getDaoState();
        }
    }
}
