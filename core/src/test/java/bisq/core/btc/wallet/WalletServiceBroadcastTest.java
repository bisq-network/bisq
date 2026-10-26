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

package bisq.core.btc.wallet;

import bisq.core.btc.exceptions.TxBroadcastException;
import bisq.core.btc.setup.WalletsSetup;
import bisq.core.provider.fee.FeeService;
import bisq.core.user.Preferences;

import bisq.common.UserThread;

import org.bitcoinj.core.Transaction;
import org.bitcoinj.params.RegTestParams;
import org.bitcoinj.wallet.Wallet;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

// While the wallet config stops, WalletsSetup.getPeerGroup returns null. TxBroadcaster commits the tx to the wallet
// before it uses the PeerGroup, so WalletService must fail before it calls TxBroadcaster.
class WalletServiceBroadcastTest {
    private WalletService walletService;
    private Wallet wallet;

    @BeforeEach
    void setUp() {
        UserThread.resetForTests();
        WalletsSetup walletsSetup = mock(WalletsSetup.class);
        when(walletsSetup.getParams()).thenReturn(RegTestParams.get());
        when(walletsSetup.getPeerGroup()).thenReturn(null);
        walletService = mock(WalletService.class, withSettings()
                .useConstructor(walletsSetup, mock(Preferences.class), mock(FeeService.class))
                .defaultAnswer(CALLS_REAL_METHODS));
        wallet = mock(Wallet.class);
        walletService.wallet = wallet;
    }

    @Test
    void broadcastFailsBeforeTheTxIsCommittedIfThereIsNoPeerGroup() {
        assertFailsWithoutCommit((tx, callback) -> walletService.broadcastTx(tx, callback));
    }

    @Test
    void broadcastWithTimeoutFailsBeforeTheTxIsCommittedIfThereIsNoPeerGroup() {
        assertFailsWithoutCommit((tx, callback) -> walletService.broadcastTx(tx, callback, 5));
    }

    private void assertFailsWithoutCommit(java.util.function.BiConsumer<Transaction, TxBroadcaster.Callback> broadcast) {
        Transaction tx = new Transaction(RegTestParams.get());
        AtomicReference<TxBroadcastException> failure = new AtomicReference<>();
        AtomicReference<Transaction> success = new AtomicReference<>();

        broadcast.accept(tx, new TxBroadcaster.Callback() {
            @Override
            public void onSuccess(Transaction transaction) {
                success.set(transaction);
            }

            @Override
            public void onFailure(TxBroadcastException exception) {
                failure.set(exception);
            }
        });

        assertNotNull(failure.get(), "the caller must get a failure");
        assertNull(success.get());
        verify(wallet, never()).maybeCommitTx(any());
    }
}
