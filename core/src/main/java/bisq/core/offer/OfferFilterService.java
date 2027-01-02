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

package bisq.core.offer;

import bisq.core.account.witness.AccountAgeWitnessService;
import bisq.core.btc.wallet.Restrictions;
import bisq.core.filter.FilterPolicyService;
import bisq.core.offer.availability.AvailabilityResult;
import bisq.core.payment.PaymentAccount;
import bisq.core.payment.PaymentAccountUtil;
import bisq.core.user.Preferences;
import bisq.core.user.User;

import bisq.network.utils.Utils;

import bisq.common.app.Version;
import bisq.common.crypto.PubKeyRing;
import bisq.common.util.Utilities;

import org.bitcoinj.core.Coin;

import javax.inject.Inject;
import javax.inject.Singleton;

import com.google.common.annotations.VisibleForTesting;

import javafx.collections.SetChangeListener;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Nullable;

@Slf4j
@Singleton
public class OfferFilterService {
    private final User user;
    private final Preferences preferences;
    private final FilterPolicyService filterPolicyService;
    private final AccountAgeWitnessService accountAgeWitnessService;
    private final Map<String, Boolean> insufficientCounterpartyTradeLimitCache = new HashMap<>();
    private final Map<String, Boolean> myInsufficientTradeLimitCache = new HashMap<>();
    // Makers whose last answer to one of our availability requests was USER_IGNORED, by the key of
    // their offers, with the time of that answer. Only the maker's node can publish offers with that
    // key, and the answer counts only if it is signed with it, so an entry closes the offers of the
    // node that answered. A maker's ignore list is private to the maker, so this answer is the only
    // way to know that all offers of the maker are closed to us. Entries expire, so a maker who
    // removed us from the list is asked again; an AVAILABLE answer removes the entry at once. The
    // API reads it on its own threads.
    private final Map<PubKeyRing, Long> makersIgnoringUs = new ConcurrentHashMap<>();
    public static final long MAKER_IGNORES_US_TTL_MS = TimeUnit.HOURS.toMillis(1);

    @Inject
    public OfferFilterService(User user,
                              Preferences preferences,
                              FilterPolicyService filterPolicyService,
                              AccountAgeWitnessService accountAgeWitnessService) {
        this.user = user;
        this.preferences = preferences;
        this.filterPolicyService = filterPolicyService;
        this.accountAgeWitnessService = accountAgeWitnessService;

        if (user != null) {
            // If our accounts have changed we reset our myInsufficientTradeLimitCache as it depends on account data
            user.getPaymentAccountsAsObservable().addListener((SetChangeListener<PaymentAccount>) c ->
                    myInsufficientTradeLimitCache.clear());
        }
    }

    public enum Result {
        VALID(true),
        API_DISABLED,
        HAS_NO_PAYMENT_ACCOUNT_VALID_FOR_OFFER,
        HAS_NOT_SAME_PROTOCOL_VERSION,
        HAS_INVALID_SECURITY_DEPOSIT,
        HAS_EXCESSIVE_SECURITY_DEPOSIT,
        IS_IGNORED,
        IS_IGNORED_BY_MAKER,
        IS_OFFER_BANNED,
        IS_CURRENCY_BANNED,
        IS_PAYMENT_METHOD_BANNED,
        IS_NODE_ADDRESS_BANNED,
        IS_TRADING_STOPPED,
        REQUIRE_UPDATE_TO_NEW_VERSION,
        NEW_TRADES_PAUSED,
        IS_INSUFFICIENT_COUNTERPARTY_TRADE_LIMIT,
        IS_MY_INSUFFICIENT_TRADE_LIMIT,
        IS_BSQ_SWAP_DISABLED,
        HIDE_BSQ_SWAPS_DUE_DAO_DEACTIVATED;

        @Getter
        private final boolean isValid;

        Result(boolean isValid) {
            this.isValid = isValid;
        }

        Result() {
            this(false);
        }
    }

    // Called when stops, pauses or bans have changed, which the results of isAdmittableToOfferBook and canTakeOffer
    // depend on
    public void addPolicyListener(Runnable listener) {
        filterPolicyService.addListener(listener);
    }

    public void removePolicyListener(Runnable listener) {
        filterPolicyService.removeListener(listener);
    }

    // The offers of the network which the offer book of a node holds, see
    // docs/specifications/offer/offer-book-admission.md
    public boolean isAdmittableToOfferBook(Offer offer) {
        if (!filterPolicyService.isPriceInBounds(offer)) {
            return false;
        }
        Coin amount = offer.getAmount();
        Coin minAmount = offer.getMinAmount();
        if (amount == null || !amount.isPositive() ||
                minAmount == null || !minAmount.isPositive() ||
                minAmount.isGreaterThan(amount)) {
            return false;
        }
        if (OfferUtil.doesOfferAmountExceedTradeLimit(offer)) {
            return false;
        }
        if (!offer.isUseMarketBasedPrice() && (offer.getVolume() == null || offer.getMinVolume() == null)) {
            return false;
        }
        if (filterPolicyService.isOfferIdBanned(offer.getId()) ||
                filterPolicyService.isNodeAddressBanned(offer.getMakerNodeAddress())) {
            return false;
        }
        return !OfferRestrictions.requiresNodeAddressUpdate() ||
                Utils.isV3Address(offer.getMakerNodeAddress().getHostName());
    }

    public Result canTakeOffer(Offer offer, boolean isTakerApiUser) {
        if (isTakerApiUser && filterPolicyService.isApiDisabled()) {
            return Result.API_DISABLED;
        }
        if (isBsqSwapDisabled(offer)) {
            return Result.IS_BSQ_SWAP_DISABLED;
        }
        if (!isAnyPaymentAccountValidForOffer(offer)) {
            return Result.HAS_NO_PAYMENT_ACCOUNT_VALID_FOR_OFFER;
        }
        if (!hasSameProtocolVersion(offer)) {
            return Result.HAS_NOT_SAME_PROTOCOL_VERSION;
        }
        if (isIgnored(offer)) {
            return Result.IS_IGNORED;
        }
        if (isOfferBanned(offer)) {
            return Result.IS_OFFER_BANNED;
        }
        if (isCurrencyBanned(offer)) {
            return Result.IS_CURRENCY_BANNED;
        }
        if (isPaymentMethodBanned(offer)) {
            return Result.IS_PAYMENT_METHOD_BANNED;
        }
        if (isNodeAddressBanned(offer)) {
            return Result.IS_NODE_ADDRESS_BANNED;
        }
        if (hasInsufficientSecurityDeposit(offer)) {
            return Result.HAS_INVALID_SECURITY_DEPOSIT;
        }
        if (OfferRestrictions.hasExcessiveSecurityDeposit(offer)) {
            return Result.HAS_EXCESSIVE_SECURITY_DEPOSIT;
        }
        if (filterPolicyService.isTradingDisabledOnAllVersions()) {
            return Result.IS_TRADING_STOPPED;
        }
        if (filterPolicyService.isTradingDisabled()) {
            return Result.REQUIRE_UPDATE_TO_NEW_VERSION;
        }
        if (filterPolicyService.isNewTradePaused(TradeKind.of(offer))) {
            return Result.NEW_TRADES_PAUSED;
        }
        return checkMakerAndTradeLimits(offer);
    }

    // A pause takes precedence in the refusal shown to the user, but leaves the account filter unchanged.
    public boolean matchesMyAccounts(Offer offer) {
        Result result = canTakeOffer(offer, false);
        return result == Result.NEW_TRADES_PAUSED ? checkMakerAndTradeLimits(offer).isValid() : result.isValid();
    }

    private Result checkMakerAndTradeLimits(Offer offer) {
        // No other payment account helps while the maker ignores us.
        if (isIgnoredByMaker(offer)) {
            return Result.IS_IGNORED_BY_MAKER;
        }
        if (isInsufficientCounterpartyTradeLimit(offer)) {
            return Result.IS_INSUFFICIENT_COUNTERPARTY_TRADE_LIMIT;
        }
        if (isMyInsufficientTradeLimit(offer)) {
            return Result.IS_MY_INSUFFICIENT_TRADE_LIMIT;
        }

        return Result.VALID;
    }

    // A maker with a modified client can publish an offer with a dust security deposit, so the taker would lock its
    // trade amount and deposit against a peer with no stake (a free option for the maker, or the taker's funds locked
    // until the delayed payout tx time lock). An honest offer bounds both deposits to at least MIN_SECURITY_DEPOSIT
    // (CreateOfferService.getBoundedBuyerSecurityDeposit), so a value below that floor is not a legitimate offer. BSQ
    // swap offers have no security deposit. This is the minimum floor only; the percentage-of-amount bound is not
    // checked here.
    public boolean hasInsufficientSecurityDeposit(Offer offer) {
        if (offer.isBsqSwapOffer()) {
            return false;
        }
        return offer.getBuyerSecurityDeposit().isLessThan(Restrictions.getMinBuyerSecurityDepositAsCoin()) ||
                offer.getSellerSecurityDeposit().isLessThan(Restrictions.getMinSellerSecurityDepositAsCoin());
    }

    public boolean isAnyPaymentAccountValidForOffer(Offer offer) {
        return user.getPaymentAccounts() != null &&
                PaymentAccountUtil.isAnyPaymentAccountValidForOffer(offer, user.getPaymentAccounts());
    }

    public boolean hasSameProtocolVersion(Offer offer) {
        return offer.getProtocolVersion() == Version.TRADE_PROTOCOL_VERSION;
    }

    public boolean isIgnored(Offer offer) {
        return preferences.getIgnoreTradersList().stream()
                .anyMatch(i -> i.equals(offer.getMakerNodeAddress().getFullAddress()));
    }

    public boolean isIgnoredByMaker(Offer offer) {
        PubKeyRing maker = offer.getPubKeyRing();
        Long since = makersIgnoringUs.get(maker);
        if (since == null)
            return false;
        if (now() - since > MAKER_IGNORES_US_TTL_MS) {
            if (makersIgnoringUs.remove(maker, since))
                log.info("Offers of maker {} are open to us again, as their refusal is older than {} minutes",
                        offer.getMakerNodeAddress(), TimeUnit.MILLISECONDS.toMinutes(MAKER_IGNORES_US_TTL_MS));
            return false;
        }
        return true;
    }

    // The maker's answer to one of our availability requests. Only USER_IGNORED closes the
    // maker and only AVAILABLE reopens them; every other answer is about that one request.
    public void onAvailabilityAnswer(Offer offer, @Nullable AvailabilityResult result) {
        if (result == null)
            return;
        PubKeyRing maker = offer.getPubKeyRing();
        if (result == AvailabilityResult.USER_IGNORED) {
            makersIgnoringUs.put(maker, now());
            log.info("Maker {} has us on their ignore list (offer {}). Their offers are closed to us for {} minutes",
                    offer.getMakerNodeAddress(), offer.getId(),
                    TimeUnit.MILLISECONDS.toMinutes(MAKER_IGNORES_US_TTL_MS));
        } else if (result == AvailabilityResult.AVAILABLE && makersIgnoringUs.remove(maker) != null) {
            log.info("Maker {} answered available (offer {}). Their offers are open to us again",
                    offer.getMakerNodeAddress(), offer.getId());
        }
    }

    @VisibleForTesting
    protected long now() {
        return System.currentTimeMillis();
    }

    public boolean isOfferBanned(Offer offer) {
        return filterPolicyService.isOfferIdBanned(offer.getId());
    }

    public boolean isCurrencyBanned(Offer offer) {
        return filterPolicyService.isCurrencyBanned(offer.getCurrencyCode());
    }

    public boolean isPaymentMethodBanned(Offer offer) {
        return filterPolicyService.isPaymentMethodBanned(offer.getPaymentMethod());
    }

    public boolean isNodeAddressBanned(Offer offer) {
        return filterPolicyService.isNodeAddressBanned(offer.getMakerNodeAddress());
    }

    public boolean isBsqSwapDisabled(Offer offer) {
        return offer.isBsqSwapOffer() && filterPolicyService.isBsqSwapDisabled();
    }

    // This call is a bit expensive so we cache results
    public boolean isInsufficientCounterpartyTradeLimit(Offer offer) {
        String cacheKey = tradeLimitCacheKey(offer);
        if (insufficientCounterpartyTradeLimitCache.containsKey(cacheKey)) {
            return insufficientCounterpartyTradeLimitCache.get(cacheKey);
        }

        // The age of the maker's account cannot lower the trade limit of a stablecoin payment method, as it has no
        // chargeback risk. Requiring the maker's witness would only block the offers of a new account until its
        // witness has reached us. The trade itself still verifies the witness of the revealed account.
        boolean result = offer.isFiatOffer() &&
                !offer.getPaymentMethod().isStableCoin() &&
                !accountAgeWitnessService.verifyPeersTradeAmount(offer, offer.getAmount(),
                        errorMessage -> {
                        });
        insufficientCounterpartyTradeLimitCache.put(cacheKey, result);
        return result;
    }

    // The offer ID is chosen by the maker and the P2P storage keys offers by payload hash, so anyone can publish an
    // offer with the ID of another maker's offer. Keyed by ID, such a decoy would poison the cache and make the real
    // offer show as insufficient on every node that saw the decoy. We key the cache by the offer payload hash instead.
    private static String tradeLimitCacheKey(Offer offer) {
        return Utilities.encodeToHex(offer.getOfferPayloadBase().getHash());
    }

    // This call is a bit expensive so we cache results
    public boolean isMyInsufficientTradeLimit(Offer offer) {
        String cacheKey = tradeLimitCacheKey(offer);
        if (myInsufficientTradeLimitCache.containsKey(cacheKey)) {
            return myInsufficientTradeLimitCache.get(cacheKey);
        }

        Optional<PaymentAccount> accountOptional = PaymentAccountUtil.getMostMaturePaymentAccountForOffer(offer,
                user.getPaymentAccounts(),
                accountAgeWitnessService);
        long myTradeLimit = accountOptional
                .map(paymentAccount -> accountAgeWitnessService.getMyTradeLimit(paymentAccount,
                        offer.getCurrencyCode(), offer.getMirroredDirection()))
                .orElse(0L);
        long offerMinAmount = offer.getMinAmount().value;
        log.debug("isInsufficientTradeLimit accountOptional={}, myTradeLimit={}, offerMinAmount={}, ",
                accountOptional.isPresent() ? accountOptional.get().getAccountName() : "null",
                Coin.valueOf(myTradeLimit).toFriendlyString(),
                Coin.valueOf(offerMinAmount).toFriendlyString());
        boolean result = accountOptional.isPresent() && myTradeLimit < offerMinAmount;
        myInsufficientTradeLimitCache.put(cacheKey, result);
        return result;
    }

    public void resetTradeLimitCache() {
        myInsufficientTradeLimitCache.clear();
    }
}
