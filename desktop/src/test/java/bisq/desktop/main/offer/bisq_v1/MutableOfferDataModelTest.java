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
package bisq.desktop.main.offer.bisq_v1;

import bisq.desktop.main.overlays.popups.Popup;
import bisq.desktop.main.presentation.DaoPresentationTestUtil;
import bisq.desktop.util.GUIUtil;

import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.offer.OpenOfferManager;
import bisq.core.offer.TradeKind;
import bisq.core.payment.PaymentAccount;
import bisq.core.user.Preferences;
import bisq.core.user.User;

import bisq.network.p2p.P2PService;

import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleObjectProperty;

import java.util.Optional;
import java.util.Set;

import org.mockito.MockedConstruction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class MutableOfferDataModelTest {

    @AfterEach
    void tearDown() {
        GUIUtil.setDaoPresentation(null);
    }

    // The error of a refused offer tells the user to check the network connection, which does not help during a stop
    @Test
    void theLastStepTellsTheReasonOfAStop() {
        GUIUtil.setDaoPresentation(DaoPresentationTestUtil.daoPresentation(false));
        OpenOfferManager openOfferManager = mock(OpenOfferManager.class);
        MutableOfferDataModel model = createModel(openOfferManager);

        try (MockedConstruction<Popup> popups = mockConstruction(Popup.class,
                withSettings().defaultAnswer(RETURNS_SELF))) {
            assertTrue(model.canPlaceOffer());
            assertEquals(0, popups.constructed().size());

            when(openOfferManager.getNewTradeStopReason(TradeKind.OTHER)).thenReturn(Optional.of("stopped"));
            assertFalse(model.canPlaceOffer());

            assertEquals(1, popups.constructed().size());
            verify(popups.constructed().get(0)).warning("stopped");
            verify(popups.constructed().get(0)).show();
        }
    }

    private static MutableOfferDataModel createModel(OpenOfferManager openOfferManager) {
        BtcWalletService btcWalletService = mock(BtcWalletService.class);
        when(btcWalletService.getOrCreateAddressEntry(anyString(), any())).thenReturn(mock(AddressEntry.class));
        P2PService p2PService = mock(P2PService.class);
        when(p2PService.isBootstrapped()).thenReturn(true);
        when(p2PService.getNumConnectedPeers()).thenReturn(new SimpleIntegerProperty(1));
        User user = mock(User.class);
        when(user.hasAcceptedRefundAgents()).thenReturn(true);
        when(user.hasAcceptedMediators()).thenReturn(true);
        when(user.currentPaymentAccountProperty()).thenReturn(new SimpleObjectProperty<>(mock(PaymentAccount.class)));
        return new MutableOfferDataModel(null, openOfferManager, null, btcWalletService, mock(BsqWalletService.class),
                mock(Preferences.class), user, p2PService, null, null, null, null, null, null) {
            @Override
            protected Set<PaymentAccount> getUserPaymentAccounts() {
                return Set.of();
            }
        };
    }
}
