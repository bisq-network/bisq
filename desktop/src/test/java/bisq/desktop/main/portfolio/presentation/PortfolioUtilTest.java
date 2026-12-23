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

package bisq.desktop.main.portfolio.presentation;

import bisq.desktop.Navigation;
import bisq.desktop.main.MainView;
import bisq.desktop.main.offer.SellOfferView;
import bisq.desktop.main.offer.bisq_v1.createoffer.CreateOfferView;
import bisq.desktop.main.offer.offerbook.BsqOfferBookView;
import bisq.desktop.main.overlays.popups.Popup;
import bisq.desktop.main.portfolio.PortfolioView;
import bisq.desktop.main.portfolio.duplicateoffer.DuplicateOfferView;
import bisq.desktop.main.presentation.DaoPresentationTestUtil;
import bisq.desktop.main.presentation.DaoPresentationTestUtil.TestDaoPresentation;
import bisq.desktop.util.GUIUtil;

import bisq.core.offer.OfferDirection;
import bisq.core.offer.OpenOfferManager;
import bisq.core.offer.TradeKind;
import bisq.core.offer.bisq_v1.OfferPayload;
import bisq.core.offer.bsq_swap.BsqSwapOfferPayload;

import java.util.Optional;

import org.mockito.MockedConstruction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class PortfolioUtilTest {
    private final Navigation navigation = mock(Navigation.class);
    private final OpenOfferManager openOfferManager = mock(OpenOfferManager.class);
    private final OfferPayload offerPayload = mock(OfferPayload.class);
    private final BsqSwapOfferPayload bsqSwapOfferPayload = mock(BsqSwapOfferPayload.class);

    @BeforeEach
    public void setup() {
        when(bsqSwapOfferPayload.getDirection()).thenReturn(OfferDirection.BUY);
    }

    @AfterEach
    public void tearDown() {
        GUIUtil.setDaoPresentation(null);
    }

    @Test
    public void duplicateOfferOpensTheScreenToCreateAnOffer() {
        GUIUtil.setDaoPresentation(DaoPresentationTestUtil.daoPresentation(true, false));

        PortfolioUtil.duplicateOffer(navigation, openOfferManager, offerPayload);
        PortfolioUtil.duplicateOffer(navigation, openOfferManager, bsqSwapOfferPayload);

        verify(navigation).navigateToWithData(offerPayload,
                MainView.class, PortfolioView.class, DuplicateOfferView.class);
        verify(navigation).navigateToWithData(bsqSwapOfferPayload,
                MainView.class, SellOfferView.class, BsqOfferBookView.class, CreateOfferView.class);
    }

    @Test
    public void duplicateOfferIsRefusedDuringAStopOfItsKindOfTrades() {
        GUIUtil.setDaoPresentation(DaoPresentationTestUtil.daoPresentation(true, false));
        when(openOfferManager.getNewTradeStopReason(TradeKind.BSQ_SWAP)).thenReturn(Optional.of("stopped"));

        try (MockedConstruction<Popup> popups = mockConstruction(Popup.class,
                withSettings().defaultAnswer(RETURNS_SELF))) {
            PortfolioUtil.duplicateOffer(navigation, openOfferManager, bsqSwapOfferPayload);

            assertEquals(1, popups.constructed().size());
            verify(popups.constructed().get(0)).warning("stopped");
            verifyNoInteractions(navigation);

            PortfolioUtil.duplicateOffer(navigation, openOfferManager, offerPayload);

            verify(navigation).navigateToWithData(offerPayload,
                    MainView.class, PortfolioView.class, DuplicateOfferView.class);
        }
    }

    @ParameterizedTest
    @CsvSource({
            // parseBlockChainComplete, inConflictWithSeedNode
            "false, false",
            "true, true"})
    public void duplicateOfferIsBlockedWhileDaoStateIsNotReadyAndInSync(boolean parseBlockChainComplete,
                                                                        boolean inConflictWithSeedNode) {
        TestDaoPresentation daoPresentation = DaoPresentationTestUtil.daoPresentation(parseBlockChainComplete,
                inConflictWithSeedNode);
        GUIUtil.setDaoPresentation(daoPresentation);

        PortfolioUtil.duplicateOffer(navigation, openOfferManager, offerPayload);
        assertEquals(1, daoPresentation.popups.size());
        daoPresentation.closePopups();

        PortfolioUtil.duplicateOffer(navigation, openOfferManager, bsqSwapOfferPayload);
        assertEquals(2, daoPresentation.popups.size());

        verifyNoInteractions(navigation);
    }
}
