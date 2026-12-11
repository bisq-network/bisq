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

package bisq.core.dao;

import bisq.common.config.Config;

public final class DaoHardFork {
    private static final int ACTIVATE_HARD_FORK_3_HEIGHT_MAINNET = 963_350;
    private static final int ACTIVATE_HARD_FORK_3_HEIGHT_TESTNET = 3_000_000;
    private static final int ACTIVATE_HARD_FORK_3_HEIGHT_REGTEST = 1;

    private static final int DUPLICATE_VOTE_PROPOSAL_TX_ID_ACTIVATION_HEIGHT_MAINNET = 963_350;
    private static final int DUPLICATE_VOTE_PROPOSAL_TX_ID_ACTIVATION_HEIGHT_TESTNET = 3_000_000;
    private static final int DUPLICATE_VOTE_PROPOSAL_TX_ID_ACTIVATION_HEIGHT_REGTEST = 1;

    private static final int BLIND_VOTE_MERIT_DECRYPTABILITY_ACTIVATION_HEIGHT_MAINNET = 963_350;
    private static final int BLIND_VOTE_MERIT_DECRYPTABILITY_ACTIVATION_HEIGHT_TESTNET = 3_000_000;
    private static final int BLIND_VOTE_MERIT_DECRYPTABILITY_ACTIVATION_HEIGHT_REGTEST = 1;

    private static final int PROPOSAL_DATA_FIELD_VALIDATION_ACTIVATION_HEIGHT_MAINNET = 963_350;
    private static final int PROPOSAL_DATA_FIELD_VALIDATION_ACTIVATION_HEIGHT_TESTNET = 3_000_000;
    private static final int PROPOSAL_DATA_FIELD_VALIDATION_ACTIVATION_HEIGHT_REGTEST = 1;

    // Must not be below the hard fork 3 heights, as the rule relies on the invalidity of a lockup spend which is no
    // unlock tx. The mainnet height is expected about 2026-12-17. Every seed node and DAO data provider must run the
    // rule before it, see the release checklist.
    private static final int UNLOCK_INPUT_RULE_ACTIVATION_HEIGHT_MAINNET = 980_500;
    private static final int UNLOCK_INPUT_RULE_ACTIVATION_HEIGHT_TESTNET = 3_000_000;
    private static final int UNLOCK_INPUT_RULE_ACTIVATION_HEIGHT_REGTEST = 1;

    // Selected by the result evaluation height of a cycle, so a cycle is evaluated with the rule if its RESULT phase
    // starts at or after this height. Must not be below the hard fork 3 and merit decryptability heights, and must lie
    // after the last cycle evaluated before the release. With the current phase durations, any mainnet height from
    // 978_898 to 983_577 makes the cycle starting at 978_907 (blind vote 982_657, RESULT 983_577) the first one with
    // the rule. See the release checklist.
    private static final int BLIND_VOTE_PAYLOAD_COMMITMENT_ACTIVATION_HEIGHT_MAINNET = 980_500;
    private static final int BLIND_VOTE_PAYLOAD_COMMITMENT_ACTIVATION_HEIGHT_TESTNET = 3_000_000;
    private static final int BLIND_VOTE_PAYLOAD_COMMITMENT_ACTIVATION_HEIGHT_REGTEST = 1;

    public static boolean isHardFork3Activated(int blockHeight) {
        return blockHeight >= getHardFork3ActivationHeight();
    }

    public static int getHardFork3ActivationHeight() {
        return switch (Config.baseCurrencyNetwork()) {
            case BTC_MAINNET -> ACTIVATE_HARD_FORK_3_HEIGHT_MAINNET;
            case BTC_TESTNET -> ACTIVATE_HARD_FORK_3_HEIGHT_TESTNET;
            case BTC_REGTEST, BTC_DAO_TESTNET, BTC_DAO_BETANET, BTC_DAO_REGTEST ->
                    ACTIVATE_HARD_FORK_3_HEIGHT_REGTEST;
        };
    }

    public static boolean isDuplicateVoteProposalTxIdValidationActivated(int blockHeight) {
        return blockHeight >= getDuplicateVoteProposalTxIdValidationActivationHeight();
    }

    public static int getDuplicateVoteProposalTxIdValidationActivationHeight() {
        return switch (Config.baseCurrencyNetwork()) {
            case BTC_MAINNET -> DUPLICATE_VOTE_PROPOSAL_TX_ID_ACTIVATION_HEIGHT_MAINNET;
            case BTC_TESTNET -> DUPLICATE_VOTE_PROPOSAL_TX_ID_ACTIVATION_HEIGHT_TESTNET;
            case BTC_REGTEST, BTC_DAO_TESTNET, BTC_DAO_BETANET, BTC_DAO_REGTEST ->
                    DUPLICATE_VOTE_PROPOSAL_TX_ID_ACTIVATION_HEIGHT_REGTEST;
        };
    }

    public static boolean isBlindVoteMeritDecryptabilityActivated(int blockHeight) {
        return blockHeight >= getBlindVoteMeritDecryptabilityActivationHeight();
    }

    public static int getBlindVoteMeritDecryptabilityActivationHeight() {
        return switch (Config.baseCurrencyNetwork()) {
            case BTC_MAINNET -> BLIND_VOTE_MERIT_DECRYPTABILITY_ACTIVATION_HEIGHT_MAINNET;
            case BTC_TESTNET -> BLIND_VOTE_MERIT_DECRYPTABILITY_ACTIVATION_HEIGHT_TESTNET;
            case BTC_REGTEST, BTC_DAO_TESTNET, BTC_DAO_BETANET, BTC_DAO_REGTEST ->
                    BLIND_VOTE_MERIT_DECRYPTABILITY_ACTIVATION_HEIGHT_REGTEST;
        };
    }

    public static boolean isProposalDataFieldValidationActivated(int resultEvaluationHeight) {
        return resultEvaluationHeight >= getProposalDataFieldValidationActivationHeight();
    }

    public static int getProposalDataFieldValidationActivationHeight() {
        return switch (Config.baseCurrencyNetwork()) {
            case BTC_MAINNET -> PROPOSAL_DATA_FIELD_VALIDATION_ACTIVATION_HEIGHT_MAINNET;
            case BTC_TESTNET -> PROPOSAL_DATA_FIELD_VALIDATION_ACTIVATION_HEIGHT_TESTNET;
            case BTC_REGTEST, BTC_DAO_TESTNET, BTC_DAO_BETANET, BTC_DAO_REGTEST ->
                    PROPOSAL_DATA_FIELD_VALIDATION_ACTIVATION_HEIGHT_REGTEST;
        };
    }

    // A tx unlocks only the lockup output which its first input spends, and burns the BSQ of its other inputs. The
    // height is the one of the block of that tx.
    public static boolean isUnlockInputRuleActivated(int blockHeight) {
        return blockHeight >= getUnlockInputRuleActivationHeight();
    }

    public static int getUnlockInputRuleActivationHeight() {
        return switch (Config.baseCurrencyNetwork()) {
            case BTC_MAINNET -> UNLOCK_INPUT_RULE_ACTIVATION_HEIGHT_MAINNET;
            case BTC_TESTNET -> UNLOCK_INPUT_RULE_ACTIVATION_HEIGHT_TESTNET;
            case BTC_REGTEST, BTC_DAO_TESTNET, BTC_DAO_BETANET, BTC_DAO_REGTEST ->
                    UNLOCK_INPUT_RULE_ACTIVATION_HEIGHT_REGTEST;
        };
    }

    public static boolean isBlindVotePayloadCommitmentActivated(int resultEvaluationHeight) {
        return resultEvaluationHeight >= getBlindVotePayloadCommitmentActivationHeight();
    }

    public static int getBlindVotePayloadCommitmentActivationHeight() {
        return switch (Config.baseCurrencyNetwork()) {
            case BTC_MAINNET -> BLIND_VOTE_PAYLOAD_COMMITMENT_ACTIVATION_HEIGHT_MAINNET;
            case BTC_TESTNET -> BLIND_VOTE_PAYLOAD_COMMITMENT_ACTIVATION_HEIGHT_TESTNET;
            case BTC_REGTEST -> Integer.getInteger("bisq.regtest.blindVotePayloadCommitmentHeight",
                    BLIND_VOTE_PAYLOAD_COMMITMENT_ACTIVATION_HEIGHT_REGTEST);
            case BTC_DAO_TESTNET, BTC_DAO_BETANET, BTC_DAO_REGTEST ->
                    BLIND_VOTE_PAYLOAD_COMMITMENT_ACTIVATION_HEIGHT_REGTEST;
        };
    }

    private DaoHardFork() {
    }
}
