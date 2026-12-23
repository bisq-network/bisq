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
import bisq.core.payment.payload.PerfectMoneyAccountPayload;

import bisq.network.p2p.NodeAddress;

import javafx.beans.property.SimpleObjectProperty;

import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class FilterPolicyServiceTests {
    @SuppressWarnings("deprecation")
    @Test
    void bansWhenDenyListBansAndNoNetworkFilterBans() {
        Properties properties = new Properties();
        properties.setProperty("bannedCurrencies", "KYD");
        properties.setProperty("bannedPaymentMethods", "VENMO");
        properties.setProperty("nodeAddressesBannedFromTrading", "peer.onion:9999");
        properties.setProperty("bannedAutoConfExplorers", "explorer.example");
        DenyList denyList = DenyList.fromProperties(properties);
        FilterManager filterManager = mock(FilterManager.class);
        FilterPolicyService filterPolicyService = new FilterPolicyService(denyList, filterManager);

        assertTrue(filterPolicyService.isCurrencyBanned("KYD"));
        assertTrue(filterPolicyService.isPaymentMethodBanned(PaymentMethod.VENMO));
        assertTrue(filterPolicyService.isNodeAddressBanned(new NodeAddress("peer.onion:9999")));
        assertTrue(filterPolicyService.isAutoConfExplorerBanned("explorer.example"));
    }

    @Test
    void bansOfferIdsAndPaymentAccountsOfTheDenyList() {
        Properties properties = new Properties();
        properties.setProperty("bannedOfferIds", "offer-id");
        properties.setProperty("bannedPaymentAccounts", "PERFECT_MONEY|getAccountNr|" +
                PaymentAccountFilterMatcher.hashValue("PERFECT_MONEY", "getAccountNr", "12345"));
        FilterPolicyService filterPolicyService = new FilterPolicyService(DenyList.fromProperties(properties),
                mock(FilterManager.class));
        PerfectMoneyAccountPayload payload = new PerfectMoneyAccountPayload("PERFECT_MONEY", "id");
        payload.setAccountNr("12345");

        assertTrue(filterPolicyService.isOfferIdBanned("offer-id"));
        assertFalse(filterPolicyService.isOfferIdBanned("other-offer-id"));
        assertTrue(filterPolicyService.arePeersPaymentAccountDataBanned(payload));

        payload.setAccountNr("54321");

        assertFalse(filterPolicyService.arePeersPaymentAccountDataBanned(payload));
    }

    @Test
    void bansWhenNetworkFilterBansAndDenyListDoesNot() {
        DenyList denyList = DenyList.empty();
        FilterManager filterManager = mock(FilterManager.class);
        PerfectMoneyAccountPayload payload = new PerfectMoneyAccountPayload("PERFECT_MONEY", "id");
        when(filterManager.isOfferIdBanned("offer-id")).thenReturn(true);
        when(filterManager.arePeersPaymentAccountDataBanned(payload)).thenReturn(true);
        FilterPolicyService filterPolicyService = new FilterPolicyService(denyList, filterManager);

        assertTrue(filterPolicyService.isOfferIdBanned("offer-id"));
        assertTrue(filterPolicyService.arePeersPaymentAccountDataBanned(payload));
    }

    @Test
    void doesNotBanWhenNeitherSourceBans() {
        DenyList denyList = DenyList.empty();
        FilterPolicyService filterPolicyService = new FilterPolicyService(denyList, mock(FilterManager.class));

        assertFalse(filterPolicyService.isCurrencyBanned("USD"));
        assertFalse(filterPolicyService.isOfferIdBanned("offer-id"));
        assertFalse(filterPolicyService.arePeersPaymentAccountDataBanned(
                new PerfectMoneyAccountPayload("PERFECT_MONEY", "id")));
        assertFalse(filterPolicyService.arePeersPaymentAccountDataBanned(null));
    }

    @Test
    void requiresUpdateForTradingOnlyWhenNetworkFilterRequiresIt() {
        FilterManager filterManager = mock(FilterManager.class);
        FilterPolicyService filterPolicyService = new FilterPolicyService(DenyList.empty(), filterManager);

        assertFalse(filterPolicyService.requireUpdateToNewVersionForTrading());

        when(filterManager.requireUpdateToNewVersionForTrading()).thenReturn(true);

        assertTrue(filterPolicyService.requireUpdateToNewVersionForTrading());
    }

    @Test
    void notifiesListenersWhenNetworkFilterChanges() {
        SimpleObjectProperty<Filter> filterProperty = new SimpleObjectProperty<>();
        FilterManager filterManager = mock(FilterManager.class);
        when(filterManager.filterProperty()).thenReturn(filterProperty);
        FilterPolicyService filterPolicyService = new FilterPolicyService(DenyList.empty(), filterManager);
        AtomicInteger changes = new AtomicInteger();
        Runnable listener = changes::incrementAndGet;
        filterPolicyService.addListener(listener);

        filterProperty.set(mock(Filter.class));
        assertEquals(1, changes.get());

        filterPolicyService.removeListener(listener);
        filterProperty.set(mock(Filter.class));
        assertEquals(1, changes.get());
    }

    @Test
    void aFailingListenerDoesNotKeepOtherListenersFromBeingCalled() {
        SimpleObjectProperty<Filter> filterProperty = new SimpleObjectProperty<>();
        FilterManager filterManager = mock(FilterManager.class);
        when(filterManager.filterProperty()).thenReturn(filterProperty);
        FilterPolicyService filterPolicyService = new FilterPolicyService(DenyList.empty(), filterManager);
        AtomicInteger changes = new AtomicInteger();
        filterPolicyService.addListener(() -> {
            throw new IllegalStateException("test");
        });
        filterPolicyService.addListener(changes::incrementAndGet);

        filterProperty.set(mock(Filter.class));

        assertEquals(1, changes.get());
    }
}
