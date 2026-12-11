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

package bisq.core.api;

import bisq.core.offer.bisq_v1.OfferPayload;
import bisq.core.provider.mempool.FeeValidationStatus;
import bisq.core.provider.mempool.MempoolService;
import bisq.core.provider.mempool.TxValidator;

import java.util.function.Consumer;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// The check of the maker fee transaction for the tests of an API take
final class MakerFeeTxCheck {
    private MakerFeeTxCheck() {
    }

    // The check answers before it returns. The real one answers later, on the user thread.
    static MempoolService answering(FeeValidationStatus status) {
        MempoolService mempoolService = mock(MempoolService.class);
        doAnswer(invocation -> {
            invocation.<Consumer<TxValidator>>getArgument(1).accept(result(status));
            return null;
        }).when(mempoolService).validateOfferMakerTx(any(OfferPayload.class), any());
        return mempoolService;
    }

    // For a test in which the take is not refused after the check has answered
    static void failOnException(Throwable exception) {
        throw new AssertionError("The take was refused after the check of the maker fee transaction", exception);
    }

    static TxValidator result(FeeValidationStatus status) {
        TxValidator txValidator = mock(TxValidator.class);
        when(txValidator.getStatus()).thenReturn(status);
        return txValidator;
    }
}
