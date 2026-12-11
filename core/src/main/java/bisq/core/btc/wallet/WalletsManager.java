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

import bisq.core.btc.setup.WalletsSetup;
import bisq.core.crypto.ScryptUtil;
import bisq.core.dao.state.model.blockchain.TxType;
import bisq.core.locale.Res;

import bisq.common.handlers.ExceptionHandler;
import bisq.common.handlers.ResultHandler;

import org.bitcoinj.core.Coin;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.crypto.KeyCrypter;
import org.bitcoinj.crypto.KeyCrypterScrypt;
import org.bitcoinj.wallet.DeterministicSeed;
import org.bitcoinj.wallet.Wallet;

import com.google.inject.Inject;

import org.bouncycastle.crypto.params.KeyParameter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;

import javax.annotation.Nullable;

import static org.bitcoinj.core.TransactionConfidence.ConfidenceType.BUILDING;

// Convenience class to handle methods applied to several wallets
public class WalletsManager {
    private static final Logger log = LoggerFactory.getLogger(WalletsManager.class);

    private final BtcWalletService btcWalletService;
    private final TradeWalletService tradeWalletService;
    private final BsqWalletService bsqWalletService;
    private final WalletsSetup walletsSetup;

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    public WalletsManager(BtcWalletService btcWalletService,
                          TradeWalletService tradeWalletService,
                          BsqWalletService bsqWalletService,
                          WalletsSetup walletsSetup) {
        this.btcWalletService = btcWalletService;
        this.tradeWalletService = tradeWalletService;
        this.bsqWalletService = bsqWalletService;
        this.walletsSetup = walletsSetup;
    }

    public void decryptWallets(KeyParameter aesKey) {
        btcWalletService.decryptWallet(aesKey);
        bsqWalletService.decryptWallet(aesKey);
        tradeWalletService.setAesKey(null);
    }

    public void encryptWallets(KeyCrypterScrypt keyCrypterScrypt, KeyParameter aesKey) {
        try {
            btcWalletService.encryptWallet(keyCrypterScrypt, aesKey);
            bsqWalletService.encryptWallet(keyCrypterScrypt, aesKey);

            // we save the key for the trade wallet as we don't require passwords here
            tradeWalletService.setAesKey(aesKey);
        } catch (Throwable t) {
            log.error(t.toString());
            throw t;
        }
    }

    public String getWalletsAsString(boolean includePrivKeys) {
        final String baseCurrencyWalletDetails = Res.getBaseCurrencyCode() + " Wallet:\n" +
                btcWalletService.getWalletAsString(includePrivKeys);
        final String bsqWalletDetails = "\n\nBSQ Wallet:\n" + bsqWalletService.getWalletAsString(includePrivKeys);
        return baseCurrencyWalletDetails + bsqWalletDetails;
    }

    public void restoreSeedWords(@Nullable DeterministicSeed seed,
                                 ResultHandler resultHandler,
                                 ExceptionHandler exceptionHandler) {
        walletsSetup.restoreSeedWords(seed, resultHandler, exceptionHandler);
    }

    public void backupWallets() {
        walletsSetup.backupWallets();
    }

    public void clearBackup() {
        walletsSetup.clearBackups();
    }

    public boolean areWalletsEncrypted() {
        return areWalletsAvailable() &&
                btcWalletService.isEncrypted() && bsqWalletService.isEncrypted();
    }

    public boolean areWalletsAvailable() {
        return btcWalletService.isWalletReady() && bsqWalletService.isWalletReady();
    }

    public KeyCrypterScrypt getKeyCrypterScrypt() {
        if (areWalletsEncrypted() && btcWalletService.getKeyCrypter() != null)
            return (KeyCrypterScrypt) btcWalletService.getKeyCrypter();
        else
            return ScryptUtil.getKeyCrypterScrypt();
    }

    public boolean checkAESKey(KeyParameter aesKey) {
        return btcWalletService.checkAESKey(aesKey);
    }

    public long getChainSeedCreationTimeSeconds() {
        return btcWalletService.getKeyChainSeed().getCreationTimeSeconds();
    }

    public boolean hasPositiveBalance() {
        final Coin bsqWalletServiceBalance = bsqWalletService.getBalance(Wallet.BalanceType.AVAILABLE);
        return btcWalletService.getBalance(Wallet.BalanceType.AVAILABLE)
                .add(bsqWalletServiceBalance)
                .isPositive();
    }

    public void setAesKey(KeyParameter aesKey) {
        btcWalletService.setAesKey(aesKey);
        bsqWalletService.setAesKey(aesKey);
        tradeWalletService.setAesKey(aesKey);
    }

    public void maybeAddSegwitKeychains(KeyParameter aesKey) {
        var walletConfig = walletsSetup.getWalletConfig();
        walletConfig.maybeAddSegwitKeychain(walletConfig.btcWallet(), aesKey, false);
        walletConfig.maybeAddSegwitKeychain(walletConfig.bsqWallet(), aesKey, true);
    }

    public DeterministicSeed getDecryptedSeed(KeyParameter aesKey,
                                              DeterministicSeed keyChainSeed,
                                              KeyCrypter keyCrypter) {
        if (keyCrypter != null) {
            return keyChainSeed.decrypt(keyCrypter, "", aesKey);
        } else {
            log.warn("keyCrypter is null");
            return null;
        }
    }

    /**
     * Publishes the fully signed swap unless either wallet already has a confirmed copy or the
     * same signed bytes. Returns true when the transaction was handed to the broadcaster.
     */
    public boolean maybePublishBsqSwapTx(Transaction signedTx, TxBroadcaster.Callback callback) {
        var txId = signedTx.getTxId();
        Transaction btcTx = btcWalletService.getTransaction(txId);
        Transaction bsqTx = bsqWalletService.getTransaction(txId);
        if (hasConfirmedOrMatchingSwap(btcTx, signedTx) || hasConfirmedOrMatchingSwap(bsqTx, signedTx)) {
            return false;
        }

        bsqWalletService.assertCheckpointNotFailed();
        // The wallets can receive the swap independently, including while we are committing it.
        // Keep their existing entries and relay the signed copy, whose witnesses have been verified.
        if (btcTx == null) {
            btcWalletService.getWallet().maybeCommitTx(btcWalletService.getClonedTransaction(signedTx));
        }
        if (bsqTx == null) {
            bsqWalletService.maybeCommitTx(signedTx, TxType.TRANSFER_BSQ);
        }
        broadcastBsqTx(signedTx, callback);
        return true;
    }

    private static boolean hasConfirmedOrMatchingSwap(@Nullable Transaction walletTx, Transaction signedTx) {
        return walletTx != null && (walletTx.getConfidence().getConfidenceType() == BUILDING ||
                Arrays.equals(walletTx.bitcoinSerialize(), signedTx.bitcoinSerialize()));
    }

    // A bsq tx has miner fees in btc included. Thus we need to handle it on both wallets.
    public void publishAndCommitBsqTx(Transaction tx, TxType txType, TxBroadcaster.Callback callback) {
        bsqWalletService.assertCheckpointNotFailed();
        // We need to create another instance, otherwise the tx would trigger an invalid state exception
        // if it gets committed 2 times
        // We clone before commit to avoid unwanted side effects
        Transaction clonedTx = btcWalletService.getClonedTransaction(tx);
        btcWalletService.commitTx(clonedTx);
        bsqWalletService.commitTx(tx, txType);

        broadcastBsqTx(tx, callback);
    }

    private void broadcastBsqTx(Transaction tx, TxBroadcaster.Callback callback) {
        // We use a short timeout as there are issues with BSQ txs. See comment in TxBroadcaster
        bsqWalletService.broadcastTx(tx, callback, 1);
    }
}
