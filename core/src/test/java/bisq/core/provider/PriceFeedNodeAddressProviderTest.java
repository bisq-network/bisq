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

package bisq.core.provider;

import bisq.core.filter.DenyList;
import bisq.core.provider.fee.FeeService;
import bisq.core.provider.price.PriceFeedService;
import bisq.core.user.Preferences;

import bisq.common.config.Config;

import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;

public class PriceFeedNodeAddressProviderTest {
    @Test
    void appliesDenyListPriceRelayNodesAtStartupAndAfterFilterClear() {
        Properties properties = new Properties();
        properties.setProperty("bannedPriceRelayNodes", "foo");
        DenyList denyList = DenyList.fromProperties(properties);

        PriceFeedNodeAddressProvider provider = new PriceFeedNodeAddressProvider(new Config(),
                List.of("foo.onion", "bar.onion"),
                false,
                denyList);

        assertEquals("http://bar.onion/", provider.getBaseUrl());
        assertEquals(List.of("foo"), provider.getBannedNodes());

        provider.applyBannedNodes(null);

        assertEquals("http://bar.onion/", provider.getBaseUrl());
        assertEquals(List.of("foo"), provider.getBannedNodes());
    }

    @Test
    void keepsLocalPriceRelayNodeBansWhenNetworkFilterIgnored() {
        Properties properties = new Properties();
        properties.setProperty("bannedPriceRelayNodes", "bar");
        DenyList denyList = DenyList.fromProperties(properties);

        PriceFeedNodeAddressProvider provider = new PriceFeedNodeAddressProvider(
                new Config("--ignoreNetworkFilter=true", "--bannedPriceRelayNodes=foo"),
                List.of("foo.onion", "bar.onion", "baz.onion"),
                false,
                denyList);

        assertEquals("http://baz.onion/", provider.getBaseUrl());
        assertEquals(List.of("bar", "foo"), provider.getBannedNodes());
    }

    @Test
    void excludesHttpsPriceRelayNodesMatchingSecurityAdvisoryBanEntries() {
        DenyList denyList = DenyList.fromProperties(new Properties());
        PriceFeedNodeAddressProvider provider = new PriceFeedNodeAddressProvider(
                new Config(),
                List.of("https://relay.example/", "http://backup.onion/"),
                false,
                denyList);

        provider.applyBannedNodes(List.of("relay.example"));

        assertEquals("http://backup.onion/", provider.getBaseUrl());
        // Rotate past list length to verify the banned HTTPS relay was removed rather than merely skipped once
        provider.selectNextProviderBaseUrl();
        assertEquals("http://backup.onion/", provider.getBaseUrl());
        provider.selectNextProviderBaseUrl();
        assertEquals("http://backup.onion/", provider.getBaseUrl());
    }

    @Test
    void excludesMixedCaseConfiguredPriceRelayBansSymmetrically() {
        DenyList denyList = DenyList.fromProperties(new Properties());
        PriceFeedNodeAddressProvider provider = new PriceFeedNodeAddressProvider(
                new Config("--ignoreNetworkFilter=true", "--bannedPriceRelayNodes=Relay.Example:8443"),
                List.of("HTTPS://Relay.Example:8443/", "http://backup.onion/"),
                false,
                denyList);

        assertEquals("http://backup.onion/", provider.getBaseUrl());
        provider.selectNextProviderBaseUrl();
        assertEquals("http://backup.onion/", provider.getBaseUrl());
    }

    @Test
    void retainsSoleConfiguredHttpsRelayAndAllDefaultRelaysWhenSecurityAdvisoryBansExhaustList() {
        DenyList denyList = DenyList.fromProperties(new Properties());
        Config soleRelayConfig = new Config("--bannedPriceRelayNodes=relay.example");
        PriceFeedNodeAddressProvider soleProvider = new PriceFeedNodeAddressProvider(
                soleRelayConfig,
                List.of("https://relay.example/"),
                false,
                denyList);

        // Rule 5 of security-advisory-effects.md: avoid accepted price relays unless no other one is left
        assertEquals("https://relay.example/", soleProvider.getBaseUrl());
        assertDoesNotThrow(() -> new PriceFeedService(
                new PriceHttpClient(null, false, true),
                mock(FeeService.class),
                soleProvider,
                mock(Preferences.class)));

        // Banning all three default relays also falls back instead of producing an empty startup URL
        String allDefaults = "ro7nv73awqs3ga2qtqeqawrjpbxwarsazznszvr6whv7tes5ehffopid," +
                "runbtcpn7gmbj5rgqeyfyvepqokrijem6rbw7o5wgqbguimuoxrmcdyd," +
                "bsqprcgpyw7z337btcbjxvvtmud4mr6k552piui4xq62qdeqej2cgryd";
        PriceFeedNodeAddressProvider allDefaultsProvider = new PriceFeedNodeAddressProvider(
                new Config("--bannedPriceRelayNodes=" + allDefaults),
                List.of(),
                false,
                denyList);
        assertFalse(allDefaultsProvider.getBaseUrl().isEmpty());
        assertDoesNotThrow(() -> new PriceFeedService(
                new PriceHttpClient(null, false, false),
                mock(FeeService.class),
                allDefaultsProvider,
                mock(Preferences.class)));

        // Release deny list bans still apply even if they exhaust all configured providers,
        // and PriceFeedService startup must not throw on an empty baseUrl
        Properties denyProps = new Properties();
        denyProps.setProperty("bannedPriceRelayNodes", "relay.example");
        DenyList blockingDenyList = DenyList.fromProperties(denyProps);
        PriceFeedNodeAddressProvider denyExhausted = new PriceFeedNodeAddressProvider(
                new Config(),
                List.of("https://relay.example/"),
                false,
                blockingDenyList);
        assertEquals("", denyExhausted.getBaseUrl());
        assertDoesNotThrow(() -> new PriceFeedService(
                new PriceHttpClient(null, false, true),
                mock(FeeService.class),
                denyExhausted,
                mock(Preferences.class)));
    }

    @Test
    void doesNotFallBackToARelayOfTheDenyList() {
        Properties properties = new Properties();
        properties.setProperty("bannedPriceRelayNodes", "denied");
        PriceFeedNodeAddressProvider provider = new PriceFeedNodeAddressProvider(new Config(),
                List.of("denied.onion", "banned.onion"),
                false,
                DenyList.fromProperties(properties));

        // No relay is left, so the node keeps the one of the security advisory
        provider.applyBannedNodes(List.of("banned"));

        assertEquals("http://banned.onion/", provider.getBaseUrl());
        provider.selectNextProviderBaseUrl();
        assertEquals("http://banned.onion/", provider.getBaseUrl());
    }
}
