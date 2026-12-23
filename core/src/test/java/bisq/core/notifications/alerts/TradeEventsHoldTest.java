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

package bisq.core.notifications.alerts;

import bisq.core.locale.Res;
import bisq.core.notifications.MobileNotificationService;
import bisq.core.trade.TradeManager;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.bisq_v1.Contract;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;

import bisq.common.crypto.Encryption;
import bisq.common.crypto.KeyRing;
import bisq.common.crypto.PubKeyRing;
import bisq.common.crypto.Sig;

import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.FXCollections;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TradeEventsHoldTest {
    private PubKeyRing buyerPubKeyRing;
    private MobileNotificationService mobileNotificationService;
    private Trade trade;
    private ProcessModel processModel;
    private SimpleObjectProperty<Trade.Phase> phaseProperty;
    private SimpleBooleanProperty sellerAccountScreened;

    @BeforeEach
    void setUp() {
        Res.setup();
        buyerPubKeyRing = new PubKeyRing(Sig.generateKeyPair().getPublic(), Encryption.generateKeyPair().getPublic());
        KeyRing keyRing = mock(KeyRing.class);
        when(keyRing.getPubKeyRing()).thenReturn(buyerPubKeyRing);
        mobileNotificationService = mock(MobileNotificationService.class);
        trade = mock(Trade.class);
        processModel = mock(ProcessModel.class);
        phaseProperty = new SimpleObjectProperty<>(Trade.Phase.DEPOSIT_PUBLISHED);
        sellerAccountScreened = new SimpleBooleanProperty(false);
        Contract contract = mock(Contract.class);
        when(contract.getBuyerPubKeyRing()).thenReturn(buyerPubKeyRing);
        when(trade.getContract()).thenReturn(contract);
        when(trade.getShortId()).thenReturn("12345678");
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.statePhaseProperty()).thenReturn(phaseProperty);
        when(trade.getTradePhase()).thenAnswer(invocation -> phaseProperty.get());
        when(processModel.sellerPaymentAccountScreenedProperty()).thenReturn(sellerAccountScreened);
        when(processModel.isSellerPaymentAccountScreened()).thenAnswer(invocation -> sellerAccountScreened.get());

        TradeManager tradeManager = mock(TradeManager.class);
        when(tradeManager.getObservableList()).thenReturn(FXCollections.observableArrayList(trade));
        new TradeEvents(tradeManager, keyRing, mobileNotificationService).onAllServicesInitialized();
    }

    @Test
    void suppressesBuyerDepositConfirmedAlertWhileTradeIsOnHold() throws Exception {
        sellerAccountScreened.set(true);
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.NOTICE_WAITS));

        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);

        verify(mobileNotificationService, never()).sendMessage(any());
    }

    @Test
    void sendsBuyerDepositConfirmedAlertWhenSellerAccountScreenedBeforeDepositConfirms() throws Exception {
        when(trade.getHold()).thenReturn(Optional.empty());

        sellerAccountScreened.set(true);
        verify(mobileNotificationService, never()).sendMessage(any());

        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);

        verify(mobileNotificationService, times(1)).sendMessage(any());
    }

    @Test
    void suppressesBuyerAlertWhenDepositConfirmsBeforeBannedSellerAccountArrives() throws Exception {
        when(trade.getHold()).thenReturn(Optional.empty());

        // Deposit confirms before DepositTxAndDelayedPayoutTxMessage arrives and runs ApplyFilter
        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);
        verify(mobileNotificationService, never()).sendMessage(any());

        // ApplyFilter rejects the banned seller account: trade fails and screening never completes
        when(trade.hasFailed()).thenReturn(true);
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.BANNED));
        verify(mobileNotificationService, never()).sendMessage(any());
    }

    @Test
    void sendsOneBuyerAlertWhenDepositConfirmsBeforeAllowedSellerAccountCompletesScreening() throws Exception {
        when(trade.getHold()).thenReturn(Optional.empty());

        phaseProperty.set(Trade.Phase.DEPOSIT_CONFIRMED);
        verify(mobileNotificationService, never()).sendMessage(any());

        sellerAccountScreened.set(true);

        verify(mobileNotificationService, times(1)).sendMessage(any());
    }
}
