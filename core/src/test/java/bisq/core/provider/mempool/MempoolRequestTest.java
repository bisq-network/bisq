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

import bisq.core.user.Preferences;

import bisq.network.Socks5ProxyProvider;
import bisq.network.http.UrlSafetyChecker;

import com.google.common.util.concurrent.SettableFuture;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MempoolRequestTest {
    private static final String TX_ID = "00".repeat(32);

    // A caller asks one provider after the other until none is left. A provider which the http client refuses
    // never becomes the base URL of the client, so the request has to know by itself which one it has selected.
    @Test
    void aRefusedProviderIsNotSelectedAgain() {
        Preferences preferences = mock(Preferences.class);
        when(preferences.getDefaultTxBroadcastServices()).thenReturn(List.of("not-a-url", "not-a-url-either"));
        MempoolRequest request = new MempoolRequest(preferences, mock(Socks5ProxyProvider.class), false, false);

        assertThrows(UrlSafetyChecker.InvalidUrlException.class,
                () -> request.getTxStatus(SettableFuture.create(), TX_ID));
        assertTrue(request.switchToAnotherProvider());

        assertThrows(UrlSafetyChecker.InvalidUrlException.class,
                () -> request.getTxStatus(SettableFuture.create(), TX_ID));
        assertFalse(request.switchToAnotherProvider());
    }
}
