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

import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.offer.OfferUtil;

import org.bitcoinj.core.Address;
import org.bitcoinj.core.Coin;
import org.bitcoinj.core.TransactionOutput;

import java.util.function.Predicate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * An offer counts as funded only when the funds which the transaction that pays the trade fee may spend cover the
 * total to pay. See docs/specifications/dao/btc-inputs-of-bsq-transactions.md.
 */
class OfferDataModelFundingTest {
    private static final Coin TOTAL_TO_PAY = Coin.valueOf(100_000);

    private final Predicate<TransactionOutput> isExcluded = output -> true;
    private BtcWalletService btcWalletService;
    private Address address;
    private OfferDataModel model;

    @BeforeEach
    void setUp() {
        btcWalletService = mock(BtcWalletService.class);
        OfferUtil offerUtil = mock(OfferUtil.class);
        when(offerUtil.isBalanceSufficient(any(), any())).thenCallRealMethod();
        when(offerUtil.getBalanceShortage(any(), any())).thenCallRealMethod();
        address = mock(Address.class);
        AddressEntry addressEntry = mock(AddressEntry.class);
        when(addressEntry.getAddress()).thenReturn(address);

        model = new OfferDataModel(btcWalletService, offerUtil) {
            @Override
            protected Predicate<TransactionOutput> getOutputsExcludedFromFunding() {
                return isExcluded;
            }
        };
        model.addressEntry = addressEntry;
        model.totalToPayAsCoin.set(TOTAL_TO_PAY);
    }

    // The funding address and its QR code ask for the missing amount, so received funds which the fee tx cannot spend
    // yet must not be asked for again
    @Test
    void fundingAddressIsFundedOnlyWhenUsableFundsCoverTheTotal() {
        when(btcWalletService.getSavingWalletBalance()).thenReturn(TOTAL_TO_PAY);
        when(btcWalletService.getSavingWalletBalance(isExcluded)).thenReturn(TOTAL_TO_PAY);
        when(btcWalletService.getBalanceForAddress(address)).thenReturn(TOTAL_TO_PAY);
        when(btcWalletService.getBalanceForAddress(address, isExcluded)).thenReturn(Coin.valueOf(40_000));

        model.updateBalance();

        assertEquals(TOTAL_TO_PAY, model.getBalance().get());
        assertEquals(Coin.ZERO, model.getMissingCoin().get());
        assertFalse(model.getIsBtcWalletFunded().get());
        assertFalse(model.getShowWalletFundedNotification().get());

        when(btcWalletService.getBalanceForAddress(address, isExcluded)).thenReturn(TOTAL_TO_PAY);
        model.updateBalance();

        assertTrue(model.getIsBtcWalletFunded().get());
        assertTrue(model.getShowWalletFundedNotification().get());
    }

    // The fee transaction cannot spend funds at the offer address when paying from the savings wallet.
    @Test
    void savingsWalletIsFundedOnlyWhenUsableFundsCoverTheTotal() {
        model.useSavingsWallet = true;
        when(btcWalletService.getSavingWalletBalance()).thenReturn(Coin.valueOf(60_000));
        when(btcWalletService.getBalanceForAddress(address)).thenReturn(Coin.valueOf(50_000));
        when(btcWalletService.getSavingWalletBalance(isExcluded)).thenReturn(Coin.valueOf(50_000));
        when(btcWalletService.getBalanceForAddress(address, isExcluded)).thenReturn(Coin.valueOf(50_000));

        model.updateBalance();

        assertEquals(Coin.valueOf(50_000), model.getTotalAvailableBalance());
        assertEquals(Coin.valueOf(60_000), model.getBalance().get());
        assertEquals(Coin.valueOf(40_000), model.getMissingCoin().get());
        assertFalse(model.getIsBtcWalletFunded().get());

        when(btcWalletService.getSavingWalletBalance()).thenReturn(TOTAL_TO_PAY);
        model.updateBalance();

        assertEquals(TOTAL_TO_PAY, model.getBalance().get());
        assertEquals(Coin.ZERO, model.getMissingCoin().get());
        assertFalse(model.getIsBtcWalletFunded().get());

        when(btcWalletService.getSavingWalletBalance(isExcluded)).thenReturn(TOTAL_TO_PAY);
        model.updateBalance();

        assertEquals(Coin.valueOf(100_000), model.getTotalAvailableBalance());
        assertTrue(model.getIsBtcWalletFunded().get());
    }
}
