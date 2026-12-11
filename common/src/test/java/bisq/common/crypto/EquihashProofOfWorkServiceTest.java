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

package bisq.common.crypto;

import java.util.Arrays;
import java.util.Random;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// A proof of work comes from a peer. The check answers whether it is valid, for any content.
class EquihashProofOfWorkServiceTest {
    private static final String ITEM_ID = "itemId";
    private static final String OWNER_ID = "ownerId";
    private static final double DIFFICULTY = 2.0;
    private static final int SOLUTION_LENGTH = 72;

    private static final ProofOfWorkService SERVICE = ProofOfWorkService.forVersion(1).orElseThrow();
    private static ProofOfWork proofOfWork;

    @BeforeAll
    static void mint() throws Exception {
        proofOfWork = SERVICE.mint(ITEM_ID, OWNER_ID, DIFFICULTY).get();
    }

    @Test
    void aMintedProofOfWorkIsValid() {
        assertEquals(SOLUTION_LENGTH, proofOfWork.getSolution().length);
        assertTrue(isValid(proofOfWork.getSolution()));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, SOLUTION_LENGTH - 1, SOLUTION_LENGTH + 1, 2 * SOLUTION_LENGTH})
    void aSolutionOfAnotherLengthIsNotValid(int length) {
        byte[] solution = Arrays.copyOf(proofOfWork.getSolution(), length);

        assertFalse(isValid(solution));
    }

    @Test
    void aSolutionWithOneChangedBitIsNotValid() {
        for (int bit = 0; bit < SOLUTION_LENGTH * 8; bit++) {
            byte[] solution = proofOfWork.getSolution().clone();
            solution[bit / 8] ^= (byte) (1 << (bit % 8));

            assertFalse(isValid(solution), "bit " + bit);
        }
    }

    @Test
    void aSolutionOfRandomBytesIsNotValid() {
        Random random = new Random(1);
        for (int i = 0; i < 1000; i++) {
            byte[] solution = new byte[SOLUTION_LENGTH];
            random.nextBytes(solution);

            assertFalse(isValid(solution), "solution " + i);
        }
    }

    // The difficulty is the claim of the peer
    @ParameterizedTest
    @ValueSource(doubles = {Double.MAX_VALUE, Double.POSITIVE_INFINITY, Double.NaN})
    void aProofOfWorkWithAnExtremeDifficultyIsNotValid(double difficulty) {
        ProofOfWork claimed = new ProofOfWork(proofOfWork.getPayload(),
                proofOfWork.getCounter(),
                proofOfWork.getChallenge(),
                difficulty,
                proofOfWork.getDuration(),
                proofOfWork.getSolution(),
                proofOfWork.getVersion());

        assertFalse(SERVICE.verify(claimed, ITEM_ID, OWNER_ID, DIFFICULTY));
    }

    private static boolean isValid(byte[] solution) {
        ProofOfWork withSolution = new ProofOfWork(proofOfWork.getPayload(),
                proofOfWork.getCounter(),
                proofOfWork.getChallenge(),
                proofOfWork.getDifficulty(),
                proofOfWork.getDuration(),
                solution,
                proofOfWork.getVersion());
        return SERVICE.verify(withSolution, ITEM_ID, OWNER_ID, DIFFICULTY);
    }
}
