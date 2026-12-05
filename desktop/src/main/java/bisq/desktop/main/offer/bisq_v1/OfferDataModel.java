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

import bisq.desktop.common.model.ActivatableDataModel;

import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.offer.OfferUtil;

import org.bitcoinj.core.Address;
import org.bitcoinj.core.Coin;
import org.bitcoinj.core.TransactionOutput;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;

import java.util.function.Predicate;

import lombok.Getter;

import static bisq.core.util.coin.CoinUtil.minCoin;

/**
 * Domain for that UI element.
 * Note that the create offer domain has a deeper scope in the application domain
 * (TradeManager).  That model is just responsible for the domain specific parts displayed
 * needed in that UI element.
 */
public abstract class OfferDataModel extends ActivatableDataModel {
    protected final BtcWalletService btcWalletService;
    protected final OfferUtil offerUtil;

    @Getter
    protected final BooleanProperty isBtcWalletFunded = new SimpleBooleanProperty();
    @Getter
    public final ObjectProperty<Coin> totalToPayAsCoin = new SimpleObjectProperty<>();
    @Getter
    protected final ObjectProperty<Coin> balance = new SimpleObjectProperty<>();
    @Getter
    protected final ObjectProperty<Coin> missingCoin = new SimpleObjectProperty<>(Coin.ZERO);
    @Getter
    protected final BooleanProperty showWalletFundedNotification = new SimpleBooleanProperty();
    @Getter
    protected Coin totalAvailableBalance;
    protected AddressEntry addressEntry;
    protected boolean useSavingsWallet;

    public OfferDataModel(BtcWalletService btcWalletService, OfferUtil offerUtil) {
        this.btcWalletService = btcWalletService;
        this.offerUtil = offerUtil;
    }

    protected void updateBalance() {
        Predicate<TransactionOutput> isExcluded = getOutputsExcludedFromFunding();
        Address address = addressEntry.getAddress();
        // The shown balance and the missing amount count all received funds, so that the funding address does not ask
        // again for funds which the trade cannot use yet. The funded state counts only the usable funds.
        Coin receivedBalance = btcWalletService.getBalanceForAddress(address);
        Coin usableBalance = btcWalletService.getBalanceForAddress(address, isExcluded);
        if (useSavingsWallet) {
            receivedBalance = receivedBalance.add(btcWalletService.getSavingWalletBalance());
            usableBalance = usableBalance.add(btcWalletService.getSavingWalletBalance(isExcluded));
            totalAvailableBalance = usableBalance;
            if (totalToPayAsCoin.get() != null) {
                balance.set(minCoin(totalToPayAsCoin.get(), receivedBalance));
            }
        } else {
            balance.set(receivedBalance);
        }
        missingCoin.set(offerUtil.getBalanceShortage(totalToPayAsCoin.get(), balance.get()));
        isBtcWalletFunded.set(offerUtil.isBalanceSufficient(totalToPayAsCoin.get(), usableBalance));
        if (totalToPayAsCoin.get() != null && isBtcWalletFunded.get() && !showWalletFundedNotification.get()) {
            showWalletFundedNotification.set(true);
        }
    }

    // The outputs which the transaction that pays the trade fee does not spend, see
    // docs/specifications/dao/btc-inputs-of-bsq-transactions.md
    protected abstract Predicate<TransactionOutput> getOutputsExcludedFromFunding();
}
