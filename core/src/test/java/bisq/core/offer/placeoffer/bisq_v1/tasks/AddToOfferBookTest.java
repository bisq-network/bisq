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

package bisq.core.offer.placeoffer.bisq_v1.tasks;

import bisq.core.offer.Offer;
import bisq.core.offer.OfferBookService;
import bisq.core.offer.placeoffer.bisq_v1.PlaceOfferModel;

import bisq.common.handlers.ErrorMessageHandler;
import bisq.common.taskrunner.TaskRunner;

import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AddToOfferBookTest {
    private final PlaceOfferModel model = mock(PlaceOfferModel.class);
    private final OfferBookService offerBookService = mock(OfferBookService.class);
    private final Offer offer = mock(Offer.class);
    private final AtomicBoolean completed = new AtomicBoolean();
    private final AtomicBoolean failed = new AtomicBoolean();

    @BeforeEach
    void setUp() {
        when(model.getOffer()).thenReturn(offer);
        when(model.getOfferBookService()).thenReturn(offerBookService);
        doAnswer(invocation -> {
            invocation.getArgument(2, ErrorMessageHandler.class).handleErrorMessage("refused");
            return null;
        }).when(offerBookService).addOffer(eq(offer), any(), any());
    }

    // The maker fee is paid at this step, so a failure would cost the fee without an offer
    @Test
    void aStopWhichBeganAfterTheFeePaymentKeepsTheOfferUnpublished() {
        when(offerBookService.isPublicationStopped(offer)).thenReturn(true);

        runTask();

        assertTrue(completed.get());
        assertFalse(failed.get());
        verify(offerBookService, never()).addOffer(any(), any(), any());
        verify(model, never()).setOfferAddedToOfferBook(anyBoolean());
    }

    @Test
    void failsIfTheOfferBookRefusesTheOfferForAnotherReason() {
        runTask();

        assertFalse(completed.get());
        assertTrue(failed.get());
    }

    private void runTask() {
        TaskRunner<PlaceOfferModel> taskRunner = new TaskRunner<>(model,
                () -> completed.set(true),
                errorMessage -> failed.set(true));
        taskRunner.addTasks(AddToOfferBook.class);
        taskRunner.run();
    }
}
