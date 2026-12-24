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

import bisq.core.offer.Offer;
import bisq.core.payment.payload.PaymentAccountPayload;
import bisq.core.payment.payload.PaymentMethod;

import bisq.network.p2p.NodeAddress;

import javax.inject.Inject;
import javax.inject.Singleton;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

@Slf4j
@Singleton
public class FilterPolicyService {
    private final DenyList denyList;
    private final FilterManager filterManager;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private boolean listening;

    @Inject
    public FilterPolicyService(DenyList denyList, FilterManager filterManager) {
        this.denyList = denyList;
        this.filterManager = filterManager;
    }

    // Called when the network filter has changed
    public void addListener(Runnable listener) {
        if (!listening) {
            listening = true;
            filterManager.filterProperty().addListener((observable, oldValue, newValue) -> notifyListeners());
        }
        listeners.add(listener);
    }

    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    public boolean isOfferIdBanned(String offerId) {
        return denyList.getBannedOfferIds().contains(offerId) ||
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
                (denyList.getNodeAddressesBannedFromTrading().contains(nodeAddress.getFullAddress()) ||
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
                (denyList.getBannedPaymentAccounts().stream()
                        .anyMatch(bannedAccount -> PaymentAccountFilterMatcher.matches(paymentAccountPayload, bannedAccount)) ||
                        filterManager.arePeersPaymentAccountDataBanned(paymentAccountPayload));
    }

    public boolean isBsqSwapDisabled() {
        return filterManager.isBsqSwapDisabled();
    }

    public boolean isApiDisabled() {
        Filter filter = filterManager.getFilter();
        return filter != null && filter.isDisableApi();
    }

    public boolean isAutoConfDisabled() {
        Filter filter = filterManager.getFilter();
        return filter != null && filter.isDisableAutoConf();
    }

    public boolean isDaoDisabled() {
        Filter filter = filterManager.getFilter();
        return filter != null &&
                (filter.isDisableDao() || filterManager.requireUpdateToNewVersionForDAO());
    }

    public boolean requireUpdateToNewVersionForTrading() {
        return filterManager.requireUpdateToNewVersionForTrading();
    }

    public boolean isPriceInBounds(Offer offer) {
        return filterManager.isPriceInBounds(offer);
    }

    public List<String> getBannedMediators() {
        Filter filter = filterManager.getFilter();
        return merge(denyList.getBannedMediators(), filter != null ? filter.getMediators() : List.of());
    }

    public List<String> getBannedRefundAgents() {
        Filter filter = filterManager.getFilter();
        return merge(denyList.getBannedRefundAgents(), filter != null ? filter.getRefundAgents() : List.of());
    }

    private <T> List<T> merge(List<T> first, List<T> second) {
        Set<T> merged = new LinkedHashSet<>(first);
        merged.addAll(second);
        return List.copyOf(merged);
    }

    // One listener must not keep the others on the old policy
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
