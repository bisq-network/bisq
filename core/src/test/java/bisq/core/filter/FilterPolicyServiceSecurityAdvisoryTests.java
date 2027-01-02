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

import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.offer.TradeKind;
import bisq.core.payment.payload.PerfectMoneyAccountPayload;

import bisq.network.p2p.NodeAddress;

import javafx.beans.property.SimpleObjectProperty;

import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class FilterPolicyServiceSecurityAdvisoryTests {
    private static final String ACCOUNT_HASH =
            PaymentAccountFilterMatcher.hashValue("PERFECT_MONEY", "getAccountNr", "12345");

    private final TestSecurityAdvisoryPolicy securityAdvisoryPolicy = new TestSecurityAdvisoryPolicy();
    private final FilterManager filterManager = mock(FilterManager.class);

    @Test
    void theBanListAppliesToTradersOffersAndAccountsOnlyWithTheConsentOfTheUser() {
        Properties properties = new Properties();
        properties.setProperty("nodeAddressesBannedFromTrading", "trader.onion:9999");
        properties.setProperty("bannedOfferIds", "offer-id");
        properties.setProperty("bannedPaymentAccounts", "PERFECT_MONEY|getAccountNr|" + ACCOUNT_HASH);
        properties.setProperty("nodeAddressesBannedFromNetwork", "peer.onion:9999");
        properties.setProperty("bannedMediators", "mediator.onion:9999");
        properties.setProperty("bannedAccountWitnessSignerPubKeys", "signer");
        FilterPolicyService policy = new FilterPolicyService(DenyList.fromProperties(properties), filterManager,
                securityAdvisoryPolicy);

        assertTrue(policy.isNodeAddressBanned(new NodeAddress("trader.onion:9999")));
        assertTrue(policy.isOfferIdBanned("offer-id"));
        assertTrue(policy.arePeersPaymentAccountDataBanned(account("12345")));

        securityAdvisoryPolicy.banListApplied = false;

        assertFalse(policy.isNodeAddressBanned(new NodeAddress("trader.onion:9999")));
        assertFalse(policy.isOfferIdBanned("offer-id"));
        assertFalse(policy.arePeersPaymentAccountDataBanned(account("12345")));
        // Bans of the network, of agents and of signers do not depend on it
        assertTrue(policy.isNodeAddressBannedFromNetwork(new NodeAddress("peer.onion:9999")));
        assertEquals(List.of("mediator.onion:9999"), policy.getBannedMediators());
        assertTrue(policy.isWitnessSignerPubKeyBanned("signer"));
    }

    @Test
    void acceptedEntriesOfATradeSecurityAdvisoryBan() {
        FilterPolicyService policy = new FilterPolicyService(DenyList.empty(), filterManager, securityAdvisoryPolicy);
        assertFalse(policy.isNodeAddressBanned(new NodeAddress("trader.onion:9999")));
        assertFalse(policy.arePeersPaymentAccountDataBanned(account("12345")));

        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.TRADER, "trader.onion:9999");
        securityAdvisoryPolicy.bannedPaymentAccounts.add(new PaymentAccountFilter("PERFECT_MONEY", "getAccountNr", ACCOUNT_HASH));

        assertTrue(policy.isNodeAddressBanned(new NodeAddress("trader.onion:9999")));
        assertFalse(policy.isNodeAddressBanned(new NodeAddress("other.onion:9999")));
        assertTrue(policy.arePeersPaymentAccountDataBanned(account("12345")));
        assertFalse(policy.arePeersPaymentAccountDataBanned(account("54321")));
    }

    @Test
    void acceptedEntriesOfANodeSecurityAdvisoryBanAgents() {
        Properties properties = new Properties();
        properties.setProperty("bannedMediators", "mediator1.onion:9999");
        FilterPolicyService policy = new FilterPolicyService(DenyList.fromProperties(properties), filterManager,
                securityAdvisoryPolicy);

        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.MEDIATOR, "mediator2.onion:9999");
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.REFUND_AGENT, "agent.onion:9999");

        assertEquals(List.of("mediator1.onion:9999", "mediator2.onion:9999"), policy.getBannedMediators());
        assertEquals(List.of("agent.onion:9999"), policy.getBannedRefundAgents());
        assertTrue(policy.isMediatorBanned(new NodeAddress("mediator1.onion:9999")));
        assertTrue(policy.isMediatorBanned(new NodeAddress("mediator2.onion:9999")));
        assertFalse(policy.isMediatorBanned(new NodeAddress("agent.onion:9999")));
        assertTrue(policy.isRefundAgentBanned(new NodeAddress("agent.onion:9999")));
        assertFalse(policy.isRefundAgentBanned(new NodeAddress("mediator2.onion:9999")));
        assertFalse(policy.isMediatorBanned(null));
        assertFalse(policy.isRefundAgentBanned(null));
    }

    @Test
    void acceptedStopsOfASoftwareSecurityAdvisoryStop() {
        FilterPolicyService policy = new FilterPolicyService(DenyList.empty(), filterManager, securityAdvisoryPolicy);
        assertFalse(policy.isTradingDisabled());
        assertFalse(policy.isDaoDisabled());
        assertFalse(policy.isBsqSwapDisabled());
        assertFalse(policy.isApiDisabled());
        assertFalse(policy.isAutoConfDisabled());

        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, "99.0.0");
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.BSQ_SWAP, "");
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.API, "");
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.AUTO_CONF, "");
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.DAO_BELOW_VERSION, "99.0.0");

        assertTrue(policy.isTradingDisabled());
        assertTrue(policy.isDaoDisabled());
        assertTrue(policy.isBsqSwapDisabled());
        assertTrue(policy.isApiDisabled());
        assertTrue(policy.isAutoConfDisabled());

        securityAdvisoryPolicy.appliedValues.clear();
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.DAO, "");
        assertTrue(policy.isDaoDisabled());
    }

    // Both stop the same, but an update ends only the one below a version
    @Test
    void tradingStopsBelowAVersionOrOnAllVersions() {
        FilterPolicyService policy = new FilterPolicyService(DenyList.empty(), filterManager, securityAdvisoryPolicy);
        assertFalse(policy.isTradingDisabledOnAllVersions());

        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION, "99.0.0");
        assertTrue(policy.isTradingDisabled());
        assertFalse(policy.isTradingDisabledOnAllVersions());

        securityAdvisoryPolicy.appliedValues.clear();
        securityAdvisoryPolicy.apply(SecurityAdvisoryEntry.Kind.TRADING, "");
        assertTrue(policy.isTradingDisabled());
        assertTrue(policy.isTradingDisabledOnAllVersions());
        assertFalse(policy.isDaoDisabled());
    }

    @Test
    void passesOnThePause() {
        FilterPolicyService policy = new FilterPolicyService(DenyList.empty(), filterManager, securityAdvisoryPolicy);
        assertFalse(policy.isNewTradePaused(TradeKind.XMR));

        securityAdvisoryPolicy.pausedTrades = Set.of(TradeKind.XMR);

        assertTrue(policy.isNewTradePaused(TradeKind.XMR));
        assertFalse(policy.isNewTradePaused(TradeKind.OTHER));
    }

    @Test
    void aFailingListenerDoesNotKeepTheOthersFromAChange() {
        when(filterManager.filterProperty()).thenReturn(new SimpleObjectProperty<>());
        FilterPolicyService policy = new FilterPolicyService(DenyList.empty(), filterManager, securityAdvisoryPolicy);
        AtomicInteger changes = new AtomicInteger();
        policy.addListener(() -> {
            throw new IllegalStateException("test");
        });
        policy.addListener(changes::incrementAndGet);

        securityAdvisoryPolicy.changed();

        assertEquals(1, changes.get());
    }

    @Test
    void tellsListenersAboutTheFilterAndTheSecurityAdvisories() {
        SimpleObjectProperty<Filter> filterProperty = new SimpleObjectProperty<>();
        when(filterManager.filterProperty()).thenReturn(filterProperty);
        FilterPolicyService policy = new FilterPolicyService(DenyList.empty(), filterManager, securityAdvisoryPolicy);
        AtomicInteger changes = new AtomicInteger();
        policy.addListener(changes::incrementAndGet);

        filterProperty.set(mock(Filter.class));
        securityAdvisoryPolicy.changed();

        assertEquals(2, changes.get());
    }

    private static PerfectMoneyAccountPayload account(String accountNr) {
        PerfectMoneyAccountPayload payload = new PerfectMoneyAccountPayload("PERFECT_MONEY", "id");
        payload.setAccountNr(accountNr);
        return payload;
    }
}
