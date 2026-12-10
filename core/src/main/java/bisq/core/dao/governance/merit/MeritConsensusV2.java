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

import bisq.core.dao.state.DaoStateService;
import bisq.core.dao.state.model.blockchain.Tx;
import bisq.core.dao.state.model.governance.DaoArithmeticsV2;
import bisq.core.dao.state.model.governance.Issuance;
import bisq.core.dao.state.model.governance.IssuanceType;
import bisq.core.dao.state.model.governance.Merit;
import bisq.core.dao.state.model.governance.MeritList;

import bisq.common.util.Utilities;

import org.bitcoinj.core.ECKey;
import org.bitcoinj.core.Sha256Hash;

import com.google.common.annotations.VisibleForTesting;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import lombok.extern.slf4j.Slf4j;

import static com.google.common.base.Preconditions.checkArgument;

@Slf4j
public class MeritConsensusV2 {
    // Value with 144 blocks a day and 365 days would be 52560. We take a close round number instead.
    private static final int BLOCKS_PER_YEAR = 50_000;

    public static long getMeritStake(String blindVoteTxId,
                                     MeritList untrustedMeritList,
                                     DaoStateService daoStateService) {
        try {
            Optional<Tx> optionalBlindVoteTx = getBlindVoteTx(blindVoteTxId, daoStateService);
            if (optionalBlindVoteTx.isEmpty()) {
                return 0;
            }
            Tx blindVoteTx = optionalBlindVoteTx.get();
            int blindVoteTxHeight = blindVoteTx.getBlockHeight();

            Optional<Sha256Hash> optionalMeritSignatureMessage =
                    MeritConsensus.getMeritSignatureMessage(blindVoteTxId, blindVoteTx, daoStateService);
            if (optionalMeritSignatureMessage.isEmpty()) {
                return 0;
            }
            Sha256Hash meritSignatureMessage = optionalMeritSignatureMessage.get();
            Set<String> alreadyUsedIssuanceTxIds = new HashSet<>();
            long totalMeritAmount = 0;

            for (Merit untrustedMerit : untrustedMeritList.getList()) {
                Optional<Issuance> optionalIssuance = validateMeritClaim(untrustedMerit,
                        meritSignatureMessage,
                        daoStateService,
                        blindVoteTxHeight,
                        alreadyUsedIssuanceTxIds);
                if (optionalIssuance.isEmpty()) {
                    continue;
                }
                Issuance issuance = optionalIssuance.get();
                long weightedMeritAmount = getWeightedMeritAmount(issuance.getAmount(),
                        issuance.getChainHeight(),
                        blindVoteTxHeight,
                        BLOCKS_PER_YEAR);
                totalMeritAmount = Math.addExact(totalMeritAmount, weightedMeritAmount);
            }
            return totalMeritAmount;
        } catch (ArithmeticException e) {
            // Overflow in consensus merit arithmetic must fail the vote result instead of being treated as zero merit.
            throw e;
        } catch (RuntimeException e) {
            log.error("Error at getMeritStake. merit={}", untrustedMeritList, e);
            return 0;
        }
    }

    /**
     * Returns the blind vote tx if the DAO state holds it at a positive height. We need to take the chain height when
     * the blindVoteTx got published so we get the same merit for the vote even at later blocks (merit decreases with
     * each block).
     */
    static Optional<Tx> getBlindVoteTx(String blindVoteTxId, DaoStateService daoStateService) {
        Optional<Tx> blindVoteTx = daoStateService.getTx(blindVoteTxId).filter(tx -> tx.getBlockHeight() > 0);
        if (blindVoteTx.isEmpty()) {
            log.error("Error at getBlindVoteTx: blindVoteTx not found in daoStateService. blindVoteTxId={}", blindVoteTxId);
        }
        return blindVoteTx;
    }

    /**
     * Checks one untrusted merit claim and returns the DAO state issuance which backs it, or empty if the claim is not
     * valid. The claimed issuance is only used to look up and to compare against the DAO state issuance; every value
     * used afterwards, in particular the public key which verifies the signature, is taken from the DAO state. The
     * signature must sign the given message, which binds the claim to one blind vote.
     * <p>
     * The set of already used issuance txIds is updated for each accepted claim, so that a merit list cannot claim the
     * same issuance twice. Callers which have to detect duplicates over a wider scope than one merit list evaluate the
     * returned issuances further.
     */
    static Optional<Issuance> validateMeritClaim(Merit untrustedMerit,
                                                 Sha256Hash meritSignatureMessage,
                                                 DaoStateService daoStateService,
                                                 int blindVoteTxHeight,
                                                 Set<String> alreadyUsedIssuanceTxIds) {
        Issuance untrustedIssuance = untrustedMerit.getIssuance();
        String issuanceTxId = untrustedIssuance.getTxId();

        if (untrustedIssuance.getIssuanceType() != IssuanceType.COMPENSATION) {
            log.warn("Issuance type is not COMPENSATION. issuanceTxId={}, issuanceType={}",
                    issuanceTxId, untrustedIssuance.getIssuanceType());
            return Optional.empty();
        }
        Optional<Issuance> optionalIssuance = daoStateService.getIssuance(issuanceTxId, IssuanceType.COMPENSATION);
        if (optionalIssuance.isEmpty()) {
            log.warn("No DAO state compensation issuance found for merit. issuanceTxId={}", issuanceTxId);
            return Optional.empty();
        }
        Issuance issuance = optionalIssuance.get();
        if (!issuance.equals(untrustedIssuance)) {
            log.warn("DAO state compensation issuance is not the same as the one from the untrusted merit. " +
                    "DAO state compensation issuance={}, untrustedMerit={}", issuance, untrustedMerit);
            return Optional.empty();
        }

        int issuanceHeight = issuance.getChainHeight();
        if (issuanceHeight > blindVoteTxHeight) {
            log.warn("Future merit ignored. issuanceTxId={}, issuanceHeight={}, blindVoteTxHeight={}",
                    issuanceTxId, issuanceHeight, blindVoteTxHeight);
            return Optional.empty();
        }

        if (!isSignatureValid(untrustedMerit.getSignature(), issuance.getPubKey(), meritSignatureMessage)) {
            log.warn("Invalid signature in merit. merit={}", untrustedMerit);
            return Optional.empty();
        }

        boolean didNotContain = alreadyUsedIssuanceTxIds.add(issuanceTxId);
        if (!didNotContain) {
            log.warn("Issuance was already used. merit={}", untrustedMerit);
            return Optional.empty();
        }
        return Optional.of(issuance);
    }

    @VisibleForTesting
    private static boolean isSignatureValid(byte[] signatureFromMerit,
                                            String pubKeyAsHex,
                                            Sha256Hash meritSignatureMessage) {
        // The issuance key is the key of the first input of the compensation request tx, as recorded in the DAO state.
        if (pubKeyAsHex == null) {
            log.error("Error at isSignatureValid: pubKeyAsHex is null");
            return false;
        }

        boolean result = false;
        try {
            ECKey pubKey = ECKey.fromPublicOnly(Utilities.decodeFromHex(pubKeyAsHex));
            ECKey.ECDSASignature signature = ECKey.ECDSASignature.decodeFromDER(signatureFromMerit).toCanonicalised();
            result = pubKey.verify(meritSignatureMessage, signature);
        } catch (Throwable t) {
            log.error("Signature verification of issuance failed: " + t.toString());
        }
        if (!result) {
            log.error("Signature verification of issuance failed: meritSignatureMessage={}, pubKeyAsHex={}",
                    meritSignatureMessage, pubKeyAsHex);
        }
        return result;
    }

    /**
     * Applies the decay of the merit consensus rules to one validated issuance. Rule versions which only differ in
     * which claims they accept use this so that the weighting itself cannot drift between them.
     */
    static long getWeightedMeritAmount(Issuance issuance, int blindVoteTxHeight) {
        return getWeightedMeritAmount(issuance.getAmount(), issuance.getChainHeight(), blindVoteTxHeight, BLOCKS_PER_YEAR);
    }

    public static long getWeightedMeritAmount(long amount, int issuanceHeight, int blockHeight, int blocksPerYear) {
        try {
            if (issuanceHeight > blockHeight) {
                throw new IllegalArgumentException("issuanceHeight must not be larger than blockHeight. issuanceHeight=" + issuanceHeight + "; blockHeight=" + blockHeight);
            }
            if (blockHeight <= 0) {
                throw new IllegalArgumentException("blockHeight must be positive. blockHeight=" + blockHeight);
            }
            if (amount < 0) {
                throw new IllegalArgumentException("amount must not be negative. amount" + amount);
            }
            if (amount == 0) {
                return 0;
            }
            if (blocksPerYear <= 0) {
                throw new IllegalArgumentException("blocksPerYear must be positive. blocksPerYear=" + blocksPerYear);
            }
            if (issuanceHeight <= 0) {
                throw new IllegalArgumentException("issuanceHeight must be positive. issuanceHeight=" + issuanceHeight);
            }
            // We use a linear function to apply a factor for the issuance amount of 1 if the issuance was recent and 0
            // if the issuance was 2 years old or older.
            // To avoid rounding issues with double values we multiply initially with a large number and divide at the end
            // by that number again. As we multiply the amount in satoshis we get a reasonable good precision even the long
            // division is not using rounding. Sticking with long values makes that operation safer against consensus
            // failures causes by rounding differences with double.

            long maxAge = DaoArithmeticsV2.multiplyLong(2, blocksPerYear); // maxAge=100 000 (MeritConsensus.BLOCKS_PER_YEAR is 50_000)
            //noinspection ConstantValue
            checkArgument(maxAge > 0, "maxAge must be positive. maxAge=" + maxAge);
            long age = Math.min(maxAge, blockHeight - issuanceHeight);
            long inverseAge = maxAge - age;

            // We want a resolution of 1 block so we use the inverseAge and divide by maxAge afterwards to get the
            // weighted amount
            long weightedAmount = DaoArithmeticsV2.multiplyAndDivide(amount, inverseAge, maxAge);
            checkArgument(weightedAmount >= 0, "weightedAmount must not be negative. " +
                    "weightedAmount=" + weightedAmount);

            log.debug("getWeightedMeritAmount: age={}, inverseAge={}, weightedAmount={}, amount={}", age, inverseAge, weightedAmount, amount);
            return weightedAmount;
        } catch (ArithmeticException e) {
            log.error("ArithmeticException at getWeightedMeritAmount ", e);
            throw e;
        } catch (Exception e) {
            log.error("Exception at getWeightedMeritAmount ", e);
            return 0;
        }
    }

    public static long getCurrentlyAvailableMerit(MeritList meritList, int currentChainHeight) {
        // We need to take the chain height when the blindVoteTx got published so we get the same merit for the vote even at
        // later blocks (merit decreases with each block).
        // We add 1 block to currentChainHeight so that the displayed merit would match the merit in case we get the
        // blind vote tx into the next block.
        int height = currentChainHeight + 1;
        return meritList.getList().stream()
                .mapToLong(merit -> {
                    try {
                        Issuance issuance = merit.getIssuance();
                        checkArgument(issuance.getIssuanceType() == IssuanceType.COMPENSATION, "issuance must be of type COMPENSATION");
                        int issuanceHeight = issuance.getChainHeight();
                        checkArgument(issuanceHeight <= height,
                                "issuanceHeight must not be larger as currentChainHeight");
                        return getWeightedMeritAmount(issuance.getAmount(),
                                issuanceHeight,
                                height,
                                BLOCKS_PER_YEAR);
                    } catch (Throwable t) {
                        log.error("Error at getCurrentlyAvailableMerit: " + t.toString());
                        return 0;
                    }
                })
                .sum();
    }

}
