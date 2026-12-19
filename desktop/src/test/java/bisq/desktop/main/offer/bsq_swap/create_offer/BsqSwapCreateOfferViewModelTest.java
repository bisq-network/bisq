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
package bisq.desktop.main.offer.bsq_swap.create_offer;

import bisq.desktop.util.validation.BtcValidator;

import bisq.core.offer.Offer;
import bisq.core.offer.bsq_swap.BsqSwapOfferPayload;
import bisq.core.util.validation.InputValidator;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BsqSwapCreateOfferViewModelTest {

    // All attempts use the same offer, which still has the error of the former one
    @Test
    void eachAttemptToPlaceTheOfferTellsWhyItWasRefused() {
        Offer offer = new Offer(mock(BsqSwapOfferPayload.class));
        BsqSwapCreateOfferDataModel dataModel = mock(BsqSwapCreateOfferDataModel.class);
        dataModel.offer = offer;
        doAnswer(invocation -> {
            offer.setErrorMessage("refused");
            return null;
        }).when(dataModel).onPlaceOffer(any());
        BtcValidator btcValidator = mock(BtcValidator.class);
        when(btcValidator.validate(any())).thenReturn(new InputValidator.ValidationResult(false));
        BsqSwapCreateOfferViewModel model = new BsqSwapCreateOfferViewModel(dataModel, null, btcValidator, null, null,
                null, null);
        List<String> shownErrors = new ArrayList<>();
        model.errorMessage.addListener((observable, oldValue, newValue) -> {
            if (newValue != null) {
                shownErrors.add(newValue);
            }
        });

        model.onPlaceOffer();
        model.onPlaceOffer();

        assertEquals(List.of("refused", "refused"), shownErrors);
        assertFalse(model.cancelButtonDisabled.get());
    }
}
