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

package bisq.core.dao;

import java.lang.reflect.Field;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class DaoHardForkTest {
    // Chain height of the bundled mainnet DAO state when the blind-vote payload commitment was added. The cycles up to
    // it were evaluated with the earlier rules and must keep their results.
    private static final int BUNDLED_MAINNET_DAO_STATE_HEIGHT = 976_481;

    @Test
    void blindVotePayloadCommitmentDoesNotActivateBeforeTheRulesItBuildsOn() throws ReflectiveOperationException {
        for (String network : List.of("MAINNET", "TESTNET", "REGTEST")) {
            int activationHeight = heightConstant("BLIND_VOTE_PAYLOAD_COMMITMENT_ACTIVATION_HEIGHT_" + network);
            assertTrue(heightConstant("ACTIVATE_HARD_FORK_3_HEIGHT_" + network) <= activationHeight, network);
            assertTrue(heightConstant("BLIND_VOTE_MERIT_DECRYPTABILITY_ACTIVATION_HEIGHT_" + network) <=
                    activationHeight, network);
        }
        // Only keeps the evaluated history unchanged. Whether the height leaves enough time for the release and the
        // filter is decided with the release checklist.
        assertTrue(heightConstant("BLIND_VOTE_PAYLOAD_COMMITMENT_ACTIVATION_HEIGHT_MAINNET") >
                BUNDLED_MAINNET_DAO_STATE_HEIGHT);
    }

    private static int heightConstant(String name) throws ReflectiveOperationException {
        Field field = DaoHardFork.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.getInt(null);
    }
}
