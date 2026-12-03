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
import bisq.core.btc.model.AddressEntryList;
import bisq.core.btc.setup.WalletConfig;
import bisq.core.btc.setup.WalletsSetup;
import bisq.core.provider.fee.FeeService;
import bisq.core.user.Preferences;

import bisq.common.UserThread;

import org.bitcoinj.core.Transaction;
import org.bitcoinj.params.RegTestParams;
import org.bitcoinj.wallet.Wallet;

import org.bouncycastle.crypto.params.KeyParameter;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// While the wallet config stops, the user thread keeps running. WalletsSetup returns null for the wallets, the chain
// and the PeerGroup then, while the WalletConfig itself throws. Here the WalletsSetup is in that state.
class WalletServicesWhileStoppingTest {
    private WalletsSetup walletsSetup;
    private WalletConfig walletConfig;

    @BeforeEach
    void setUp() {
        UserThread.resetForTests();
        walletsSetup = mock(WalletsSetup.class);
        when(walletsSetup.getParams()).thenReturn(RegTestParams.get());
        walletConfig = mock(WalletConfig.class);
        IllegalStateException stopping = new IllegalStateException("Cannot call until startup is complete");
        when(walletConfig.btcWallet()).thenThrow(stopping);
        when(walletConfig.bsqWallet()).thenThrow(stopping);
        when(walletConfig.peerGroup()).thenThrow(stopping);
        when(walletConfig.chain()).thenThrow(stopping);
        when(walletsSetup.getWalletConfig()).thenReturn(walletConfig);
    }

    // The shutdown can start before the setup completed handlers run.
    @Test
    void btcWalletServiceSetupCompletedHandlerDoesNotThrow() {
        new BtcWalletService(walletsSetup, mock(AddressEntryList.class), mock(Preferences.class),
                mock(FeeService.class));

        assertDoesNotThrow(() -> setupCompletedHandler().run());
    }

    @Test
    void tradeWalletServiceBroadcastFailsBeforeTheTxIsCommitted() {
        assertTradeWalletServiceFailsWithoutCommit((service, tx, callback) -> service.broadcastTx(tx, callback));
    }

    @Test
    void tradeWalletServiceBroadcastWithTimeoutFailsBeforeTheTxIsCommitted() {
        assertTradeWalletServiceFailsWithoutCommit((service, tx, callback) -> service.broadcastTx(tx, callback, 5));
    }

    @Test
    void walletsManagerDoesNotAddSegwitKeychains() {
        WalletsManager walletsManager = new WalletsManager(mock(BtcWalletService.class),
                mock(TradeWalletService.class), mock(BsqWalletService.class), walletsSetup);

        assertDoesNotThrow(() -> walletsManager.maybeAddSegwitKeychains(new KeyParameter(new byte[32])));
        verify(walletConfig, never()).maybeAddSegwitKeychain(any(), any(), anyBoolean());
    }

    private void assertTradeWalletServiceFailsWithoutCommit(Broadcast broadcast) {
        Wallet wallet = mock(Wallet.class);
        when(walletsSetup.getBtcWallet()).thenReturn(wallet);
        TradeWalletService tradeWalletService = new TradeWalletService(walletsSetup, mock(Preferences.class));
        setupCompletedHandler().run();
        // From here on the wallet config stops.
        when(walletsSetup.getBtcWallet()).thenReturn(null);

        Transaction tx = new Transaction(RegTestParams.get());
        AtomicReference<TxBroadcastException> failure = new AtomicReference<>();
        AtomicReference<Transaction> success = new AtomicReference<>();
        assertDoesNotThrow(() -> broadcast.accept(tradeWalletService, tx, new TxBroadcaster.Callback() {
            @Override
            public void onSuccess(Transaction transaction) {
                success.set(transaction);
            }

            @Override
            public void onFailure(TxBroadcastException exception) {
                failure.set(exception);
            }
        }));

        assertNotNull(failure.get(), "the caller must get a failure");
        assertNull(success.get());
        verify(wallet, never()).maybeCommitTx(any());
    }

    private Runnable setupCompletedHandler() {
        ArgumentCaptor<Runnable> handler = ArgumentCaptor.forClass(Runnable.class);
        verify(walletsSetup).addSetupCompletedHandler(handler.capture());
        return handler.getValue();
    }

    private interface Broadcast {
        void accept(TradeWalletService service, Transaction tx, TxBroadcaster.Callback callback);
    }
}
