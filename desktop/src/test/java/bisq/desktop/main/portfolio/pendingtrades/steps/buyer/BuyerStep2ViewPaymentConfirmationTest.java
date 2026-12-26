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

package bisq.desktop.main.portfolio.pendingtrades.steps.buyer;

import bisq.desktop.main.overlays.popups.Popup;
import bisq.desktop.main.portfolio.pendingtrades.PendingTradesDataModel;
import bisq.desktop.main.portfolio.pendingtrades.PendingTradesViewModel;

import bisq.core.locale.Res;
import bisq.core.offer.Offer;
import bisq.core.payment.payload.PaymentAccountPayload;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.trade.bisq_v1.TradeHold;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.protocol.Provider;
import bisq.core.trade.protocol.bisq_v1.model.ProcessModel;
import bisq.core.user.DontShowAgainLookup;
import bisq.core.user.Preferences;

import bisq.common.Timer;
import bisq.common.UserThread;
import bisq.common.handlers.ErrorMessageHandler;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;



import com.sun.javafx.perf.PerformanceTracker;
import com.sun.javafx.tk.Toolkit;

/**
 * A retry of the payment confirmation leaves the state of the trade as it is, for example while the message was sent
 * and the seller has not acknowledged it. The view must offer the next retry after its timeout also without a change
 * of the state.
 */
class BuyerStep2ViewPaymentConfirmationTest {
    private MockedStatic<Toolkit> toolkit;
    private MockedStatic<UserThread> userThread;
    private MockedConstruction<Popup> popups;
    private final List<Runnable> timeouts = new ArrayList<>();
    private final List<Timer> timers = new ArrayList<>();
    private BuyerStep2View view;
    private Trade trade;
    private ProcessModel processModel;
    private PendingTradesDataModel dataModel;
    private PendingTradesViewModel model;

    @BeforeEach
    void setUp() throws Exception {
        Res.setup();
        // Exercise the real view methods without constructing controls or displaying windows.
        toolkit = mockStatic(Toolkit.class);
        Toolkit headlessToolkit = mock(Toolkit.class);
        toolkit.when(Toolkit::getToolkit).thenReturn(headlessToolkit);
        when(headlessToolkit.getPerformanceTracker()).thenReturn(mock(PerformanceTracker.class));
        userThread = mockStatic(UserThread.class);
        userThread.when(() -> UserThread.runAfter(any(Runnable.class), anyLong())).thenAnswer(call -> {
            timeouts.add(call.getArgument(0));
            Timer timer = mock(Timer.class);
            timers.add(timer);
            return timer;
        });
        popups = mockConstruction(Popup.class, withSettings().defaultAnswer(RETURNS_SELF));

        view = mock(BuyerStep2View.class, CALLS_REAL_METHODS);
        // The status shows on controls, which need a running toolkit
        doNothing().when(view).showStatus(anyBoolean(), anyString());
        trade = mock(Trade.class);
        processModel = mock(ProcessModel.class);
        when(trade.getProcessModel()).thenReturn(processModel);
        when(trade.isPaymentDue()).thenCallRealMethod();
        when(trade.getDisputeState()).thenReturn(Trade.DisputeState.NO_DISPUTE);
        when(processModel.getProvider()).thenReturn(mock(Provider.class));
        when(processModel.isSellerPaymentAccountScreened()).thenReturn(true);
        dataModel = mock(PendingTradesDataModel.class);
        model = mock(PendingTradesViewModel.class);
        setField(model, "dataModel", dataModel);
        setField(view, "model", model);
        setField(view, "trade", trade);
    }

    @AfterEach
    void tearDown() {
        if (popups != null)
            popups.close();
        if (userThread != null)
            userThread.close();
        if (toolkit != null)
            toolkit.close();
    }

    @Test
    void aConfirmationOffersTheNextRetryAfterTheTimeout() throws Exception {
        confirmPaymentStarted();

        verify(dataModel).onPaymentStarted(eq(trade), any(), any());
        verify(view).showStatus(true, Res.get("shared.sendingConfirmation"));
        userThread.verify(() -> UserThread.runAfter(any(Runnable.class), eq(10L)));
        assertEquals(1, timeouts.size());

        timeouts.get(0).run();

        verify(view).showStatus(false, Res.get("shared.sendingConfirmationAgain"));
    }

    @Test
    void aRetryReplacesTheTimeoutOfTheEarlierConfirmation() throws Exception {
        confirmPaymentStarted();
        confirmPaymentStarted();

        assertEquals(2, timers.size());
        verify(timers.get(0)).stop();
        verify(timers.get(1), never()).stop();
        verify(dataModel, times(2)).onPaymentStarted(eq(trade), any(), any());
    }

    @Test
    void aRefusedConfirmationOffersNoRetry() throws Exception {
        doAnswer(call -> {
            call.<ErrorMessageHandler>getArgument(2).handleErrorMessage("refused");
            return null;
        }).when(dataModel).onPaymentStarted(eq(trade), any(), any());

        confirmPaymentStarted();

        verify(timers.get(0)).stop();
        verify(view).showStatus(false, "");
        assertEquals(1, popups.constructed().size());
        verify(popups.constructed().get(0)).warning(Res.get("popup.warning.sendMsgFailed"));
    }

    @Test
    void aConfirmationRefusedByAHoldShowsTheReason() throws Exception {
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.NOTICE_WAITS));
        doAnswer(call -> {
            call.<ErrorMessageHandler>getArgument(2).handleErrorMessage("refused");
            return null;
        }).when(dataModel).onPaymentStarted(eq(trade), any(), any());

        confirmPaymentStarted();

        verify(popups.constructed().get(0)).warning(Res.get("trade.hold.NOTICE_WAITS"));
    }

    // The panel next to the step shows this text in the second half of the trade period
    @Test
    void theInfoPanelDoesNotUrgeToPayDuringAHold() {
        Offer offer = mock(Offer.class);
        when(offer.getPaymentMethod()).thenReturn(PaymentMethod.SEPA);
        when(offer.getCurrencyCode()).thenReturn("EUR");
        when(trade.getOffer()).thenReturn(offer);
        when(model.getDateForOpenDispute()).thenReturn("tomorrow");

        when(trade.getHold()).thenReturn(Optional.of(TradeHold.NOTICE_WAITS));
        assertEquals(Res.get("trade.hold.NOTICE_WAITS"), view.getFirstHalfOverWarnText());

        when(trade.getHold()).thenReturn(Optional.empty());
        assertEquals(Res.get("portfolio.pending.step2_buyer.warn", "EUR", "tomorrow"), view.getFirstHalfOverWarnText());
    }

    // The popup asks the user to send the payment
    @Test
    void thePaymentPopupWaitsForTheEndOfAHold() {
        doNothing().when(view).showPopup();
        when(trade.isDepositConfirmed()).thenReturn(true);
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.NOTICE_WAITS));

        view.showPaymentPopupUnlessOnHold();
        view.showPaymentPopupAfterHold();
        verify(view, never()).showPopup();

        when(trade.getHold()).thenReturn(Optional.empty());
        view.showPaymentPopupAfterHold();
        view.showPaymentPopupAfterHold();
        verify(view).showPopup();
    }

    // The mediator or arbitrator decides then how the trade goes on
    @Test
    void thePaymentPopupDoesNotShowInADispute() {
        doNothing().when(view).showPopup();
        when(trade.isDepositConfirmed()).thenReturn(true);
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.BANNED));
        view.showPaymentPopupUnlessOnHold();
        when(trade.getDisputeState()).thenReturn(Trade.DisputeState.MEDIATION_REQUESTED);

        when(trade.getHold()).thenReturn(Optional.empty());
        view.showPaymentPopupAfterHold();

        verify(view, never()).showPopup();
    }

    // The form of a view which was created before the account of the seller arrived has no payment details
    @Test
    void aViewWithoutTheAccountOfTheSellerIsReplacedWhenTheAccountIsScreened() throws Exception {
        AtomicInteger reloads = new AtomicInteger();
        view.setReloadHandler(reloads::incrementAndGet);
        doNothing().when(view).showPopup();
        when(trade.isDepositConfirmed()).thenReturn(true);
        when(trade.getHold()).thenReturn(Optional.empty());
        setField(view, "isPaymentPopupHeld", true);
        setField(view, "isSellersAccountMissing", true);
        when(dataModel.getSellersPaymentAccountPayload()).thenReturn(mock(PaymentAccountPayload.class));

        view.onSellersAccountScreened();

        // The new view asks the user to pay
        assertEquals(1, reloads.get());
        verify(view, never()).showPopup();
    }

    // Without this distinction, a new view would replace itself again and again
    @ParameterizedTest
    @CsvSource({"true, false", "false, true"})
    void aViewWhichANewOneWouldNotChangeStays(boolean isMissingInTheView, boolean isAccountKnown) throws Exception {
        AtomicInteger reloads = new AtomicInteger();
        view.setReloadHandler(reloads::incrementAndGet);
        doNothing().when(view).showPopup();
        when(trade.isDepositConfirmed()).thenReturn(true);
        when(trade.getHold()).thenReturn(Optional.empty());
        setField(view, "isPaymentPopupHeld", true);
        setField(view, "isSellersAccountMissing", isMissingInTheView);
        when(dataModel.getSellersPaymentAccountPayload())
                .thenReturn(isAccountKnown ? mock(PaymentAccountPayload.class) : null);

        view.onSellersAccountScreened();

        assertEquals(0, reloads.get());
        verify(view).showPopup();
    }

    @Test
    void aQueuedPaymentPopupIsSuppressedIfAHoldStartsBeforeDisplay() {
        AtomicBoolean displayed = new AtomicBoolean();
        AtomicBoolean suppressed = new AtomicBoolean();
        AtomicBoolean finished = new AtomicBoolean();
        when(trade.isDepositConfirmed()).thenReturn(true);
        when(trade.isFiatSent()).thenReturn(false);
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.NOTICE_WAITS));
        BuyerStep2View.PaymentPopup popup = new BuyerStep2View.PaymentPopup(
                view::isPaymentPromptAllowed,
                () -> displayed.set(true),
                p -> suppressed.set(true),
                p -> finished.set(true));

        popup.onReadyForDisplay();

        assertFalse(displayed.get());
        assertFalse(popup.wasDisplayed());
        assertTrue(suppressed.get());
        assertTrue(finished.get());
        assertTrue(popup.getIsHiddenProperty().get());
    }

    @Test
    void paymentPopupIsWithheldForUnscreenedFailedOrUninitializedTradeAndShowsOnceHealthy() {
        doNothing().when(view).showPopup();
        when(trade.isDepositConfirmed()).thenReturn(true);
        when(trade.isFiatSent()).thenReturn(false);
        when(trade.getHold()).thenReturn(Optional.empty());

        // 1. Unscreened seller account
        when(processModel.isSellerPaymentAccountScreened()).thenReturn(false);
        view.showPaymentPopupUnlessOnHold();
        verify(view, never()).showPopup();

        // 2. Trade fails while waiting (or hold ends while trade still has an error)
        when(processModel.isSellerPaymentAccountScreened()).thenReturn(true);
        when(trade.hasFailed()).thenReturn(true);
        view.showPaymentPopupAfterHold();
        verify(view, never()).showPopup();

        // 3. Failure while queued suppresses display via real isPaymentPromptAllowed predicate
        AtomicBoolean displayed = new AtomicBoolean();
        AtomicBoolean suppressed = new AtomicBoolean();
        BuyerStep2View.PaymentPopup queued = new BuyerStep2View.PaymentPopup(
                view::isPaymentPromptAllowed,
                () -> displayed.set(true),
                p -> suppressed.set(true),
                p -> {});
        queued.onReadyForDisplay();
        assertFalse(displayed.get());
        assertTrue(suppressed.get());

        // 4. Restored before policy/provider initialization
        when(trade.hasFailed()).thenReturn(false);
        when(processModel.getProvider()).thenReturn(null);
        view.showPaymentPopupUnlessOnHold();
        verify(view, never()).showPopup();

        // Once initialized, screened, healthy, and unheld, popup displays once
        when(processModel.getProvider()).thenReturn(mock(Provider.class));
        view.showPaymentPopupAfterHold();
        view.showPaymentPopupAfterHold();
        verify(view, times(1)).showPopup();
    }

    @Test
    void discardingADisplayedPaymentPopupForHoldResetsDontShowAgainAndRequeuesAfterHold() throws Exception {
        Preferences preferences = mock(Preferences.class);
        DontShowAgainLookup.setPreferences(preferences);
        when(trade.getId()).thenReturn("trade-1");
        when(trade.isDepositConfirmed()).thenReturn(true);
        when(trade.isFiatSent()).thenReturn(false);
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.NOTICE_WAITS));

        BuyerStep2View.PaymentPopup popup = mock(BuyerStep2View.PaymentPopup.class);
        when(popup.wasDisplayed()).thenReturn(true);
        setField(view, "paymentPopup", popup);
        doNothing().when(view).showPopup();

        view.discardPaymentPopupForHold();

        verify(popup).discard();
        verify(preferences).dontShowAgain("startPaymenttrade-1", false);
        // The user can leave the step before the hold ends
        verify(dataModel).onPaymentPopupHeld(trade);

        when(trade.getHold()).thenReturn(Optional.empty());
        view.showPaymentPopupAfterHold();
        verify(view).showPopup();
    }

    // The user has closed the popup, and can have paid meanwhile
    @Test
    void aHoldWithoutAnOpenPaymentPopupLeadsToNoNotification() {
        when(trade.isDepositConfirmed()).thenReturn(true);
        when(trade.getHold()).thenReturn(Optional.of(TradeHold.NOTICE_WAITS));

        view.discardPaymentPopupForHold();

        verify(dataModel, never()).onPaymentPopupHeld(any());
    }

    private void confirmPaymentStarted() throws Exception {
        Method method = BuyerStep2View.class.getDeclaredMethod("confirmPaymentStarted");
        method.setAccessible(true);
        method.invoke(view);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                // Mockito subclasses and the view model inherit their state fields.
            }
        }
        throw new NoSuchFieldException(name);
    }
}
