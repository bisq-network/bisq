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

package bisq.core.trade.model.bisq_v1;

import bisq.core.btc.wallet.BtcWalletService;
import bisq.core.filter.FilterPolicyService;
import bisq.core.locale.Res;
import bisq.core.offer.Offer;
import bisq.core.offer.OfferMaker;
import bisq.core.proto.CoreProtoResolver;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;

import bisq.common.crypto.Encryption;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.Sig;

import org.bitcoinj.core.Coin;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.natpryce.makeiteasy.MakeItEasy.a;
import static com.natpryce.makeiteasy.MakeItEasy.make;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

class TradeHoldPeriodTest {
    private final FilterPolicyService filterPolicyService = mock(FilterPolicyService.class);
    private Trade trade;

    @BeforeEach
    void setUp() {
        Res.setup();
        Provider provider = mock(Provider.class);
        when(provider.getFilterPolicyService()).thenReturn(filterPolicyService);
        trade = newTrade();
        trade.getProcessModel().applyTransient(provider, mock(TradeManager.class), trade.getOffer());
    }

    @Test
    void recordsEachHoldWithItsReason() {
        assertFalse(trade.recordHold(500));

        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);
        assertTrue(trade.recordHold(1000));
        assertFalse(trade.recordHold(1500));

        when(filterPolicyService.isTradingDisabled()).thenReturn(true);
        assertTrue(trade.recordHold(2000));
        when(filterPolicyService.isTradingDisabled()).thenReturn(false);
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(false);
        // The clock was set back
        assertTrue(trade.recordHold(1800));
        assertFalse(trade.recordHold(3000));

        assertEquals(List.of(new TradeHoldPeriod(TradeHold.SECURITY_ADVISORY_WAITS.name(), 1000, 2000),
                new TradeHoldPeriod(TradeHold.UPDATE_REQUIRED.name(), 2000, 2000)), trade.getHoldPeriods());
    }

    // The update ends the hold only once the stop on all versions has ended
    @Test
    void recordsAStopOnAllVersionsBeforeARequiredUpdate() {
        when(filterPolicyService.isTradingDisabled()).thenReturn(true);
        trade.recordHold(1000);
        when(filterPolicyService.isTradingDisabledOnAllVersions()).thenReturn(true);
        trade.recordHold(2000);
        when(filterPolicyService.isTradingDisabledOnAllVersions()).thenReturn(false);
        trade.recordHold(3000);

        assertEquals(List.of(TradeHold.UPDATE_REQUIRED.name(), TradeHold.TRADING_STOPPED.name(), TradeHold.UPDATE_REQUIRED.name()),
                trade.getHoldPeriods().stream().map(TradeHoldPeriod::reason).toList());
    }

    @Test
    void thePayoutEndsTheRecord() {
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);
        trade.recordHold(1000);

        trade.setState(Trade.State.SELLER_RECEIVED_FIAT_PAYMENT_INITIATED_MSG);
        assertTrue(trade.getHoldPeriods().get(0).isOngoing());

        trade.setState(Trade.State.SELLER_PUBLISHED_PAYOUT_TX);
        assertFalse(trade.getHoldPeriods().get(0).isOngoing());
    }

    @Test
    void aRestartKeepsTheRecord() {
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(true);
        trade.recordHold(1000);
        protobuf.Trade proto = ((protobuf.Tradable) trade.toProtoMessage()).getSellerAsMakerTrade().getTrade();

        Trade restored = Trade.fromProto(newTrade(), proto, mock(CoreProtoResolver.class));
        assertEquals(trade.getHoldPeriods(), restored.getHoldPeriods());

        // The hold has ended while the application was not running
        when(filterPolicyService.isNewTradePaused(any())).thenReturn(false);
        restored.getProcessModel().applyTransient(trade.getProcessModel().getProvider(), mock(TradeManager.class),
                restored.getOffer());
        assertTrue(restored.recordHold(5000));
        assertEquals(List.of(new TradeHoldPeriod(TradeHold.SECURITY_ADVISORY_WAITS.name(), 1000, 5000)),
                restored.getHoldPeriods());
    }

    static Trade newTrade() {
        ProcessModel processModel = new ProcessModel("offer-id", "account-id",
                new PubKeyRing(Sig.generateKeyPair().getPublic(), Encryption.generateKeyPair().getPublic()));
        Offer offer = spy(make(a(OfferMaker.Offer)));
        doReturn(protobuf.Offer.getDefaultInstance()).when(offer).toProtoMessage();
        return new SellerAsMakerTrade(offer,
                Coin.valueOf(1_000),
                Coin.valueOf(100),
                true,
                null,
                null,
                null,
                mock(BtcWalletService.class),
                processModel,
                "uid");
    }
}
