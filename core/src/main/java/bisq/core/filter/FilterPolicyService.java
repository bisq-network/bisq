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

import bisq.core.notice.NoticeDecisionService;
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticePolicy;
import bisq.core.offer.Offer;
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
 * it, and the entries of the notices which the user has accepted. See
 * docs/specifications/application/notice-effects.md.
 */
@Slf4j
@Singleton
public class FilterPolicyService {
    private final DenyList denyList;
    private final FilterManager filterManager;
    private final NoticePolicy noticePolicy;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private boolean listening;

    @Inject
    public FilterPolicyService(DenyList denyList,
                               FilterManager filterManager,
                               NoticeDecisionService noticeDecisionService) {
        this(denyList, filterManager, (NoticePolicy) noticeDecisionService);
    }

    @VisibleForTesting
    public FilterPolicyService(DenyList denyList, FilterManager filterManager) {
        this(denyList, filterManager, NoticePolicy.NONE);
    }

    @VisibleForTesting
    public FilterPolicyService(DenyList denyList, FilterManager filterManager, NoticePolicy noticePolicy) {
        this.denyList = denyList;
        this.filterManager = filterManager;
        this.noticePolicy = noticePolicy;
    }

    // Called when the filter, a notice or a decision about notices has changed
    public void addListener(Runnable listener) {
        if (!listening) {
            listening = true;
            filterManager.filterProperty().addListener((observable, oldValue, newValue) -> notifyListeners());
            noticePolicy.addListener(this::notifyListeners);
        }
        listeners.add(listener);
    }

    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    // The ban list of the release applies to traders, offers and payment accounts only if the user agrees
    public boolean isOfferIdBanned(String offerId) {
        return (noticePolicy.isBanListApplied() && denyList.getBannedOfferIds().contains(offerId)) ||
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
                ((noticePolicy.isBanListApplied() &&
                        denyList.getNodeAddressesBannedFromTrading().contains(nodeAddress.getFullAddress())) ||
                        noticePolicy.getAppliedValues(NoticeEntry.Kind.TRADER).contains(nodeAddress.getFullAddress()) ||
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
                ((noticePolicy.isBanListApplied() && matchesAny(paymentAccountPayload, denyList.getBannedPaymentAccounts())) ||
                        matchesAny(paymentAccountPayload, noticePolicy.getBannedPaymentAccounts()) ||
                        filterManager.arePeersPaymentAccountDataBanned(paymentAccountPayload));
    }

    // A ban halts a trade whose funds are locked until a dispute. Only the bans of the network filter do so without the
    // consent of the user, see docs/specifications/application/notice-effects.md
    public boolean isNodeAddressBanned(NodeAddress nodeAddress, TradeFunds tradeFunds) {
        return isStoppedOnlyByFilter(tradeFunds) ?
                nodeAddress != null && filterManager.isNodeAddressBanned(nodeAddress) :
                isNodeAddressBanned(nodeAddress);
    }

    public boolean isOfferIdBanned(String offerId, TradeFunds tradeFunds) {
        return isStoppedOnlyByFilter(tradeFunds) ? filterManager.isOfferIdBanned(offerId) : isOfferIdBanned(offerId);
    }

    public boolean arePeersPaymentAccountDataBanned(@Nullable PaymentAccountPayload paymentAccountPayload,
                                                    TradeFunds tradeFunds) {
        return isStoppedOnlyByFilter(tradeFunds) ?
                paymentAccountPayload != null && filterManager.arePeersPaymentAccountDataBanned(paymentAccountPayload) :
                arePeersPaymentAccountDataBanned(paymentAccountPayload);
    }

    private boolean isStoppedOnlyByFilter(TradeFunds tradeFunds) {
        return switch (tradeFunds) {
            case NOT_LOCKED -> false;
            case LOCKED -> !noticePolicy.isHaltApplied();
            case RELEASED_BY_MEDIATOR -> true;
        };
    }

    private static boolean matchesAny(PaymentAccountPayload paymentAccountPayload,
                                      List<PaymentAccountFilter> bannedAccounts) {
        return bannedAccounts.stream()
                .anyMatch(bannedAccount -> PaymentAccountFilterMatcher.matches(paymentAccountPayload, bannedAccount));
    }

    public boolean isBsqSwapDisabled() {
        return filterManager.isBsqSwapDisabled() || noticePolicy.isApplied(NoticeEntry.Kind.BSQ_SWAP);
    }

    public boolean isApiDisabled() {
        Filter filter = filterManager.getFilter();
        return (filter != null && filter.isDisableApi()) || noticePolicy.isApplied(NoticeEntry.Kind.API);
    }

    public boolean isAutoConfDisabled() {
        Filter filter = filterManager.getFilter();
        return (filter != null && filter.isDisableAutoConf()) || noticePolicy.isApplied(NoticeEntry.Kind.AUTO_CONF);
    }

    public boolean isDaoDisabled() {
        Filter filter = filterManager.getFilter();
        return (filter != null && (filter.isDisableDao() || filterManager.requireUpdateToNewVersionForDAO())) ||
                noticePolicy.isApplied(NoticeEntry.Kind.DAO) ||
                noticePolicy.isApplied(NoticeEntry.Kind.DAO_BELOW_VERSION);
    }

    public boolean requireUpdateToNewVersionForTrading() {
        return filterManager.requireUpdateToNewVersionForTrading() ||
                noticePolicy.isApplied(NoticeEntry.Kind.TRADE_BELOW_VERSION);
    }

    // While a notice waits for an answer, if the user has chosen to pause until then
    public boolean isNewTradePaused() {
        return noticePolicy.isNewTradePaused();
    }

    public boolean isPriceInBounds(Offer offer) {
        return filterManager.isPriceInBounds(offer);
    }

    public List<String> getBannedMediators() {
        Filter filter = filterManager.getFilter();
        return merge(denyList.getBannedMediators(),
                filter != null ? filter.getMediators() : List.of(),
                noticePolicy.getAppliedValues(NoticeEntry.Kind.MEDIATOR));
    }

    public List<String> getBannedRefundAgents() {
        Filter filter = filterManager.getFilter();
        return merge(denyList.getBannedRefundAgents(),
                filter != null ? filter.getRefundAgents() : List.of(),
                noticePolicy.getAppliedValues(NoticeEntry.Kind.REFUND_AGENT));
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
