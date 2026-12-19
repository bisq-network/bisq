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

import bisq.core.api.exception.NotAvailableException;
import bisq.core.app.AppStartupState;
import bisq.core.btc.Balances;
import bisq.core.btc.wallet.BsqTransferService;
import bisq.core.btc.wallet.BsqWalletService;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.btc.wallet.WalletsManager;
import bisq.core.dao.DaoFacade;
import bisq.core.offer.OfferBookService;
import bisq.core.offer.OfferFilterService;
import bisq.core.offer.OfferUtil;
import bisq.core.offer.OpenOfferManager;
import bisq.core.offer.bisq_v1.CreateOfferService;
import bisq.core.offer.bsq_swap.OpenBsqSwapOfferService;
import bisq.core.provider.fee.FeeService;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.user.Preferences;
import bisq.core.user.User;
import bisq.core.util.coin.BsqFormatter;
import bisq.core.util.coin.CoinFormatter;

import bisq.common.crypto.KeyRing;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// The API creates no offer while the DAO state is not in sync, and says so with a status on which a client can try
// again, see docs/specifications/offer/create-offer-preconditions.md
class CoreOffersServiceDaoSyncTest {
    private final CreateOfferService createOfferService = mock(CreateOfferService.class);
    private final OpenOfferManager openOfferManager = mock(OpenOfferManager.class);
    private final OpenBsqSwapOfferService openBsqSwapOfferService = mock(OpenBsqSwapOfferService.class);
    private final OfferUtil offerUtil = mock(OfferUtil.class);
    private CoreOffersService coreOffersService;

    @BeforeEach
    void setUp() {
        AppStartupState appStartupState = mock(AppStartupState.class);
        when(appStartupState.isWalletAndNetworkReady()).thenReturn(true);
        WalletsManager walletsManager = mock(WalletsManager.class);
        when(walletsManager.areWalletsAvailable()).thenReturn(true);
        DaoFacade daoFacade = mock(DaoFacade.class);
        when(daoFacade.isDaoStateReadyAndInSync()).thenReturn(false);
        CoreWalletsService coreWalletsService = new CoreWalletsService(appStartupState,
                new CoreContext(),
                mock(Balances.class),
                walletsManager,
                mock(BsqWalletService.class),
                mock(BsqTransferService.class),
                mock(BsqFormatter.class),
                mock(BtcWalletService.class),
                mock(CoinFormatter.class),
                mock(FeeService.class),
                daoFacade,
                mock(Preferences.class));
        coreOffersService = new CoreOffersService(new CoreContext(),
                mock(KeyRing.class),
                coreWalletsService,
                createOfferService,
                mock(OfferBookService.class),
                mock(OfferFilterService.class),
                openOfferManager,
                openBsqSwapOfferService,
                offerUtil,
                mock(PriceFeedService.class),
                mock(User.class));
    }

    @Test
    void createOfferIsNotAvailable() {
        NotAvailableException exception = assertThrows(NotAvailableException.class,
                () -> coreOffersService.createAndPlaceOffer("EUR", "BUY", "0", true, 1, 1_000_000, 0, 15, "0",
                        "accountId", "BTC", offer -> { }, errorMessage -> { }));

        assertEquals("dao state is not ready or not in sync", exception.getMessage());
        verifyNoInteractions(createOfferService, openOfferManager, offerUtil);
    }

    @Test
    void createBsqSwapOfferIsNotAvailable() {
        NotAvailableException exception = assertThrows(NotAvailableException.class,
                () -> coreOffersService.createAndPlaceBsqSwapOffer("BUY", 1_000_000, 0, "0.00005",
                        offer -> { }, errorMessage -> { }));

        assertEquals("dao state is not ready or not in sync", exception.getMessage());
        verifyNoInteractions(openBsqSwapOfferService);
    }
}
