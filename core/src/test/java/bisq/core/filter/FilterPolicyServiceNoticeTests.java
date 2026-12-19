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

import bisq.core.notice.NoticeEntry;
import bisq.core.payment.payload.PerfectMoneyAccountPayload;

import bisq.network.p2p.NodeAddress;

import javafx.beans.property.SimpleObjectProperty;

import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class FilterPolicyServiceNoticeTests {
    private static final String ACCOUNT_HASH =
            PaymentAccountFilterMatcher.hashValue("PERFECT_MONEY", "getAccountNr", "12345");

    private final TestNoticePolicy noticePolicy = new TestNoticePolicy();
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
                noticePolicy);

        assertTrue(policy.isNodeAddressBanned(new NodeAddress("trader.onion:9999")));
        assertTrue(policy.isOfferIdBanned("offer-id"));
        assertTrue(policy.arePeersPaymentAccountDataBanned(account("12345")));

        noticePolicy.banListApplied = false;

        assertFalse(policy.isNodeAddressBanned(new NodeAddress("trader.onion:9999")));
        assertFalse(policy.isOfferIdBanned("offer-id"));
        assertFalse(policy.arePeersPaymentAccountDataBanned(account("12345")));
        // Bans of the network, of agents and of signers do not depend on it
        assertTrue(policy.isNodeAddressBannedFromNetwork(new NodeAddress("peer.onion:9999")));
        assertEquals(List.of("mediator.onion:9999"), policy.getBannedMediators());
        assertTrue(policy.isWitnessSignerPubKeyBanned("signer"));
    }

    @Test
    void acceptedEntriesOfATradeNoticeBan() {
        FilterPolicyService policy = new FilterPolicyService(DenyList.empty(), filterManager, noticePolicy);
        assertFalse(policy.isNodeAddressBanned(new NodeAddress("trader.onion:9999")));
        assertFalse(policy.arePeersPaymentAccountDataBanned(account("12345")));

        noticePolicy.apply(NoticeEntry.Kind.TRADER, "trader.onion:9999");
        noticePolicy.bannedPaymentAccounts.add(new PaymentAccountFilter("PERFECT_MONEY", "getAccountNr", ACCOUNT_HASH));

        assertTrue(policy.isNodeAddressBanned(new NodeAddress("trader.onion:9999")));
        assertFalse(policy.isNodeAddressBanned(new NodeAddress("other.onion:9999")));
        assertTrue(policy.arePeersPaymentAccountDataBanned(account("12345")));
        assertFalse(policy.arePeersPaymentAccountDataBanned(account("54321")));
    }

    @Test
    void acceptedEntriesOfANodeNoticeBanAgents() {
        Properties properties = new Properties();
        properties.setProperty("bannedMediators", "mediator1.onion:9999");
        FilterPolicyService policy = new FilterPolicyService(DenyList.fromProperties(properties), filterManager,
                noticePolicy);

        noticePolicy.apply(NoticeEntry.Kind.MEDIATOR, "mediator2.onion:9999");
        noticePolicy.apply(NoticeEntry.Kind.REFUND_AGENT, "agent.onion:9999");

        assertEquals(List.of("mediator1.onion:9999", "mediator2.onion:9999"), policy.getBannedMediators());
        assertEquals(List.of("agent.onion:9999"), policy.getBannedRefundAgents());
    }

    @Test
    void acceptedStopsOfASoftwareNoticeStop() {
        FilterPolicyService policy = new FilterPolicyService(DenyList.empty(), filterManager, noticePolicy);
        assertFalse(policy.requireUpdateToNewVersionForTrading());
        assertFalse(policy.isDaoDisabled());
        assertFalse(policy.isBsqSwapDisabled());
        assertFalse(policy.isApiDisabled());
        assertFalse(policy.isAutoConfDisabled());

        noticePolicy.apply(NoticeEntry.Kind.TRADE_BELOW_VERSION, "99.0.0");
        noticePolicy.apply(NoticeEntry.Kind.BSQ_SWAP, "");
        noticePolicy.apply(NoticeEntry.Kind.API, "");
        noticePolicy.apply(NoticeEntry.Kind.AUTO_CONF, "");
        noticePolicy.apply(NoticeEntry.Kind.DAO_BELOW_VERSION, "99.0.0");

        assertTrue(policy.requireUpdateToNewVersionForTrading());
        assertTrue(policy.isDaoDisabled());
        assertTrue(policy.isBsqSwapDisabled());
        assertTrue(policy.isApiDisabled());
        assertTrue(policy.isAutoConfDisabled());

        noticePolicy.appliedValues.clear();
        noticePolicy.apply(NoticeEntry.Kind.DAO, "");
        assertTrue(policy.isDaoDisabled());
    }

    @Test
    void passesOnThePause() {
        FilterPolicyService policy = new FilterPolicyService(DenyList.empty(), filterManager, noticePolicy);
        assertFalse(policy.isNewTradePaused());

        noticePolicy.newTradePaused = true;

        assertTrue(policy.isNewTradePaused());
    }

    @Test
    void withLockedFundsOnlyTheFilterBansUnlessTheUserAgreedToHalt() {
        Properties properties = new Properties();
        properties.setProperty("nodeAddressesBannedFromTrading", "bundled.onion:9999");
        properties.setProperty("bannedOfferIds", "bundled-offer");
        FilterPolicyService policy = new FilterPolicyService(DenyList.fromProperties(properties), filterManager,
                noticePolicy);
        noticePolicy.apply(NoticeEntry.Kind.TRADER, "notice.onion:9999");
        noticePolicy.bannedPaymentAccounts.add(new PaymentAccountFilter("PERFECT_MONEY", "getAccountNr", ACCOUNT_HASH));
        when(filterManager.isNodeAddressBanned(new NodeAddress("filter.onion:9999"))).thenReturn(true);
        when(filterManager.isOfferIdBanned("filter-offer")).thenReturn(true);
        PerfectMoneyAccountPayload filterAccount = account("99999");
        when(filterManager.arePeersPaymentAccountDataBanned(filterAccount)).thenReturn(true);

        for (TradeFunds tradeFunds : List.of(TradeFunds.NOT_LOCKED, TradeFunds.LOCKED)) {
            assertTrue(policy.isNodeAddressBanned(new NodeAddress("bundled.onion:9999"), tradeFunds));
            assertTrue(policy.isNodeAddressBanned(new NodeAddress("notice.onion:9999"), tradeFunds));
            assertTrue(policy.isOfferIdBanned("bundled-offer", tradeFunds));
            assertTrue(policy.arePeersPaymentAccountDataBanned(account("12345"), tradeFunds));
        }

        noticePolicy.haltApplied = false;

        assertTrue(policy.isNodeAddressBanned(new NodeAddress("notice.onion:9999"), TradeFunds.NOT_LOCKED));
        assertTrue(policy.isOfferIdBanned("bundled-offer", TradeFunds.NOT_LOCKED));
        assertTrue(policy.arePeersPaymentAccountDataBanned(account("12345"), TradeFunds.NOT_LOCKED));
        assertFalse(policy.isNodeAddressBanned(new NodeAddress("bundled.onion:9999"), TradeFunds.LOCKED));
        assertFalse(policy.isNodeAddressBanned(new NodeAddress("notice.onion:9999"), TradeFunds.LOCKED));
        assertFalse(policy.isOfferIdBanned("bundled-offer", TradeFunds.LOCKED));
        assertFalse(policy.arePeersPaymentAccountDataBanned(account("12345"), TradeFunds.LOCKED));
        assertTrue(policy.isNodeAddressBanned(new NodeAddress("filter.onion:9999"), TradeFunds.LOCKED));
        assertTrue(policy.isOfferIdBanned("filter-offer", TradeFunds.LOCKED));
        assertTrue(policy.arePeersPaymentAccountDataBanned(filterAccount, TradeFunds.LOCKED));
    }

    // A trade which a ban has halted waits for the result of the mediation
    @Test
    void theResultOfAMediationIsStoppedOnlyByTheFilterWhateverTheHaltChoiceIs() {
        Properties properties = new Properties();
        properties.setProperty("nodeAddressesBannedFromTrading", "bundled.onion:9999");
        properties.setProperty("bannedOfferIds", "bundled-offer");
        FilterPolicyService policy = new FilterPolicyService(DenyList.fromProperties(properties), filterManager,
                noticePolicy);
        noticePolicy.apply(NoticeEntry.Kind.TRADER, "notice.onion:9999");
        noticePolicy.bannedPaymentAccounts.add(new PaymentAccountFilter("PERFECT_MONEY", "getAccountNr", ACCOUNT_HASH));
        when(filterManager.isNodeAddressBanned(new NodeAddress("filter.onion:9999"))).thenReturn(true);
        when(filterManager.isOfferIdBanned("filter-offer")).thenReturn(true);
        PerfectMoneyAccountPayload filterAccount = account("99999");
        when(filterManager.arePeersPaymentAccountDataBanned(filterAccount)).thenReturn(true);

        for (boolean haltApplied : new boolean[]{false, true}) {
            noticePolicy.haltApplied = haltApplied;
            TradeFunds released = TradeFunds.RELEASED_BY_MEDIATOR;
            assertFalse(policy.isNodeAddressBanned(new NodeAddress("bundled.onion:9999"), released));
            assertFalse(policy.isNodeAddressBanned(new NodeAddress("notice.onion:9999"), released));
            assertFalse(policy.isOfferIdBanned("bundled-offer", released));
            assertFalse(policy.arePeersPaymentAccountDataBanned(account("12345"), released));
            assertTrue(policy.isNodeAddressBanned(new NodeAddress("filter.onion:9999"), released));
            assertTrue(policy.isOfferIdBanned("filter-offer", released));
            assertTrue(policy.arePeersPaymentAccountDataBanned(filterAccount, released));
        }
    }

    @Test
    void aFailingListenerDoesNotKeepTheOthersFromAChange() {
        when(filterManager.filterProperty()).thenReturn(new SimpleObjectProperty<>());
        FilterPolicyService policy = new FilterPolicyService(DenyList.empty(), filterManager, noticePolicy);
        AtomicInteger changes = new AtomicInteger();
        policy.addListener(() -> {
            throw new IllegalStateException("test");
        });
        policy.addListener(changes::incrementAndGet);

        noticePolicy.changed();

        assertEquals(1, changes.get());
    }

    @Test
    void tellsListenersAboutTheFilterAndTheNotices() {
        SimpleObjectProperty<Filter> filterProperty = new SimpleObjectProperty<>();
        when(filterManager.filterProperty()).thenReturn(filterProperty);
        FilterPolicyService policy = new FilterPolicyService(DenyList.empty(), filterManager, noticePolicy);
        AtomicInteger changes = new AtomicInteger();
        policy.addListener(changes::incrementAndGet);

        filterProperty.set(mock(Filter.class));
        noticePolicy.changed();

        assertEquals(2, changes.get());
    }

    private static PerfectMoneyAccountPayload account(String accountNr) {
        PerfectMoneyAccountPayload payload = new PerfectMoneyAccountPayload("PERFECT_MONEY", "id");
        payload.setAccountNr(accountNr);
        return payload;
    }
}
