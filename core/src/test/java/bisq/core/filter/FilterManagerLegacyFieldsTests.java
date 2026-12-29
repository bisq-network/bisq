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

package bisq.core.filter;

import bisq.core.payment.payload.PaymentMethod;
import bisq.core.securityadvisory.SecurityAdvisoryPolicy;
import bisq.core.provider.PriceFeedNodeAddressProvider;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.user.User;

import bisq.network.p2p.P2PService;
import bisq.network.p2p.network.BanFilter;
import bisq.network.p2p.storage.P2PDataStorage;
import bisq.network.p2p.storage.payload.ProtectedStorageEntry;

import bisq.common.app.DevEnv;
import bisq.common.config.Config;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.Sig;

import org.bitcoinj.core.ECKey;

import org.bouncycastle.jce.provider.BouncyCastleProvider;

import java.security.PublicKey;
import java.security.Security;

import java.nio.file.Path;

import java.math.BigInteger;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.mockito.MockedStatic;
import org.mockito.Mockito;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.bitcoinj.core.Utils.HEX;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

// A filter of an older version sets fields which this version does not read. The filter is still accepted for
// its other fields, but these fields have no effect.
public class FilterManagerLegacyFieldsTests {
    static {
        Security.addProvider(new BouncyCastleProvider());
    }

    private final PublicKey ownerPublicKey = Sig.generateKeyPair().getPublic();
    private final ECKey signerKey = ECKey.fromPrivate(new BigInteger(1, HEX.decode(DevEnv.getDEV_PRIVILEGE_PRIV_KEY())));
    private final P2PService p2PService = mock(P2PService.class);
    private final P2PDataStorage p2pDataStorage = mock(P2PDataStorage.class);

    @TempDir
    Path tmpDir;

    @Test
    void bansNeitherCurrenciesNorPaymentMethods() {
        FilterManager filterManager = createFilterManagerWithLegacyFilter();
        FilterPolicyService filterPolicyService = new FilterPolicyService(DenyList.empty(), filterManager);

        assertFalse(filterPolicyService.isCurrencyBanned("USD"));
        assertFalse(filterPolicyService.isPaymentMethodBanned(PaymentMethod.getPaymentMethod(PaymentMethod.SEPA_ID)));
    }

    @Test
    void bansNoAutoConfExplorer() {
        FilterManager filterManager = createFilterManagerWithLegacyFilter();
        FilterPolicyService filterPolicyService = new FilterPolicyService(DenyList.empty(), filterManager);

        assertFalse(filterPolicyService.isAutoConfExplorerBanned("explorer.example"));
    }

    private FilterManager createFilterManagerWithLegacyFilter() {
        String signerPubKeyAsHex = HEX.encode(signerKey.getPubKey());
        try (MockedStatic<DevEnv> devEnv = Mockito.mockStatic(DevEnv.class)) {
            devEnv.when(DevEnv::getDevPrivilegePubKeys).thenReturn(List.of(signerPubKeyAsHex));

            Config config = mock(Config.class);
            doReturn(tmpDir.resolve("configFile").toFile()).when(config).getConfigFile();
            FilterManager filterManager = new FilterManager(p2PService,
                    mock(KeyRing.class),
                    mock(User.class),
                    DenyList.empty(),
                    config,
                    new NodeBanService(config, mock(PriceFeedNodeAddressProvider.class), SecurityAdvisoryPolicy.NONE),
                    mock(BanFilter.class),
                    mock(PriceFeedService.class),
                    false,
                    true,
                    true);

            Filter filter = MockFilterFactory.signFilter(createLegacyFilter(signerPubKeyAsHex), signerKey);
            Map<P2PDataStorage.ByteArray, ProtectedStorageEntry> map = new HashMap<>();
            map.put(new P2PDataStorage.ByteArray(new byte[100]),
                    MockFilterFactory.createProtectedStorageEntryForFilter(filter));
            doReturn(p2pDataStorage).when(p2PService).getP2PDataStorage();
            doReturn(map).when(p2pDataStorage).getMap();

            filterManager.onAllServicesInitialized();

            assertEquals(filter, filterManager.getFilter());
            return filterManager;
        }
    }

    // Sets the fields which this version does not read
    private Filter createLegacyFilter(String signerPubKeyAsHex) {
        List<String> bannedCurrencies = List.of("USD");
        List<String> bannedPaymentMethods = List.of(PaymentMethod.SEPA_ID);
        List<String> bannedAutoConfExplorers = List.of("explorer.example");
        boolean preventPublicBtcNetwork = true;
        boolean disableMempoolValidation = true;
        return new Filter(List.of(),
                List.of(),
                List.of(),
                bannedCurrencies,
                bannedPaymentMethods,
                List.of(),
                List.of(),
                preventPublicBtcNetwork,
                List.of(),
                false,
                "",
                "",
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                ownerPublicKey,
                signerPubKeyAsHex,
                List.of(),
                false,
                bannedAutoConfExplorers,
                List.of(),
                disableMempoolValidation,
                false,
                false,
                0,
                List.of(),
                0,
                0,
                0,
                0,
                List.of(),
                List.of(),
                List.of(),
                "uid",
                false);
    }
}
