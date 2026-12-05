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

package bisq.core.provider.mempool;

import bisq.core.provider.MempoolHttpClient;
import bisq.core.user.Preferences;

import bisq.network.Socks5ProxyProvider;

import bisq.common.util.Utilities;

import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.common.util.concurrent.SettableFuture;

import java.io.IOException;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;

import lombok.extern.slf4j.Slf4j;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import static com.google.common.base.Preconditions.checkNotNull;

@Slf4j
public class MempoolRequest {
    private static final ListeningExecutorService executorService = Utilities.getListeningExecutorService("MempoolRequest", 3, 5, 10 * 60);
    private final List<String> txBroadcastServices = new ArrayList<>();
    private final MempoolHttpClient mempoolHttpClient;
    // The provider of the last request. The http client keeps its former base URL if it refuses a provider.
    @Nullable
    private String serviceAddress;

    public MempoolRequest(Preferences preferences,
                          Socks5ProxyProvider socks5ProxyProvider,
                          boolean allowLanForHttpRequests,
                          boolean allowClearnetHttpRequests) {
        this.txBroadcastServices.addAll(preferences.getDefaultTxBroadcastServices());
        this.mempoolHttpClient = new MempoolHttpClient(socks5ProxyProvider, allowLanForHttpRequests, allowClearnetHttpRequests);
    }

    public void getTxStatus(SettableFuture<String> mempoolServiceCallback, String txId) {
        selectRandomService();
        ListenableFuture<String> future = executorService.submit(() -> {
            Thread.currentThread().setName("MempoolRequest @ " + mempoolHttpClient.getBaseUrl());
            log.info("Making http request for information on txId: {}", txId);
            return mempoolHttpClient.getTxDetails(txId);
        });

        Futures.addCallback(future, new FutureCallback<>() {
            public void onSuccess(String mempoolData) {
                log.info("Received mempoolData of [{}] from provider", mempoolData);
                mempoolServiceCallback.set(mempoolData);
            }

            public void onFailure(@NotNull Throwable throwable) {
                if (!mempoolServiceCallback.setException(throwable)) {
                    // In case the setException returns false we need to cancel the future.
                    mempoolServiceCallback.cancel(true);
                }
            }
        }, MoreExecutors.directExecutor());
    }


    public CompletableFuture<String> requestTxAsHex(String txId) {
        selectRandomService();
        return mempoolHttpClient.requestTxAsHex(txId);
    }

    public CompletableFuture<String> requestTxDetails(String txId) {
        selectRandomService();
        return CompletableFuture.supplyAsync(() -> {
            Thread.currentThread().setName("MempoolRequest @ " + mempoolHttpClient.getBaseUrl());
            log.info("Making http request for information on txId: {}", txId);
            try {
                return mempoolHttpClient.getTxDetails(txId);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }, executorService);
    }

    public boolean switchToAnotherProvider() {
        txBroadcastServices.remove(serviceAddress);
        return txBroadcastServices.size() > 0;
    }

    private void selectRandomService() {
        serviceAddress = getRandomServiceAddress(txBroadcastServices);
        mempoolHttpClient.setBaseUrl(serviceAddress);
    }

    @Nullable
    private static String getRandomServiceAddress(List<String> txBroadcastServices) {
        List<String> list = checkNotNull(txBroadcastServices);
        return !list.isEmpty() ? list.get(new Random().nextInt(list.size())) : null;
    }
}
