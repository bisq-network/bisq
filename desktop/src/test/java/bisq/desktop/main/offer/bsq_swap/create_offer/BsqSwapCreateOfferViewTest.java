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

import bisq.desktop.main.overlays.popups.Popup;
import bisq.desktop.main.presentation.DaoPresentationTestUtil;
import bisq.desktop.util.GUIUtil;

import bisq.core.offer.OpenOfferManager;
import bisq.core.offer.TradeKind;
import bisq.core.offer.bsq_swap.BsqSwapOfferModel;
import bisq.core.offer.bsq_swap.OpenBsqSwapOfferService;
import bisq.core.user.User;

import bisq.network.p2p.P2PService;

import javafx.beans.property.SimpleIntegerProperty;

import java.util.Optional;

import org.mockito.MockedConstruction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class BsqSwapCreateOfferViewTest {
    private final OpenBsqSwapOfferService openBsqSwapOfferService = mock(OpenBsqSwapOfferService.class);
    private BsqSwapCreateOfferView view;

    @BeforeEach
    void setUp() {
        GUIUtil.setDaoPresentation(DaoPresentationTestUtil.daoPresentation(false));
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.isBootstrapped()).thenReturn(true);
        when(p2PService.getNumConnectedPeers()).thenReturn(new SimpleIntegerProperty(1));
        OpenOfferManager openOfferManager = mock(OpenOfferManager.class);
        when(openOfferManager.getNewTradeStopReason(TradeKind.BSQ_SWAP)).thenReturn(Optional.of("stopped"));
        BsqSwapCreateOfferDataModel dataModel = new BsqSwapCreateOfferDataModel(mock(BsqSwapOfferModel.class),
                openBsqSwapOfferService, openOfferManager, mock(User.class), p2PService, null);
        view = new BsqSwapCreateOfferView(new BsqSwapCreateOfferViewModel(dataModel, null, null, null, null, null, null),
                null, null);
    }

    @AfterEach
    void tearDown() {
        GUIUtil.setDaoPresentation(null);
    }

    // A stop can begin while the view is open, and the view for an offer with another payment method leads to it
    @Test
    void bothStepsTellTheReasonOfAStop() {
        try (MockedConstruction<Popup> popups = mockConstruction(Popup.class,
                withSettings().defaultAnswer(RETURNS_SELF))) {
            view.onShowFeeInfoScreen();
            view.onAction();

            assertEquals(2, popups.constructed().size());
            for (Popup popup : popups.constructed()) {
                verify(popup).warning("stopped");
                verify(popup).show();
            }
            verifyNoInteractions(openBsqSwapOfferService);
        }
    }
}
