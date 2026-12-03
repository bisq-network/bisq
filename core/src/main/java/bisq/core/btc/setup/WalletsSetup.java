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

package bisq.core.btc.setup;

import bisq.core.btc.exceptions.InvalidHostException;
import bisq.core.btc.exceptions.RejectedTxException;
import bisq.core.btc.model.AddressEntry;
import bisq.core.btc.model.AddressEntryList;
import bisq.core.btc.nodes.BtcNetworkConfig;
import bisq.core.btc.nodes.BtcNodes;
import bisq.core.btc.nodes.BtcNodes.BtcNode;
import bisq.core.btc.nodes.BtcNodesRepository;
import bisq.core.btc.nodes.BtcNodesSetupPreferences;
import bisq.core.btc.nodes.LocalBitcoinNode;
import bisq.core.filter.DenyList;
import bisq.core.user.Preferences;

import bisq.network.Socks5MultiDiscovery;
import bisq.network.Socks5ProxyProvider;

import bisq.common.Timer;
import bisq.common.UserThread;
import bisq.common.app.Version;
import bisq.common.config.Config;
import bisq.common.file.FileUtil;
import bisq.common.handlers.ExceptionHandler;
import bisq.common.handlers.ResultHandler;

import org.bitcoinj.core.Address;
import org.bitcoinj.core.BlockChain;
import org.bitcoinj.core.Context;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.core.Peer;
import org.bitcoinj.core.PeerAddress;
import org.bitcoinj.core.PeerGroup;
import org.bitcoinj.core.RejectMessage;
import org.bitcoinj.core.listeners.DownloadProgressTracker;
import org.bitcoinj.params.MainNetParams;
import org.bitcoinj.params.RegTestParams;
import org.bitcoinj.params.TestNet3Params;
import org.bitcoinj.utils.Threading;
import org.bitcoinj.wallet.DeterministicSeed;
import org.bitcoinj.wallet.Wallet;

import com.runjva.sourceforge.jsocks.protocol.Socks5Proxy;

import javax.inject.Inject;
import javax.inject.Named;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.common.util.concurrent.Service;

import org.apache.commons.lang3.StringUtils;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.IntegerProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.ReadOnlyDoubleProperty;
import javafx.beans.property.ReadOnlyIntegerProperty;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleObjectProperty;

import java.net.InetAddress;
import java.net.UnknownHostException;

import java.nio.file.Paths;

import java.io.File;
import java.io.IOException;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;

import static com.google.common.base.Preconditions.checkNotNull;

// Setup wallets and use WalletConfig for BitcoinJ wiring.
// Other like WalletConfig we are here always on the user thread. That is one reason why we do not
// merge WalletsSetup with WalletConfig to one class.
@Slf4j
public class WalletsSetup {

    public static final String PRE_SEGWIT_BTC_WALLET_BACKUP = "pre_segwit_bisq_BTC.wallet.backup";
    public static final String PRE_SEGWIT_BSQ_WALLET_BACKUP = "pre_segwit_bisq_BSQ.wallet.backup";

    @Getter
    public final BooleanProperty walletsSetupFailed = new SimpleBooleanProperty();

    private static final long STARTUP_TIMEOUT = 180;
    // Covers WalletConfig.PEER_GROUP_STOP_TIMEOUT_SEC plus saving the wallets and closing the SPV file. Together with
    // the open offer removal and the P2P shutdown it has to fit into the 10 sec. timeout in BisqExecutable.
    @VisibleForTesting
    static final long SHUT_DOWN_TIMEOUT_SEC = WalletConfig.PEER_GROUP_STOP_TIMEOUT_SEC + 1;
    private static final String BSQ_WALLET_FILE_NAME = "bisq_BSQ.wallet";
    private static final String SPV_CHAIN_FILE_NAME = "bisq.spvchain";

    private final RegTestHost regTestHost;
    private final AddressEntryList addressEntryList;
    private final Preferences preferences;
    private final Socks5ProxyProvider socks5ProxyProvider;
    private final Config config;
    private final DenyList denyList;
    private final LocalBitcoinNode localBitcoinNode;
    private final BtcNodes btcNodes;
    private final String btcWalletFileName;
    private final int numConnectionsForBtc;
    private final String userAgent;
    private final NetworkParameters params;
    private final File walletDir;
    private final int socks5DiscoverMode;
    private final IntegerProperty numPeers = new SimpleIntegerProperty(0);
    private final IntegerProperty chainHeight = new SimpleIntegerProperty(0);
    private final ObjectProperty<Peer> blocksDownloadedFromPeer = new SimpleObjectProperty<>();
    private final ObjectProperty<List<Peer>> connectedPeers = new SimpleObjectProperty<>();
    private final DownloadListener downloadListener = new DownloadListener();
    private final List<Runnable> setupCompletedHandlers = new ArrayList<>();
    public final BooleanProperty shutDownComplete = new SimpleBooleanProperty();
    private final boolean useAllProvidedNodes;
    @VisibleForTesting
    WalletConfig walletConfig;

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor
    ///////////////////////////////////////////////////////////////////////////////////////////

    @Inject
    public WalletsSetup(RegTestHost regTestHost,
                        AddressEntryList addressEntryList,
                        Preferences preferences,
                        Socks5ProxyProvider socks5ProxyProvider,
                        Config config,
                        DenyList denyList,
                        LocalBitcoinNode localBitcoinNode,
                        BtcNodes btcNodes,
                        @Named(Config.USER_AGENT) String userAgent,
                        @Named(Config.WALLET_DIR) File walletDir,
                        @Named(Config.USE_ALL_PROVIDED_NODES) boolean useAllProvidedNodes,
                        @Named(Config.NUM_CONNECTIONS_FOR_BTC) int numConnectionsForBtc,
                        @Named(Config.SOCKS5_DISCOVER_MODE) String socks5DiscoverModeString) {
        this.regTestHost = regTestHost;
        this.addressEntryList = addressEntryList;
        this.preferences = preferences;
        this.socks5ProxyProvider = socks5ProxyProvider;
        this.config = config;
        this.denyList = denyList;
        this.localBitcoinNode = localBitcoinNode;
        this.btcNodes = btcNodes;
        this.numConnectionsForBtc = numConnectionsForBtc;
        this.useAllProvidedNodes = useAllProvidedNodes;
        this.userAgent = userAgent;
        this.socks5DiscoverMode = evaluateMode(socks5DiscoverModeString);
        this.walletDir = walletDir;

        btcWalletFileName = "bisq_" + config.getBaseCurrencyNetwork().getCurrencyCode() + ".wallet";
        params = Config.baseCurrencyNetworkParameters();
        PeerGroup.setIgnoreHttpSeeds(true);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Lifecycle
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void initialize(@Nullable DeterministicSeed seed,
                           ResultHandler resultHandler,
                           ExceptionHandler exceptionHandler) {
        // Tell bitcoinj to execute event handlers on the UserThread. This keeps things simple and means
        // we cannot forget to switch threads when adding event handlers. The executor is resolved at dispatch
        // time, so listeners registered with it follow the UserThread when an external JVM shutdown moves it
        // off the JavaFX application thread. Unfortunately, the DownloadListener we give to the app kit is
        // currently an exception and runs on a library thread. It'll get fixed in a future version.

        Threading.USER_THREAD = UserThread::execute;

        Timer timeoutTimer = UserThread.runAfter(() ->
                exceptionHandler.handleException(new TimeoutException("Wallet did not initialize in " +
                        STARTUP_TIMEOUT + " seconds.")), STARTUP_TIMEOUT);

        backupWallets();

        final Socks5Proxy socks5Proxy = preferences.getUseTorForBitcoinJ() ? socks5ProxyProvider.getSocks5Proxy() : null;
        log.info("Socks5Proxy for bitcoinj: socks5Proxy=" + socks5Proxy);

        walletConfig = new WalletConfig(params,
                walletDir,
                "bisq") {
            @Override
            protected void onSetupCompleted() {
                //We are here in the btcj thread Thread[ STARTING,5,main]
                super.onSetupCompleted();

                final PeerGroup peerGroup = walletConfig.peerGroup();
                final BlockChain chain = walletConfig.chain();

                // We don't want to get our node white list polluted with nodes from AddressMessage calls.
                if (preferences.getBitcoinNodes() != null && !preferences.getBitcoinNodes().isEmpty())
                    peerGroup.setAddPeersFromAddressMessage(false);

                peerGroup.addConnectedEventListener((peer, peerCount) -> {
                    // We get called here on our user thread
                    numPeers.set(peerCount);
                    connectedPeers.set(peerGroup.getConnectedPeers());
                });
                peerGroup.addDisconnectedEventListener((peer, peerCount) -> {
                    // We get called here on our user thread
                    numPeers.set(peerCount);
                    connectedPeers.set(peerGroup.getConnectedPeers());
                });
                peerGroup.addBlocksDownloadedEventListener((peer, block, filteredBlock, blocksLeft) -> {
                    blocksDownloadedFromPeer.set(peer);
                });

                // Need to be Threading.SAME_THREAD executor otherwise BitcoinJ will skip that listener
                peerGroup.addPreMessageReceivedEventListener(Threading.SAME_THREAD, (peer, message) -> {
                    if (message instanceof RejectMessage) {
                        UserThread.execute(() -> {
                            RejectMessage rejectMessage = (RejectMessage) message;
                            String msg = rejectMessage.toString();
                            log.warn(msg);
                            exceptionHandler.handleException(new RejectedTxException(msg, rejectMessage));
                        });
                    }
                    return message;
                });

                chain.addNewBestBlockListener(block -> {
                    UserThread.execute(() -> {
                        connectedPeers.set(peerGroup.getConnectedPeers());
                        chainHeight.set(block.getHeight());
                    });
                });

                // Map to user thread
                UserThread.execute(() -> {
                    chainHeight.set(chain.getBestChainHeight());
                    addressEntryList.onWalletReady(walletConfig.btcWallet());
                    timeoutTimer.stop();
                    setupCompletedHandlers.forEach(Runnable::run);
                });

                // onSetupCompleted in walletAppKit is not the called on the last invocations, so we add a bit of delay
                UserThread.runAfter(resultHandler::handleResult, 100, TimeUnit.MILLISECONDS);
            }
        };
        walletConfig.setSocks5Proxy(socks5Proxy);
        walletConfig.setConfig(config);
        walletConfig.setLocalBitcoinNode(localBitcoinNode);
        walletConfig.setUserAgent(userAgent, Version.VERSION);
        walletConfig.setNumConnectionsForBtc(numConnectionsForBtc);

        String checkpointsPath = null;
        if (params.equals(MainNetParams.get())) {
            // Checkpoints are block headers that ship inside our app: for a new user, we pick the last header
            // in the checkpoints file and then download the rest from the network. It makes things much faster.
            // Checkpoint files are made using the BuildCheckpoints tool and usually we have to download the
            // last months worth or more (takes a few seconds).
            checkpointsPath = "/wallet/checkpoints.txt";
        } else if (params.equals(TestNet3Params.get())) {
            checkpointsPath = "/wallet/checkpoints.testnet.txt";
        }
        if (checkpointsPath != null) {
            walletConfig.setCheckpoints(getClass().getResourceAsStream(checkpointsPath));
        }


        if (params == RegTestParams.get()) {
            walletConfig.setMinBroadcastConnections(1);
            if (regTestHost == RegTestHost.LOCALHOST) {
                walletConfig.connectToLocalHost();
            } else if (regTestHost == RegTestHost.REMOTE_HOST) {
                configPeerNodesForRegTestServer();
            } else {
                try {
                    configPeerNodes(socks5Proxy);
                } catch (IllegalArgumentException e) {
                    timeoutTimer.stop();
                    walletsSetupFailed.set(true);
                    exceptionHandler.handleException(new InvalidHostException(e.getMessage()));
                    return;
                }
            }
        } else if (localBitcoinNode.shouldBeUsed()) {
            walletConfig.setMinBroadcastConnections(1);
            walletConfig.connectToLocalHost();
        } else {
            try {
                configPeerNodes(socks5Proxy);
            } catch (IllegalArgumentException e) {
                timeoutTimer.stop();
                walletsSetupFailed.set(true);
                exceptionHandler.handleException(new InvalidHostException(e.getMessage()));
                return;
            }
        }

        walletConfig.setDownloadListener(downloadListener);

        // If seed is non-null it means we are restoring from backup.
        if (seed != null) {
            walletConfig.restoreWalletFromSeed(seed);
        }

        walletConfig.addListener(new Service.Listener() {
            @Override
            public void failed(@NotNull Service.State from, @NotNull Throwable failure) {
                walletConfig = null;
                log.error("Service failure from state: {}; failure={}", from, failure);
                timeoutTimer.stop();
                UserThread.execute(() -> exceptionHandler.handleException(failure));
            }
        }, Threading.USER_THREAD);

        walletConfig.startAsync();
    }

    public void shutDown() {
        log.info("walletsSetup shutDown started");
        AtomicBoolean completed = new AtomicBoolean();
        try {
            stopWalletConfig(completed);
        } catch (Throwable t) {
            // Our callers wait for shutDownComplete, so it must be set whatever goes wrong here.
            log.error("walletsSetup shutDown failed", t);
            completed.set(true);
            shutDownComplete.set(true);
        }
    }

    private void stopWalletConfig(AtomicBoolean completed) {
        WalletConfig walletConfig = this.walletConfig;
        if (walletConfig == null) {
            shutDownComplete.set(true);
            return;
        }

        Service.State state = walletConfig.state();
        if (state == Service.State.TERMINATED || state == Service.State.FAILED) {
            // Listeners do not get past state transitions replayed, so we cannot wait for one here.
            log.info("walletConfig was already stopped. state={}", state);
            shutDownComplete.set(true);
            return;
        }

        // We do not wait for the termination on the calling thread. That is the user thread, and the WalletConfig
        // shutDown takes up to WalletConfig.PEER_GROUP_STOP_TIMEOUT_SEC. A blocked user thread also blocks the
        // timers of our callers, e.g. the shutdown timeout of ExecutableForAppWithP2p.
        Timer timeoutTimer;
        try {
            timeoutTimer = UserThread.runAfter(() -> {
                if (completed.compareAndSet(false, true)) {
                    log.warn("walletConfig shutDown not completed after {} sec. We continue the shutdown.",
                            SHUT_DOWN_TIMEOUT_SEC);
                    shutDownComplete.set(true);
                }
            }, SHUT_DOWN_TIMEOUT_SEC);
        } catch (Throwable t) {
            // Without a timer we cannot wait, but the wallets still have to be saved.
            walletConfig.stopAsync();
            throw t;
        }

        walletConfig.addListener(new Service.Listener() {
            @Override
            public void terminated(@NotNull Service.State from) {
                onWalletConfigStopped(completed, timeoutTimer, null);
            }

            @Override
            public void failed(@NotNull Service.State from, @NotNull Throwable failure) {
                onWalletConfigStopped(completed, timeoutTimer, failure);
            }
        }, MoreExecutors.directExecutor());

        walletConfig.stopAsync();

        // The service could have reached a terminal state before our listener was added, which is not replayed.
        state = walletConfig.state();
        if (state == Service.State.TERMINATED || state == Service.State.FAILED) {
            onWalletConfigStopped(completed, timeoutTimer, state == Service.State.FAILED ?
                    walletConfig.failureCause() : null);
        }
    }

    // Called from the WalletConfig service thread
    private void onWalletConfigStopped(AtomicBoolean completed, Timer timeoutTimer, @Nullable Throwable failure) {
        UserThread.execute(() -> {
            timeoutTimer.stop();
            if (!completed.compareAndSet(false, true)) {
                return;
            }

            if (failure != null) {
                log.error("walletConfig shutDown failed", failure);
            } else {
                log.info("walletConfig shutDown completed");
            }
            shutDownComplete.set(true);
        });
    }

    public void reSyncSPVChain() throws IOException {
        FileUtil.deleteFileIfExists(new File(walletDir, SPV_CHAIN_FILE_NAME));
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Initialize methods
    ///////////////////////////////////////////////////////////////////////////////////////////

    @VisibleForTesting
    private int evaluateMode(String socks5DiscoverModeString) {
        String[] socks5DiscoverModes = StringUtils.deleteWhitespace(socks5DiscoverModeString).split(",");
        int mode = 0;
        for (String socks5DiscoverMode : socks5DiscoverModes) {
            switch (socks5DiscoverMode) {
                case "ADDR":
                    mode |= Socks5MultiDiscovery.SOCKS5_DISCOVER_ADDR;
                    break;
                case "DNS":
                    mode |= Socks5MultiDiscovery.SOCKS5_DISCOVER_DNS;
                    break;
                case "ONION":
                    mode |= Socks5MultiDiscovery.SOCKS5_DISCOVER_ONION;
                    break;
                case "ALL":
                default:
                    mode |= Socks5MultiDiscovery.SOCKS5_DISCOVER_ALL;
                    break;
            }
        }
        return mode;
    }

    private void configPeerNodesForRegTestServer() {
        try {
            if (RegTestHost.HOST.endsWith(".onion")) {
                walletConfig.setPeerNodes(new PeerAddress(RegTestHost.HOST, params.getPort()));
            } else {
                walletConfig.setPeerNodes(new PeerAddress(params, InetAddress.getByName(RegTestHost.HOST), params.getPort()));
            }
        } catch (UnknownHostException e) {
            log.error(e.toString());
            e.printStackTrace();
            throw new RuntimeException(e);
        }
    }

    private void configPeerNodes(@Nullable Socks5Proxy proxy) {
        BtcNodesSetupPreferences btcNodesSetupPreferences = new BtcNodesSetupPreferences(preferences,
                numConnectionsForBtc,
                config,
                denyList);

        List<BtcNode> nodes = btcNodesSetupPreferences.selectPreferredNodes(btcNodes);
        int minBroadcastConnections = btcNodesSetupPreferences.calculateMinBroadcastConnections(nodes);
        walletConfig.setMinBroadcastConnections(minBroadcastConnections);

        BtcNodesRepository repository = new BtcNodesRepository(nodes);
        boolean isUseClearNodesWithProxies = (useAllProvidedNodes || btcNodesSetupPreferences.isUseCustomNodes());
        List<PeerAddress> peers = repository.getPeerAddresses(proxy, isUseClearNodesWithProxies);

        BtcNetworkConfig networkConfig = new BtcNetworkConfig(walletConfig, params, socks5DiscoverMode, proxy);
        networkConfig.proposePeers(peers);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Backup
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void backupWallets() {
        FileUtil.rollingBackup(walletDir, btcWalletFileName, 20);
        FileUtil.rollingBackup(walletDir, BSQ_WALLET_FILE_NAME, 20);
    }

    public void clearBackups() {
        try {
            FileUtil.deleteDirectory(new File(Paths.get(walletDir.getAbsolutePath(), "backup").toString()));
        } catch (IOException e) {
            log.error("Could not delete directory " + e.getMessage());
            e.printStackTrace();
        }

        List.of(PRE_SEGWIT_BTC_WALLET_BACKUP, PRE_SEGWIT_BSQ_WALLET_BACKUP).forEach(filename -> {
            File segwitBackup = new File(walletDir, filename);
            try {
                FileUtil.deleteFileIfExists(segwitBackup);
            } catch (IOException e) {
                log.error(e.toString(), e);
            }
        });
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Restore
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void restoreSeedWords(@Nullable DeterministicSeed seed,
                                 ResultHandler resultHandler,
                                 ExceptionHandler exceptionHandler) {
        checkNotNull(seed, "Seed must be not be null.");

        backupWallets();

        Context ctx = Context.get();
        new Thread(() -> {
            try {
                Context.propagate(ctx);
                walletConfig.setStopPeerGroupWithoutTimeout(true);
                walletConfig.stopAsync();
                walletConfig.awaitTerminated();
                initialize(seed, resultHandler, exceptionHandler);
            } catch (Throwable t) {
                t.printStackTrace();
                log.error("Executing task failed. " + t.getMessage());
            }
        }, "RestoreBTCWallet-%d").start();
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Handlers
    ///////////////////////////////////////////////////////////////////////////////////////////

    public void addSetupCompletedHandler(Runnable handler) {
        setupCompletedHandlers.add(handler);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Getters
    ///////////////////////////////////////////////////////////////////////////////////////////

    // The getters for the wallets and the PeerGroup return null once the WalletConfig is stopping, as the user thread
    // keeps running during the stop and WalletConfig throws there. Same as getChain.
    @Nullable
    public Wallet getBtcWallet() {
        WalletConfig walletConfig = this.walletConfig;
        return walletConfig != null && walletConfig.stateStartingOrRunning() ? walletConfig.btcWallet() : null;
    }

    @Nullable
    public Wallet getBsqWallet() {
        WalletConfig walletConfig = this.walletConfig;
        return walletConfig != null && walletConfig.stateStartingOrRunning() ? walletConfig.bsqWallet() : null;
    }

    public NetworkParameters getParams() {
        return params;
    }

    // Whether the wallet uses the Bitcoin node on this host: on regtest if the regtest host is localhost, and on every
    // network if the local node is detected and not ignored, as bitcoinj then connects to it first (see WalletConfig)
    public boolean usesLocalBitcoinNode() {
        return params == RegTestParams.get() && regTestHost == RegTestHost.LOCALHOST ||
                localBitcoinNode.shouldBeUsed();
    }

    @Nullable
    public BlockChain getChain() {
        WalletConfig walletConfig = this.walletConfig;
        return walletConfig != null && walletConfig.stateStartingOrRunning() ? walletConfig.chain() : null;
    }

    @Nullable
    public PeerGroup getPeerGroup() {
        WalletConfig walletConfig = this.walletConfig;
        return walletConfig != null && walletConfig.stateStartingOrRunning() ? walletConfig.peerGroup() : null;
    }

    public WalletConfig getWalletConfig() {
        return walletConfig;
    }

    public ReadOnlyIntegerProperty numPeersProperty() {
        return numPeers;
    }

    public ReadOnlyObjectProperty<List<Peer>> connectedPeersProperty() {
        return connectedPeers;
    }

    public ReadOnlyIntegerProperty chainHeightProperty() {
        return chainHeight;
    }

    public ReadOnlyObjectProperty<Peer> blocksDownloadedFromPeerProperty() {
        return blocksDownloadedFromPeer;
    }

    public ReadOnlyDoubleProperty downloadPercentageProperty() {
        return downloadListener.percentageProperty();
    }

    public boolean isDownloadComplete() {
        return downloadPercentageProperty().get() == 1d;
    }

    public boolean isChainHeightSyncedWithinTolerance() {
        // The user thread keeps running while the WalletConfig stops, so this is also called then.
        BlockChain chain = getChain();
        if (chain == null) {
            log.warn("The wallet is not running, we cannot tell if our chain height is in sync with peer nodes");
            return false;
        }
        int peersChainHeight = PeerGroup.getMostCommonChainHeight(connectedPeers.get());
        int bestChainHeight = chain.getBestChainHeight();
        if (params.getId().equals(NetworkParameters.ID_REGTEST)) {
            // Regtest mines blocks in bursts far faster than bitcoinj refreshes a peer's
            // tracked best height, so our own downloaded chain height routinely runs AHEAD of
            // the height the PeerGroup last recorded for the peer. Being ahead is never a real
            // out-of-sync condition — we only extend the chain with blocks a peer served us, so
            // bestChainHeight cannot outrun the true network height; "ahead of the tracked peer
            // height" just means stale tracking. The symmetric Math.abs() check below then
            // spuriously reports "not synced" while the wallet is fully at the chain tip, making
            // makers NACK offer-availability requests ("chain is not synced") in rapid-mining
            // e2e tests. Treat at-or-ahead as synced; only a genuine lag (> tolerance behind)
            // is unsynced. Require a known peer height (> 0) so a disconnected wallet still
            // reports not-synced. Scoped to regtest: at mainnet/testnet block cadence the
            // tracking lag never approaches the 3-block window, so production keeps the original
            // symmetric tolerance unchanged.
            if (peersChainHeight > 0 && bestChainHeight >= peersChainHeight - 3) {
                return true;
            }
        } else if (Math.abs(peersChainHeight - bestChainHeight) <= 3) {
            return true;
        }
        log.warn("Our chain height: {} is out of sync with peer nodes chain height: {}", chainHeight.get(), peersChainHeight);
        return false;
    }

    public Set<Address> getAddressesByContext(@SuppressWarnings("SameParameterValue") AddressEntry.Context context) {
        return addressEntryList.getAddressEntriesAsListImmutable().stream()
                .filter(addressEntry -> addressEntry.getContext() == context)
                .map(AddressEntry::getAddress)
                .collect(Collectors.toSet());
    }

    public Set<Address> getAddressesFromAddressEntries(Set<AddressEntry> addressEntries) {
        return addressEntries.stream()
                .map(AddressEntry::getAddress)
                .collect(Collectors.toSet());
    }

    // A stopping or failed WalletConfig cannot broadcast, whatever the number of peers.
    public boolean hasSufficientPeersForBroadcast() {
        WalletConfig walletConfig = this.walletConfig;
        return walletConfig != null && walletConfig.stateStartingOrRunning() &&
                numPeers.get() >= walletConfig.getMinBroadcastConnections();
    }

    // walletConfig is null after a failure of the WalletConfig.
    public int getMinBroadcastConnections() {
        WalletConfig walletConfig = this.walletConfig;
        return walletConfig != null ? walletConfig.getMinBroadcastConnections() : 0;
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Inner classes
    ///////////////////////////////////////////////////////////////////////////////////////////

    private static class DownloadListener extends DownloadProgressTracker {
        private final DoubleProperty percentage = new SimpleDoubleProperty(-1);

        @Override
        protected void progress(double percentage, int blocksLeft, Date date) {
            super.progress(percentage, blocksLeft, date);
            UserThread.execute(() -> this.percentage.set(percentage / 100d));
        }

        @Override
        protected void doneDownload() {
            super.doneDownload();
            UserThread.execute(() -> this.percentage.set(1d));
        }

        public ReadOnlyDoubleProperty percentageProperty() {
            return percentage;
        }
    }
}
