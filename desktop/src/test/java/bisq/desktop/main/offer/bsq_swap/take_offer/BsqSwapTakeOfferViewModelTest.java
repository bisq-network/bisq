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
package bisq.desktop.main.offer.bsq_swap.take_offer;

import bisq.desktop.util.validation.BtcValidator;

import bisq.core.util.validation.InputValidator;

import bisq.common.handlers.ErrorMessageHandler;

import java.util.ArrayList;
import java.util.List;

import org.mockito.ArgumentCaptor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BsqSwapTakeOfferViewModelTest {
    private final BsqSwapTakeOfferDataModel dataModel = mock(BsqSwapTakeOfferDataModel.class);
    private final List<String> warnings = new ArrayList<>();
    private BsqSwapTakeOfferViewModel model;

    @BeforeEach
    void setUp() {
        when(dataModel.isMinAmountLessOrEqualAmount()).thenReturn(true);
        BtcValidator btcValidator = mock(BtcValidator.class);
        when(btcValidator.validate(any())).thenReturn(new InputValidator.ValidationResult(true));
        model = new BsqSwapTakeOfferViewModel(dataModel, null, btcValidator, null, null, null, null, null);
        model.isOfferAvailable.set(true);
    }

    // A pause of new trades ends when the user answers the security advisory
    @Test
    void userCanTryAgainAfterARefusalBeforeTheMakerIsAsked() {
        doAnswer(invocation -> {
            invocation.<ErrorMessageHandler>getArgument(1).handleErrorMessage("refused");
            return null;
        }).when(dataModel).onTakeOffer(any(), any(), any());

        takeOffer();

        assertEquals(List.of("refused"), warnings);
        assertFalse(model.isTakeOfferButtonDisabled.get());
        assertFalse(model.cancelButtonDisabled.get());
    }

    @Test
    void userCannotTakeTheOfferAgainWhileTheMakerIsAsked() {
        takeOffer();

        assertEquals(List.of(), warnings);
        assertTrue(model.isTakeOfferButtonDisabled.get());
        assertTrue(model.cancelButtonDisabled.get());
    }

    // The node asks the maker and gets the answer after the take has returned. It can refuse the take then, for
    // example if the offer was used in a trade meanwhile. No swap is started, so the screen must not stay with
    // buttons which the user cannot press.
    @Test
    void userCanTryAgainOrLeaveAfterARefusalWhenTheMakerHasAnswered() {
        ArgumentCaptor<ErrorMessageHandler> refusal = ArgumentCaptor.forClass(ErrorMessageHandler.class);
        List<String> errors = new ArrayList<>();

        model.onTakeOffer(() -> fail("the offer was taken"), warnings::add, errors::add);
        verify(dataModel).onTakeOffer(any(), any(), refusal.capture());
        assertTrue(model.isTakeOfferButtonDisabled.get());
        assertTrue(model.cancelButtonDisabled.get());

        refusal.getValue().handleErrorMessage("refused");

        assertEquals(List.of("refused"), errors);
        assertEquals(List.of(), warnings);
        assertFalse(model.isTakeOfferButtonDisabled.get());
        assertFalse(model.cancelButtonDisabled.get());
    }

    private void takeOffer() {
        model.onTakeOffer(() -> fail("the offer was taken"), warnings::add, errorMessage -> fail(errorMessage));
    }
}
