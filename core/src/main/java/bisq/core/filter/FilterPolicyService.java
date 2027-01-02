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

import bisq.core.securityadvisory.SecurityAdvisoryDecisionService;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryPolicy;
import bisq.core.offer.Offer;
import bisq.core.offer.TradeKind;
import bisq.core.payment.payload.PaymentAccountPayload;
import bisq.core.payment.payload.PaymentMethod;

import bisq.network.p2p.NodeAddress;

import javax.inject.Inject;
import javax.inject.Singleton;

import com.google.common.annotations.VisibleForTesting;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

/**
 * What the node bans and stops: the deny list of the release, the network filter as long as a release still applies
 * it, and the entries of the security advisories which the user has accepted. See
 * docs/specifications/application/security-advisory-effects.md.
 */
@Slf4j
@Singleton
public class FilterPolicyService {
    private final DenyList denyList;
    private final FilterManager filterManager;
    private final SecurityAdvisoryPolicy securityAdvisoryPolicy;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private boolean listening;

    @Inject
    public FilterPolicyService(DenyList denyList,
                               FilterManager filterManager,
                               SecurityAdvisoryDecisionService securityAdvisoryDecisionService) {
        this(denyList, filterManager, (SecurityAdvisoryPolicy) securityAdvisoryDecisionService);
    }

    @VisibleForTesting
    public FilterPolicyService(DenyList denyList, FilterManager filterManager) {
        this(denyList, filterManager, SecurityAdvisoryPolicy.NONE);
    }

    @VisibleForTesting
    public FilterPolicyService(DenyList denyList, FilterManager filterManager, SecurityAdvisoryPolicy securityAdvisoryPolicy) {
        this.denyList = denyList;
        this.filterManager = filterManager;
        this.securityAdvisoryPolicy = securityAdvisoryPolicy;
    }

    // Called when the filter, a security advisory or a decision about security advisories has changed
    public void addListener(Runnable listener) {
        if (!listening) {
            listening = true;
            filterManager.filterProperty().addListener((observable, oldValue, newValue) -> notifyListeners());
            securityAdvisoryPolicy.addListener(this::notifyListeners);
        }
        listeners.add(listener);
    }

    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    // The ban list of the release applies to traders, offers and payment accounts only if the user agrees
    public boolean isOfferIdBanned(String offerId) {
        return (securityAdvisoryPolicy.isBanListApplied() && denyList.getBannedOfferIds().contains(offerId)) ||
                filterManager.isOfferIdBanned(offerId);
    }

    // Which currencies and payment methods can be traded is decided by a release, so the bans come from the deny list
    // only. The fields of the network filter are kept for older versions.
    public boolean isCurrencyBanned(String currencyCode) {
        return denyList.getBannedCurrencies().contains(currencyCode);
    }

    public boolean isPaymentMethodBanned(PaymentMethod paymentMethod) {
        return paymentMethod != null && denyList.getBannedPaymentMethods().contains(paymentMethod.getId());
    }

    public boolean isNodeAddressBanned(NodeAddress nodeAddress) {
        return nodeAddress != null &&
                ((securityAdvisoryPolicy.isBanListApplied() &&
                        denyList.getNodeAddressesBannedFromTrading().contains(nodeAddress.getFullAddress())) ||
                        securityAdvisoryPolicy.getAppliedValues(SecurityAdvisoryEntry.Kind.TRADER).contains(nodeAddress.getFullAddress()) ||
                        filterManager.isNodeAddressBanned(nodeAddress));
    }

    public boolean isNodeAddressBannedFromNetwork(NodeAddress nodeAddress) {
        return nodeAddress != null &&
                (denyList.getNodeAddressesBannedFromNetwork().contains(nodeAddress.getFullAddress()) ||
                        filterManager.isNodeAddressBannedFromNetwork(nodeAddress));
    }

    public boolean isAutoConfExplorerBanned(String address) {
        return denyList.getBannedAutoConfExplorers().contains(address);
    }

    public boolean isWitnessSignerPubKeyBanned(String witnessSignerPubKeyAsHex) {
        return denyList.getBannedAccountWitnessSignerPubKeys().contains(witnessSignerPubKeyAsHex) ||
                filterManager.isWitnessSignerPubKeyBanned(witnessSignerPubKeyAsHex);
    }

    public boolean arePeersPaymentAccountDataBanned(@Nullable PaymentAccountPayload paymentAccountPayload) {
        return paymentAccountPayload != null &&
                ((securityAdvisoryPolicy.isBanListApplied() && matchesAny(paymentAccountPayload, denyList.getBannedPaymentAccounts())) ||
                        matchesAny(paymentAccountPayload, securityAdvisoryPolicy.getBannedPaymentAccounts()) ||
                        filterManager.arePeersPaymentAccountDataBanned(paymentAccountPayload));
    }

    private static boolean matchesAny(PaymentAccountPayload paymentAccountPayload,
                                      List<PaymentAccountFilter> bannedAccounts) {
        return bannedAccounts.stream()
                .anyMatch(bannedAccount -> PaymentAccountFilterMatcher.matches(paymentAccountPayload, bannedAccount));
    }

    public boolean isBsqSwapDisabled() {
        return filterManager.isBsqSwapDisabled() || securityAdvisoryPolicy.isApplied(SecurityAdvisoryEntry.Kind.BSQ_SWAP);
    }

    public boolean isApiDisabled() {
        Filter filter = filterManager.getFilter();
        return (filter != null && filter.isDisableApi()) || securityAdvisoryPolicy.isApplied(SecurityAdvisoryEntry.Kind.API);
    }

    public boolean isAutoConfDisabled() {
        Filter filter = filterManager.getFilter();
        return (filter != null && filter.isDisableAutoConf()) || securityAdvisoryPolicy.isApplied(SecurityAdvisoryEntry.Kind.AUTO_CONF);
    }

    public boolean isDaoDisabled() {
        Filter filter = filterManager.getFilter();
        return (filter != null && (filter.isDisableDao() || filterManager.requireUpdateToNewVersionForDAO())) ||
                securityAdvisoryPolicy.isApplied(SecurityAdvisoryEntry.Kind.DAO) ||
                securityAdvisoryPolicy.isApplied(SecurityAdvisoryEntry.Kind.DAO_BELOW_VERSION);
    }

    public boolean isTradingDisabled() {
        return isTradingDisabledOnAllVersions() ||
                filterManager.requireUpdateToNewVersionForTrading() ||
                securityAdvisoryPolicy.isApplied(SecurityAdvisoryEntry.Kind.TRADE_BELOW_VERSION);
    }

    // An update does not help then, so the node must not ask for one
    public boolean isTradingDisabledOnAllVersions() {
        return securityAdvisoryPolicy.isApplied(SecurityAdvisoryEntry.Kind.TRADING);
    }

    // While a security advisory which concerns the trade waits for an answer
    public boolean isNewTradePaused(TradeKind tradeKind) {
        return securityAdvisoryPolicy.getPausedTrades().contains(tradeKind);
    }

    public boolean isPriceInBounds(Offer offer) {
        return filterManager.isPriceInBounds(offer);
    }

    public List<String> getBannedMediators() {
        Filter filter = filterManager.getFilter();
        return merge(denyList.getBannedMediators(),
                filter != null ? filter.getMediators() : List.of(),
                securityAdvisoryPolicy.getAppliedValues(SecurityAdvisoryEntry.Kind.MEDIATOR));
    }

    public boolean isMediatorBanned(@Nullable NodeAddress nodeAddress) {
        return nodeAddress != null && getBannedMediators().contains(nodeAddress.getFullAddress());
    }

    public List<String> getBannedRefundAgents() {
        Filter filter = filterManager.getFilter();
        return merge(denyList.getBannedRefundAgents(),
                filter != null ? filter.getRefundAgents() : List.of(),
                securityAdvisoryPolicy.getAppliedValues(SecurityAdvisoryEntry.Kind.REFUND_AGENT));
    }

    public boolean isRefundAgentBanned(@Nullable NodeAddress nodeAddress) {
        return nodeAddress != null && getBannedRefundAgents().contains(nodeAddress.getFullAddress());
    }

    @SafeVarargs
    private static <T> List<T> merge(List<T>... lists) {
        Set<T> merged = new LinkedHashSet<>();
        for (List<T> list : lists) {
            merged.addAll(list);
        }
        return List.copyOf(merged);
    }

    // One listener must not keep the others, such as the stop of the DAO, on the old policy
    private void notifyListeners() {
        listeners.forEach(listener -> {
            try {
                listener.run();
            } catch (RuntimeException e) {
                log.error("Applying a change of the bans and stops failed", e);
            }
        });
    }
}
