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

import bisq.desktop.components.AutoTooltipButton;
import bisq.desktop.components.BusyAnimation;
import bisq.desktop.components.SimpleMarkdownLabel;
import bisq.desktop.components.TextFieldWithCopyIcon;
import bisq.desktop.components.TitledGroupBg;
import bisq.desktop.components.paymentmethods.AchTransferForm;
import bisq.desktop.components.paymentmethods.AdvancedCashForm;
import bisq.desktop.components.paymentmethods.AliPayForm;
import bisq.desktop.components.paymentmethods.AmazonGiftCardForm;
import bisq.desktop.components.paymentmethods.AssetsForm;
import bisq.desktop.components.paymentmethods.AustraliaPayidForm;
import bisq.desktop.components.paymentmethods.BizumForm;
import bisq.desktop.components.paymentmethods.CapitualForm;
import bisq.desktop.components.paymentmethods.CashByMailForm;
import bisq.desktop.components.paymentmethods.CashDepositForm;
import bisq.desktop.components.paymentmethods.CelPayForm;
import bisq.desktop.components.paymentmethods.ChaseQuickPayForm;
import bisq.desktop.components.paymentmethods.ClearXchangeForm;
import bisq.desktop.components.paymentmethods.CustomPaymentMethodForm;
import bisq.desktop.components.paymentmethods.DomesticWireTransferForm;
import bisq.desktop.components.paymentmethods.F2FForm;
import bisq.desktop.components.paymentmethods.FasterPaymentsForm;
import bisq.desktop.components.paymentmethods.HalCashForm;
import bisq.desktop.components.paymentmethods.ImpsForm;
import bisq.desktop.components.paymentmethods.InteracETransferForm;
import bisq.desktop.components.paymentmethods.JapanBankTransferForm;
import bisq.desktop.components.paymentmethods.MercadoPagoForm;
import bisq.desktop.components.paymentmethods.MoneseForm;
import bisq.desktop.components.paymentmethods.MoneyBeamForm;
import bisq.desktop.components.paymentmethods.MoneyGramForm;
import bisq.desktop.components.paymentmethods.NationalBankForm;
import bisq.desktop.components.paymentmethods.NeftForm;
import bisq.desktop.components.paymentmethods.NequiForm;
import bisq.desktop.components.paymentmethods.PaxumForm;
import bisq.desktop.components.paymentmethods.PayseraForm;
import bisq.desktop.components.paymentmethods.PaytmForm;
import bisq.desktop.components.paymentmethods.PerfectMoneyForm;
import bisq.desktop.components.paymentmethods.PixForm;
import bisq.desktop.components.paymentmethods.PopmoneyForm;
import bisq.desktop.components.paymentmethods.PromptPayForm;
import bisq.desktop.components.paymentmethods.RevolutForm;
import bisq.desktop.components.paymentmethods.RtgsForm;
import bisq.desktop.components.paymentmethods.SameBankForm;
import bisq.desktop.components.paymentmethods.SatispayForm;
import bisq.desktop.components.paymentmethods.SbpForm;
import bisq.desktop.components.paymentmethods.SepaForm;
import bisq.desktop.components.paymentmethods.SepaInstantForm;
import bisq.desktop.components.paymentmethods.SpecificBankForm;
import bisq.desktop.components.paymentmethods.StableCoinForm;
import bisq.desktop.components.paymentmethods.StrikeForm;
import bisq.desktop.components.paymentmethods.SwiftForm;
import bisq.desktop.components.paymentmethods.SwishForm;
import bisq.desktop.components.paymentmethods.TikkieForm;
import bisq.desktop.components.paymentmethods.TransferwiseForm;
import bisq.desktop.components.paymentmethods.TransferwiseUsdForm;
import bisq.desktop.components.paymentmethods.USPostalMoneyOrderForm;
import bisq.desktop.components.paymentmethods.UpholdForm;
import bisq.desktop.components.paymentmethods.UpiForm;
import bisq.desktop.components.paymentmethods.VerseForm;
import bisq.desktop.components.paymentmethods.WeChatPayForm;
import bisq.desktop.components.paymentmethods.WesternUnionForm;
import bisq.desktop.main.MainView;
import bisq.desktop.main.dao.DaoView;
import bisq.desktop.main.dao.wallet.BsqWalletView;
import bisq.desktop.main.dao.wallet.send.BsqSendView;
import bisq.desktop.main.overlays.popups.Popup;
import bisq.desktop.main.overlays.windows.SetXmrTxKeyWindow;
import bisq.desktop.main.portfolio.pendingtrades.PendingTradesViewModel;
import bisq.desktop.main.portfolio.pendingtrades.steps.TradeStepView;
import bisq.desktop.util.GUIUtil;
import bisq.desktop.util.Layout;
import bisq.desktop.util.Transitions;

import bisq.core.locale.Res;
import bisq.core.monetary.Volume;
import bisq.core.network.MessageState;
import bisq.core.offer.Offer;
import bisq.core.payment.PaymentAccount;
import bisq.core.payment.PaymentAccountUtil;
import bisq.core.payment.payload.AssetsAccountPayload;
import bisq.core.payment.payload.CashByMailAccountPayload;
import bisq.core.payment.payload.CashDepositAccountPayload;
import bisq.core.payment.payload.CustomPaymentMethodAccountPayload;
import bisq.core.payment.payload.F2FAccountPayload;
import bisq.core.payment.payload.FasterPaymentsAccountPayload;
import bisq.core.payment.payload.HalCashAccountPayload;
import bisq.core.payment.payload.MoneyGramAccountPayload;
import bisq.core.payment.payload.PaymentAccountPayload;
import bisq.core.payment.payload.PaymentMethod;
import bisq.core.payment.payload.SbpAccountPayload;
import bisq.core.payment.payload.SepaAccountPayload;
import bisq.core.payment.payload.SepaInstantAccountPayload;
import bisq.core.payment.payload.StableCoinAccountPayload;
import bisq.core.payment.payload.SwiftAccountPayload;
import bisq.core.payment.payload.USPostalMoneyOrderAccountPayload;
import bisq.core.payment.payload.WesternUnionAccountPayload;
import bisq.core.payment.stablecoin.StableCoin;
import bisq.core.trade.model.bisq_v1.Trade;
import bisq.core.trade.validation.DelayedPayoutTxValidation;
import bisq.core.user.DontShowAgainLookup;
import bisq.core.util.VolumeUtil;

import bisq.common.Timer;
import bisq.common.UserThread;
import bisq.common.app.DevEnv;
import bisq.common.util.Tuple2;
import bisq.common.util.Tuple4;

import org.bitcoinj.core.Transaction;

import com.google.common.annotations.VisibleForTesting;

import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;

import org.fxmisc.easybind.EasyBind;
import org.fxmisc.easybind.Subscription;

import javafx.beans.value.ChangeListener;

import javax.annotation.Nullable;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static bisq.desktop.util.FormBuilder.*;
import static com.google.common.base.Preconditions.checkNotNull;

public class BuyerStep2View extends TradeStepView {

    private Button confirmButton;
    private Label statusLabel;
    private BusyAnimation busyAnimation;
    private Subscription tradeStatePropertySubscription;
    private Subscription errorMessageSubscription;
    private Subscription sellerAccountScreenedSubscription;
    private Timer timeoutTimer;
    private boolean isPaymentPopupHeld;
    // Set by addContent, which runs in the super constructor. An initializer would reset it.
    private boolean isSellersAccountMissing;
    @Nullable
    private PaymentPopup paymentPopup;
    private AutoTooltipButton fillBsqButton;

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Constructor, Initialisation

    ///////////////////////////////////////////////////////////////////////////////////////////

    public BuyerStep2View(PendingTradesViewModel model) {
        super(model);
    }

    @Override
    public void activate() {
        super.activate();

        if (timeoutTimer != null)
            timeoutTimer.stop();

        //TODO we get called twice, check why
        if (tradeStatePropertySubscription == null) {
            tradeStatePropertySubscription = EasyBind.subscribe(trade.stateProperty(), state -> {
                if (timeoutTimer != null)
                    timeoutTimer.stop();

                if (trade.isDepositConfirmed() && !trade.isFiatSent()) {
                    showPaymentPopupUnlessOnHold();
                } else if (state.ordinal() <= Trade.State.BUYER_SEND_FAILED_FIAT_PAYMENT_INITIATED_MSG.ordinal()) {
                    if (!trade.hasFailed()) {
                        switch (state) {
                            case BUYER_CONFIRMED_IN_UI_FIAT_PAYMENT_INITIATED:
                            case BUYER_SENT_FIAT_PAYMENT_INITIATED_MSG:
                                showSendingConfirmation();
                                model.setMessageStateProperty(MessageState.SENT);
                                break;
                            case BUYER_SAW_ARRIVED_FIAT_PAYMENT_INITIATED_MSG:
                                busyAnimation.stop();
                                statusLabel.setText(Res.get("shared.messageArrived"));
                                model.setMessageStateProperty(MessageState.ARRIVED);
                                break;
                            case BUYER_STORED_IN_MAILBOX_FIAT_PAYMENT_INITIATED_MSG:
                                busyAnimation.stop();
                                statusLabel.setText(Res.get("shared.messageStoredInMailbox"));
                                model.setMessageStateProperty(MessageState.STORED_IN_MAILBOX);
                                break;
                            case BUYER_SEND_FAILED_FIAT_PAYMENT_INITIATED_MSG:
                                // We get a popup and the trade closed, so we dont need to show anything here
                                busyAnimation.stop();
                                statusLabel.setText("");
                                model.setMessageStateProperty(MessageState.FAILED);
                                break;
                            default:
                                log.warn("Unexpected case: State={}, tradeId={} " + state.name(), trade.getId());
                                busyAnimation.stop();
                                statusLabel.setText(Res.get("shared.sendingConfirmationAgain"));
                                break;
                        }
                    } else {
                        log.warn("Trade contains error message {}", trade.getErrorMessage());
                        statusLabel.setText("");
                    }
                }
            });
        }
        if (errorMessageSubscription == null && trade.errorMessageProperty() != null) {
            errorMessageSubscription = EasyBind.subscribe(trade.errorMessageProperty(), error -> {
                if (error != null) {
                    discardPaymentPopupForHold();
                } else {
                    showPaymentPopupAfterHold();
                }
            });
        }
        if (sellerAccountScreenedSubscription == null && trade.sellerPaymentAccountScreenedProperty() != null) {
            sellerAccountScreenedSubscription = EasyBind.subscribe(trade.sellerPaymentAccountScreenedProperty(), screened -> {
                if (Boolean.TRUE.equals(screened)) {
                    onSellersAccountScreened();
                }
            });
        }
    }

    @Override
    public void deactivate() {
        super.deactivate();

        busyAnimation.stop();

        if (timeoutTimer != null)
            timeoutTimer.stop();

        if (tradeStatePropertySubscription != null) {
            tradeStatePropertySubscription.unsubscribe();
            tradeStatePropertySubscription = null;
        }
        if (errorMessageSubscription != null) {
            errorMessageSubscription.unsubscribe();
            errorMessageSubscription = null;
        }
        if (sellerAccountScreenedSubscription != null) {
            sellerAccountScreenedSubscription.unsubscribe();
            sellerAccountScreenedSubscription = null;
        }

        if (paymentPopup != null && !paymentPopup.wasDisplayed()) {
            paymentPopup.discard();
            paymentPopup = null;
        }
    }

    @Override
    protected void onPendingTradesInitialized() {
        super.onPendingTradesInitialized();
        validatePayoutTx();
        model.checkTakerFeeTx(trade);
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Content

    ///////////////////////////////////////////////////////////////////////////////////////////

    @SuppressWarnings("deprecation")
    @Override
    protected void addContent() {
        gridPane.getColumnConstraints().get(1).setHgrow(Priority.ALWAYS);

        addTradeInfoBlock();

        int rowSpanStart = gridRow;

        PaymentAccountPayload paymentAccountPayload = getSellersPaymentAccountPayloadOfOffersRail();
        PaymentAccountPayload buyersPaymentAccountPayload = model.dataModel.getBuyersPaymentAccountPayload();
        String paymentMethodId = paymentAccountPayload != null ? paymentAccountPayload.getPaymentMethodId() : "";
        isSellersAccountMissing = paymentAccountPayload == null;

        // consider special case where we might need to show buyer's (instead of seller's) payment method ID
        String paymentMethodIdToDisplay = buyersPaymentAccountPayload instanceof SepaAccountPayload
                && paymentAccountPayload instanceof SepaInstantAccountPayload ?
                buyersPaymentAccountPayload.getPaymentMethodId() :
                paymentMethodId;

        TitledGroupBg accountTitledGroupBg = addTitledGroupBg(gridPane, ++gridRow, 4,
                Res.get("portfolio.pending.step2_buyer.startPaymentUsing", Res.get(paymentMethodIdToDisplay)),
                Layout.COMPACT_GROUP_DISTANCE);
        GridPane.setColumnSpan(accountTitledGroupBg, 2);

        TextFieldWithCopyIcon field = addTopLabelTextFieldWithCopyIcon(gridPane, gridRow, 0,
                Res.get("portfolio.pending.step2_buyer.amountToTransfer"),
                model.getFiatVolume(),
                Layout.COMPACT_FIRST_ROW_AND_GROUP_DISTANCE).second;
        field.setCopyWithoutCurrencyPostFix(true);

        switch (paymentMethodId) {
            case PaymentMethod.UPHOLD_ID:
                gridRow = UpholdForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.MONEY_BEAM_ID:
                gridRow = MoneyBeamForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.POPMONEY_ID:
                gridRow = PopmoneyForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.REVOLUT_ID:
                gridRow = RevolutForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.PERFECT_MONEY_ID:
                gridRow = PerfectMoneyForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.SEPA_ID:
                gridRow = SepaForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload, model.getFiatVolume());
                break;
            case PaymentMethod.SEPA_INSTANT_ID:
                gridRow = SepaInstantForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload, model.getFiatVolume());
                break;
            case PaymentMethod.FASTER_PAYMENTS_ID:
                gridRow = FasterPaymentsForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.NATIONAL_BANK_ID:
                gridRow = NationalBankForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.AUSTRALIA_PAYID_ID:
                gridRow = AustraliaPayidForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.SAME_BANK_ID:
                gridRow = SameBankForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.SPECIFIC_BANKS_ID:
                gridRow = SpecificBankForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.SWISH_ID:
                gridRow = SwishForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.ALI_PAY_ID:
                gridRow = AliPayForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.WECHAT_PAY_ID:
                gridRow = WeChatPayForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.CLEAR_X_CHANGE_ID:
                gridRow = ClearXchangeForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.CHASE_QUICK_PAY_ID:
                gridRow = ChaseQuickPayForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.INTERAC_E_TRANSFER_ID:
                gridRow = InteracETransferForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.JAPAN_BANK_ID:
                gridRow = JapanBankTransferForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.US_POSTAL_MONEY_ORDER_ID:
                gridRow = USPostalMoneyOrderForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.CASH_DEPOSIT_ID:
                gridRow = CashDepositForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.CASH_BY_MAIL_ID:
                gridRow = CashByMailForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.CUSTOM_ID:
                checkNotNull(model.dataModel.getTrade(), "model.dataModel.getTrade() must not be null");
                checkNotNull(model.dataModel.getTrade().getOffer(), "model.dataModel.getTrade().getOffer() must not be null");
                gridRow = CustomPaymentMethodForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload,
                        model.dataModel.getTrade().getOffer());
                break;
            case PaymentMethod.MONEY_GRAM_ID:
                gridRow = MoneyGramForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.WESTERN_UNION_ID:
                gridRow = WesternUnionForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.HAL_CASH_ID:
                gridRow = HalCashForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.F2F_ID:
                checkNotNull(model.dataModel.getTrade(), "model.dataModel.getTrade() must not be null");
                checkNotNull(model.dataModel.getTrade().getOffer(), "model.dataModel.getTrade().getOffer() must not be null");
                gridRow = F2FForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload, model.dataModel.getTrade().getOffer(), 0);
                break;
            case PaymentMethod.BLOCK_CHAINS_ID:
            case PaymentMethod.BLOCK_CHAINS_INSTANT_ID:
                String labelTitle = Res.get("portfolio.pending.step2_buyer.altcoin.address", getCurrencyName(trade));
                gridRow = AssetsForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload, labelTitle);
                break;
            case PaymentMethod.PROMPT_PAY_ID:
                gridRow = PromptPayForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.ADVANCED_CASH_ID:
                gridRow = AdvancedCashForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.TRANSFERWISE_ID:
                gridRow = TransferwiseForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.TRANSFERWISE_USD_ID:
                gridRow = TransferwiseUsdForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.PAYSERA_ID:
                gridRow = PayseraForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.PAXUM_ID:
                gridRow = PaxumForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.NEFT_ID:
                gridRow = NeftForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.RTGS_ID:
                gridRow = RtgsForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.IMPS_ID:
                gridRow = ImpsForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.UPI_ID:
                gridRow = UpiForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.PAYTM_ID:
                gridRow = PaytmForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.NEQUI_ID:
                gridRow = NequiForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.BIZUM_ID:
                gridRow = BizumForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.PIX_ID:
                gridRow = PixForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.AMAZON_GIFT_CARD_ID:
                gridRow = AmazonGiftCardForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.CAPITUAL_ID:
                gridRow = CapitualForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.CELPAY_ID:
                gridRow = CelPayForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.MONESE_ID:
                gridRow = MoneseForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.SATISPAY_ID:
                gridRow = SatispayForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.TIKKIE_ID:
                gridRow = TikkieForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.VERSE_ID:
                gridRow = VerseForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.STRIKE_ID:
                gridRow = StrikeForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.SWIFT_ID:
                gridRow = SwiftForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload, trade);
                break;
            case PaymentMethod.ACH_TRANSFER_ID:
                gridRow = AchTransferForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.DOMESTIC_WIRE_TRANSFER_ID:
                gridRow = DomesticWireTransferForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.MERCADO_PAGO_ID:
                gridRow = MercadoPagoForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            case PaymentMethod.SBP_ID:
                gridRow = SbpForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload);
                break;
            default:
                if (paymentAccountPayload instanceof StableCoinAccountPayload && findStableCoin(trade).isPresent()) {
                    // The stablecoin payment methods share one form. Their IDs are the names of the rails.
                    gridRow = StableCoinForm.addFormForBuyer(gridPane, gridRow, paymentAccountPayload,
                            findStableCoin(trade).get());
                } else if (paymentAccountPayload != null) {
                    log.error("Not supported PaymentMethod: " + paymentMethodId);
                }
        }

        Trade trade = model.getTrade();
        if (trade != null && model.getUser().getPaymentAccounts() != null) {
            Offer offer = trade.getOffer();
            List<PaymentAccount> possiblePaymentAccounts = PaymentAccountUtil.getPossiblePaymentAccounts(offer,
                    model.getUser().getPaymentAccounts(), model.dataModel.getAccountAgeWitnessService());
            if (buyersPaymentAccountPayload != null && possiblePaymentAccounts.size() > 1) {
                String id = buyersPaymentAccountPayload.getId();
                possiblePaymentAccounts.stream()
                        .filter(paymentAccount -> paymentAccount.getId().equals(id))
                        .findFirst()
                        .ifPresent(paymentAccount -> {
                            String accountName = paymentAccount.getAccountName();
                            addCompactTopLabelTextFieldWithCopyIcon(gridPane, ++gridRow, 0,
                                    Res.get("portfolio.pending.step2_buyer.buyerAccount"), accountName);
                        });
            }
        }

        if (paymentAccountPayload == null) {
            // The seller's payment account payload never arrived (e.g. the mailbox
            // DepositTxAndDelayedPayoutTxMessage was missed), so there are no payment
            // details to show. Render a warning instead of dereferencing null here,
            // which used to throw an NPE and leave the whole trade step pane blank.
            SimpleMarkdownLabel missingLabel = addSimpleMarkdownLabel(gridPane, ++gridRow,
                    Res.get(trade.hasMismatchedSellerPaymentRail() ?
                            "portfolio.pending.step2_buyer.stablecoin.paymentAccountPayloadMismatch" :
                            "portfolio.pending.step2_buyer.paymentAccountPayloadMissing"), 10);
            missingLabel.getStyleClass().add("medium-text");
            GridPane.setColumnSpan(missingLabel, 2);
        } else if (paymentAccountPayload.showRefTextWarning()) {
            SimpleMarkdownLabel footerLabel = addSimpleMarkdownLabel(gridPane, ++gridRow, Res.get("portfolio.pending.step2_buyer.refTextWarn"), 10);
            footerLabel.getStyleClass().add("medium-text");
            GridPane.setColumnSpan(footerLabel, 2);
        }

        GridPane.setRowSpan(accountTitledGroupBg, gridRow - rowSpanStart);

        Tuple4<Button, BusyAnimation, Label, HBox> tuple3 = addButtonBusyAnimationLabel(gridPane, ++gridRow, 0,
                Res.get("portfolio.pending.step2_buyer.paymentStarted"), 10);

        HBox hBox = tuple3.fourth;
        GridPane.setColumnSpan(hBox, 2);
        confirmButton = tuple3.first;
        confirmButton.setOnAction(e -> onPaymentStarted());
        confirmButton.setDisable(paymentAccountPayload == null || !trade.confirmPermitted());
        busyAnimation = tuple3.second;
        statusLabel = tuple3.third;

        // fix GH issue 6238 - on small res screen, the payment started button cannot be reached
        if (GUIUtil.isLimitedScreenHeight()) {
            gridPane.setMinHeight(600); // make the scrollpane parent node activate its scrollbar
        }

        if (paymentAccountPayload != null && trade.getOffer().getCurrencyCode().equals("BSQ")) {
            fillBsqButton = new AutoTooltipButton(Res.get("portfolio.pending.step2_buyer.fillInBsqWallet"));
            hBox.getChildren().add(1, fillBsqButton);
            fillBsqButton.setOnAction(e -> {
                AssetsAccountPayload assetsAccountPayload = (AssetsAccountPayload) paymentAccountPayload;
                Tuple2<Volume, String> data = new Tuple2<>(trade.getVolume(), assetsAccountPayload.getAddress());
                model.getNavigation().navigateToWithData(data, MainView.class, DaoView.class, BsqWalletView.class,
                        BsqSendView.class);
            });
        }
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Warning

    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    protected String getFirstHalfOverWarnText() {
        // The text urges the buyer to pay
        return trade.getHold()
                .map(hold -> hold.getDescription(trade))
                .orElseGet(() -> Res.get("portfolio.pending.step2_buyer.warn",
                        getCurrencyCode(trade),
                        model.getDateForOpenDispute()));
    }

    ///////////////////////////////////////////////////////////////////////////////////////////
    // Dispute

    ///////////////////////////////////////////////////////////////////////////////////////////

    @Override
    protected String getPeriodOverWarnText() {
        return Res.get("portfolio.pending.step2_buyer.openForDispute");
    }

    @Override
    protected void applyOnDisputeOpened() {
        if (trade.getDisputeState() != Trade.DisputeState.NO_DISPUTE && paymentPopup != null) {
            paymentPopup.discard();
            paymentPopup = null;
        }
    }

    @Override
    protected void updateDisputeState(Trade.DisputeState disputeState) {
        super.updateDisputeState(disputeState);

        updateConfirmButton();
    }

    @Override
    protected void updateHold() {
        super.updateHold();

        updateConfirmButton();
        if (!isPaymentPromptAllowed()) {
            discardPaymentPopupForHold();
        } else {
            showPaymentPopupAfterHold();
        }
    }

    @VisibleForTesting
    boolean isPaymentPromptAllowed() {
        // The hold is not known before the trade is initialized
        return trade.getProcessModel().getProvider() != null && trade.isPaymentDue();
    }

    @VisibleForTesting
    void discardPaymentPopupForHold() {
        if (paymentPopup == null) {
            if (trade.isDepositConfirmed() && !trade.isFiatSent()) {
                isPaymentPopupHeld = true;
            }
            return;
        }
        PaymentPopup popup = paymentPopup;
        paymentPopup = null;
        popup.discard();
        if (trade.isDepositConfirmed() && !trade.isFiatSent()) {
            isPaymentPopupHeld = true;
            if (popup.wasDisplayed()) {
                DontShowAgainLookup.dontShowAgain(paymentPopupKey(), false);
            }
            model.dataModel.onPaymentPopupHeld(trade);
        }
    }

    @VisibleForTesting
    void showPaymentPopupAfterHold() {
        if (isPaymentPopupHeld && isPaymentPromptAllowed()) {
            isPaymentPopupHeld = false;
            showPopup();
        }
    }

    // The message with the account can arrive after the deposit is confirmed. The popup would then ask the user to pay
    // next to a form which says that the details of the seller are missing.
    @VisibleForTesting
    void onSellersAccountScreened() {
        if (isSellersAccountMissing && getSellersPaymentAccountPayloadOfOffersRail() != null) {
            // The new view shows the popup
            reload();
        } else {
            showPaymentPopupAfterHold();
        }
    }

    private String paymentPopupKey() {
        return "startPayment" + trade.getId();
    }

    private void updateConfirmButton() {
        confirmButton.setDisable(getSellersPaymentAccountPayloadOfOffersRail() == null
                || !trade.confirmPermitted()
                || trade.getHold().isPresent());
    }

    // The popup asks the user to send the payment
    @VisibleForTesting
    void showPaymentPopupUnlessOnHold() {
        if (isPaymentPromptAllowed()) {
            isPaymentPopupHeld = false;
            showPopup();
        } else if (trade.isDepositConfirmed() && !trade.isFiatSent()) {
            isPaymentPopupHeld = true;
            discardPaymentPopupForHold();
        }
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // UI Handlers

    ///////////////////////////////////////////////////////////////////////////////////////////

    private void onPaymentStarted() {
        if (trade.hasFailed()) {
            new Popup().warning(Res.get("portfolio.pending.step2_buyer.tradeHasError", trade.getErrorMessage())).show();
            return;
        }

        if (!model.dataModel.isBootstrappedOrShowPopup()) {
            return;
        }

        if (trade.hasMismatchedSellerPaymentRail()) {
            // The button is disabled in that case
            return;
        }

        PaymentAccountPayload sellersPaymentAccountPayload = model.dataModel.getSellersPaymentAccountPayload();
        Trade trade = checkNotNull(model.dataModel.getTrade(), "trade must not be null");
        if (sellersPaymentAccountPayload instanceof CashDepositAccountPayload) {
            String key = "confirmPaperReceiptSent";
            if (!DevEnv.isIgnorePopupsInDevMode() && DontShowAgainLookup.showAgain(key)) {
                Popup popup = new Popup();
                popup.headLine(Res.get("portfolio.pending.step2_buyer.paperReceipt.headline"))
                        .feedback(Res.get("portfolio.pending.step2_buyer.paperReceipt.msg"))
                        .onAction(this::showConfirmPaymentStartedPopup)
                        .closeButtonText(Res.get("shared.no"))
                        .onClose(popup::hide)
                        .dontShowAgainId(key)
                        .show();
            } else {
                showConfirmPaymentStartedPopup();
            }
        } else if (sellersPaymentAccountPayload instanceof WesternUnionAccountPayload) {
            String key = "westernUnionMTCNSent";
            if (!DevEnv.isIgnorePopupsInDevMode() && DontShowAgainLookup.showAgain(key)) {
                String email = ((WesternUnionAccountPayload) sellersPaymentAccountPayload).getEmail();
                Popup popup = new Popup();
                popup.headLine(Res.get("portfolio.pending.step2_buyer.westernUnionMTCNInfo.headline"))
                        .feedback(Res.get("portfolio.pending.step2_buyer.westernUnionMTCNInfo.msg", email))
                        .onAction(this::showConfirmPaymentStartedPopup)
                        .actionButtonText(Res.get("shared.yes"))
                        .closeButtonText(Res.get("shared.no"))
                        .onClose(popup::hide)
                        .dontShowAgainId(key)
                        .show();
            } else {
                showConfirmPaymentStartedPopup();
            }
        } else if (sellersPaymentAccountPayload instanceof MoneyGramAccountPayload) {
            String key = "moneyGramMTCNSent";
            if (!DevEnv.isIgnorePopupsInDevMode() && DontShowAgainLookup.showAgain(key)) {
                String email = ((MoneyGramAccountPayload) sellersPaymentAccountPayload).getEmail();
                Popup popup = new Popup();
                popup.headLine(Res.get("portfolio.pending.step2_buyer.moneyGramMTCNInfo.headline"))
                        .feedback(Res.get("portfolio.pending.step2_buyer.moneyGramMTCNInfo.msg", email))
                        .onAction(this::showConfirmPaymentStartedPopup)
                        .actionButtonText(Res.get("shared.yes"))
                        .closeButtonText(Res.get("shared.no"))
                        .onClose(popup::hide)
                        .dontShowAgainId(key)
                        .show();
            } else {
                showConfirmPaymentStartedPopup();
            }
        } else if (sellersPaymentAccountPayload instanceof HalCashAccountPayload) {
            String key = "halCashCodeInfo";
            if (!DevEnv.isIgnorePopupsInDevMode() && DontShowAgainLookup.showAgain(key)) {
                String mobileNr = ((HalCashAccountPayload) sellersPaymentAccountPayload).getMobileNr();
                Popup popup = new Popup();
                popup.headLine(Res.get("portfolio.pending.step2_buyer.halCashInfo.headline"))
                        .feedback(Res.get("portfolio.pending.step2_buyer.halCashInfo.msg",
                                trade.getShortId(), mobileNr))
                        .onAction(this::showConfirmPaymentStartedPopup)
                        .actionButtonText(Res.get("shared.yes"))
                        .closeButtonText(Res.get("shared.no"))
                        .onClose(popup::hide)
                        .dontShowAgainId(key)
                        .show();
            } else {
                showConfirmPaymentStartedPopup();
            }
        } else if (sellersPaymentAccountPayload instanceof AssetsAccountPayload && isXmrTrade()) {
            SetXmrTxKeyWindow setXmrTxKeyWindow = new SetXmrTxKeyWindow();
            setXmrTxKeyWindow
                    .actionButtonText(Res.get("portfolio.pending.step2_buyer.confirmStart.headline"))
                    .onAction(() -> {
                        String txKey = setXmrTxKeyWindow.getTxKey();
                        String txHash = setXmrTxKeyWindow.getTxHash();
                        if (txKey == null || txHash == null || txKey.isEmpty() || txHash.isEmpty()) {
                            UserThread.runAfter(this::showProofWarningPopup, Transitions.DEFAULT_DURATION, TimeUnit.MILLISECONDS);
                            return;
                        }

                        trade.setCounterCurrencyExtraData(txKey);
                        trade.setCounterCurrencyTxId(txHash);

                        model.dataModel.getTradeManager().requestPersistence();
                        showConfirmPaymentStartedPopup();
                    })
                    .closeButtonText(Res.get("shared.cancel"))
                    .onClose(setXmrTxKeyWindow::hide)
                    .show();
        } else {
            showConfirmPaymentStartedPopup();
        }
    }

    private void showProofWarningPopup() {
        Popup popup = new Popup();
        popup.headLine(Res.get("portfolio.pending.step2_buyer.confirmStart.proof.warningTitle"))
                .confirmation(Res.get("portfolio.pending.step2_buyer.confirmStart.proof.noneProvided"))
                .width(700)
                .actionButtonText(Res.get("portfolio.pending.step2_buyer.confirmStart.warningButton"))
                .onAction(this::showConfirmPaymentStartedPopup)
                .closeButtonText(Res.get("shared.cancel"))
                .onClose(popup::hide)
                .show();
    }

    private void showConfirmPaymentStartedPopup() {
        String key = "confirmPaymentStarted";
        if (!DevEnv.isIgnorePopupsInDevMode() && DontShowAgainLookup.showAgain(key)) {
            Popup popup = new Popup();
            popup.headLine(Res.get("portfolio.pending.step2_buyer.confirmStart.headline"))
                    .confirmation(Res.get("portfolio.pending.step2_buyer.confirmStart.msg", getCurrencyName(trade)))
                    .width(700)
                    .actionButtonText(Res.get("portfolio.pending.step2_buyer.confirmStart.yes"))
                    .onAction(this::confirmPaymentStarted)
                    .closeButtonText(Res.get("shared.no"))
                    .onClose(popup::hide)
                    .dontShowAgainId(key)
                    .show();
        } else {
            confirmPaymentStarted();
        }
    }

    private void confirmPaymentStarted() {
        // A retry leaves the state of the trade as it is, for example while the message was sent and the seller has
        // not acknowledged it, so the timeout must not wait for a change of the state.
        showSendingConfirmation();

        model.dataModel.onPaymentStarted(trade, () -> {
        }, errorMessage -> {
            // The confirmation was refused, so the view must not offer to send it again
            stopSendingTimeout();
            showStatus(false, "");
            new Popup().warning(getRefusalText()).show();
        });
    }

    // Without an answer of the seller within 10 seconds, the user can send the confirmation again
    private void showSendingConfirmation() {
        stopSendingTimeout();
        showStatus(true, Res.get("shared.sendingConfirmation"));
        timeoutTimer = UserThread.runAfter(() -> showStatus(false, Res.get("shared.sendingConfirmationAgain")), 10);
    }

    private void stopSendingTimeout() {
        if (timeoutTimer != null)
            timeoutTimer.stop();
    }

    @VisibleForTesting
    void showStatus(boolean isBusy, String text) {
        if (isBusy) {
            busyAnimation.play();
        } else {
            busyAnimation.stop();
        }
        statusLabel.setText(text);
    }

    @Nullable
    private PaymentAccountPayload getSellersPaymentAccountPayloadOfOffersRail() {
        return trade.hasMismatchedSellerPaymentRail() ? null : model.dataModel.getSellersPaymentAccountPayload();
    }

    @VisibleForTesting
    void showPopup() {
        PaymentAccountPayload paymentAccountPayload = getSellersPaymentAccountPayloadOfOffersRail();
        if (paymentAccountPayload != null) {
            String message = Res.get("portfolio.pending.step2.confReached");
            String refTextWarn = Res.get("portfolio.pending.step2_buyer.refTextWarn");
            String fees = Res.get("portfolio.pending.step2_buyer.fees");
            String id = trade.getShortId();
            String amount = VolumeUtil.formatVolumeWithCode(trade.getVolume());
            if (paymentAccountPayload instanceof AssetsAccountPayload) {
                message += Res.get("portfolio.pending.step2_buyer.altcoin",
                        getCurrencyName(trade),
                        amount);
            } else if (paymentAccountPayload instanceof StableCoinAccountPayload && findStableCoin(trade).isPresent()) {
                StableCoin stableCoin = findStableCoin(trade).get();
                message += Res.get("portfolio.pending.step2_buyer.stablecoin",
                        model.getFiatVolume(),
                        StableCoinForm.getNetworkDisplayString(stableCoin),
                        StableCoinForm.getCoinDisplayString(stableCoin));
            } else if (paymentAccountPayload instanceof CashDepositAccountPayload) {
                message += Res.get("portfolio.pending.step2_buyer.cash",
                        amount) +
                        refTextWarn + "\n\n" +
                        fees + "\n\n" +
                        Res.get("portfolio.pending.step2_buyer.cash.extra");
            } else if (paymentAccountPayload instanceof WesternUnionAccountPayload) {
                final String email = ((WesternUnionAccountPayload) paymentAccountPayload).getEmail();
                final String extra = Res.get("portfolio.pending.step2_buyer.westernUnion.extra", email);
                message += Res.get("portfolio.pending.step2_buyer.westernUnion",
                        amount) +
                        extra;
            } else if (paymentAccountPayload instanceof MoneyGramAccountPayload) {
                final String email = ((MoneyGramAccountPayload) paymentAccountPayload).getEmail();
                final String extra = Res.get("portfolio.pending.step2_buyer.moneyGram.extra", email);
                message += Res.get("portfolio.pending.step2_buyer.moneyGram",
                        amount) +
                        extra;
            } else if (paymentAccountPayload instanceof USPostalMoneyOrderAccountPayload) {
                message += Res.get("portfolio.pending.step2_buyer.postal", amount) +
                        refTextWarn;
            } else if (paymentAccountPayload instanceof F2FAccountPayload) {
                message += Res.get("portfolio.pending.step2_buyer.f2f", amount);
            } else if (paymentAccountPayload instanceof FasterPaymentsAccountPayload) {
                message += Res.get("portfolio.pending.step2_buyer.pay", amount) +
                        Res.get("portfolio.pending.step2_buyer.fasterPaymentsHolderNameInfo") + "\n\n" +
                        refTextWarn + "\n\n" +
                        fees;
            } else if (paymentAccountPayload instanceof CashByMailAccountPayload ||
                    paymentAccountPayload instanceof HalCashAccountPayload) {
                message += Res.get("portfolio.pending.step2_buyer.pay", amount);
            } else if (paymentAccountPayload instanceof SwiftAccountPayload) {
                message += Res.get("portfolio.pending.step2_buyer.pay", amount) +
                        refTextWarn + "\n\n" +
                        Res.get("portfolio.pending.step2_buyer.fees.swift");
            } else if (paymentAccountPayload instanceof SbpAccountPayload) {
                message += Res.get("portfolio.pending.step2_buyer.sbp", amount);
            } else if (paymentAccountPayload instanceof CustomPaymentMethodAccountPayload) {
                message += Res.get("portfolio.pending.step2_buyer.custom", amount) +
                        refTextWarn;
            } else {
                message += Res.get("portfolio.pending.step2_buyer.pay", amount) +
                        refTextWarn + "\n\n" +
                        fees;
            }

            String key = paymentPopupKey();
            if (!DevEnv.isIgnorePopupsInDevMode() && DontShowAgainLookup.showAgain(key)) {
                // A displayed popup stays open when this view is deactivated, which happens at each change of the
                // list of open trades, and the next view can show another trade. So the popup has its own
                // listeners while it is displayed. They close it at a hold, an error or a dispute of the trade.
                Runnable popupPolicyListener = () -> {
                    if (!isPaymentPromptAllowed()) {
                        discardPaymentPopupForHold();
                    }
                };
                ChangeListener<String> popupErrorListener = (observable, oldValue, newValue) -> {
                    if (newValue != null) {
                        discardPaymentPopupForHold();
                    }
                };
                ChangeListener<Trade.DisputeState> popupDisputeListener =
                        (observable, oldValue, newValue) -> applyOnDisputeOpened();
                PaymentPopup popup = createPaymentPopup(
                        this::isPaymentPromptAllowed,
                        () -> {
                            DontShowAgainLookup.dontShowAgain(key, true);
                            model.dataModel.filterPolicyService.addListener(popupPolicyListener);
                            trade.errorMessageProperty().addListener(popupErrorListener);
                            trade.disputeStateProperty().addListener(popupDisputeListener);
                        },
                        suppressed -> {
                            if (paymentPopup == suppressed) {
                                isPaymentPopupHeld = true;
                                paymentPopup = null;
                            }
                        },
                        finished -> {
                            model.dataModel.filterPolicyService.removeListener(popupPolicyListener);
                            trade.errorMessageProperty().removeListener(popupErrorListener);
                            trade.disputeStateProperty().removeListener(popupDisputeListener);
                            if (paymentPopup == finished) {
                                paymentPopup = null;
                            }
                        });
                paymentPopup = popup;
                popup.headLine(Res.get("popup.attention.forTradeWithId", id))
                        .attention(message)
                        .show();
            }
        }
    }

    @VisibleForTesting
    PaymentPopup createPaymentPopup(BooleanSupplier canDisplay,
                                    Runnable onDisplayed,
                                    Consumer<PaymentPopup> onSuppressedByHold,
                                    Consumer<PaymentPopup> onFinished) {
        return new PaymentPopup(canDisplay, onDisplayed, onSuppressedByHold, onFinished);
    }

    @VisibleForTesting
    static class PaymentPopup extends Popup {
        private final BooleanSupplier canDisplay;
        private final Runnable onDisplayed;
        private final Consumer<PaymentPopup> onSuppressedByHold;
        private final Consumer<PaymentPopup> onFinished;
        private boolean isDiscarded;
        private boolean wasDisplayed;

        PaymentPopup(BooleanSupplier canDisplay,
                     Runnable onDisplayed,
                     Consumer<PaymentPopup> onSuppressedByHold,
                     Consumer<PaymentPopup> onFinished) {
            this.canDisplay = canDisplay;
            this.onDisplayed = onDisplayed;
            this.onSuppressedByHold = onSuppressedByHold;
            this.onFinished = onFinished;
        }

        void discard() {
            isDiscarded = true;
            if (stage != null) {
                hide();
            }
        }

        boolean wasDisplayed() {
            return wasDisplayed;
        }

        @Override
        public void onReadyForDisplay() {
            if (isDiscarded || !canDisplay.getAsBoolean()) {
                if (!isDiscarded) {
                    onSuppressedByHold.accept(this);
                }
                onHidden();
                isHiddenProperty.set(true);
            } else {
                wasDisplayed = true;
                onDisplayed.run();
                super.onReadyForDisplay();
            }
        }

        @Override
        protected void onHidden() {
            super.onHidden();
            onFinished.accept(this);
        }
    }

    private void validatePayoutTx() {
        Transaction delayedPayoutTx = trade.getDelayedPayoutTx();
        if (delayedPayoutTx != null) {
            try {
                DelayedPayoutTxValidation.checkDelayedPayoutTx(delayedPayoutTx,
                        trade,
                        model.dataModel.btcWalletService);
            } catch (RuntimeException e) {
                if (!model.dataModel.tradeManager.isAllowFaultyDelayedTxs()) {
                    new Popup().warning(Res.get("portfolio.pending.invalidTx", e.getMessage())).show();
                }
            }
        } else {
            // We don't react on those errors as a failed trade might get listed initially but getting removed from the
            // trade manager after initPendingTrades which happens after activate might be called.
        }
    }
}
