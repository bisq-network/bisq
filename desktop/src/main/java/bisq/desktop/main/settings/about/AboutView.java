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

package bisq.desktop.main.settings.about;

import bisq.desktop.common.view.ActivatableView;
import bisq.desktop.common.view.FxmlView;
import bisq.desktop.components.ExternalHyperlink;
import bisq.desktop.components.HyperlinkWithIcon;
import bisq.desktop.components.TitledGroupBg;
import bisq.desktop.main.overlays.windows.TacWindow;
import bisq.desktop.main.overlays.windows.TradeRulesWindow;
import bisq.desktop.util.Layout;

import bisq.core.locale.Res;
import bisq.core.user.Preferences;

import bisq.common.app.Version;

import javax.inject.Inject;

import javafx.fxml.FXML;

import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.layout.GridPane;

import javafx.geometry.HPos;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;

import static bisq.desktop.util.FormBuilder.addCompactTopLabelTextField;
import static bisq.desktop.util.FormBuilder.addHyperlinkWithIcon;
import static bisq.desktop.util.FormBuilder.addLabel;
import static bisq.desktop.util.FormBuilder.addTitledGroupBg;

@FxmlView
public class AboutView extends ActivatableView<GridPane, Void> {

    private final Preferences preferences;

    @FXML
    private GridPane leftGridPane, rightGridPane, bottomGridPane;

    private int leftGridRow = 0;
    private int rightGridRow = 0;
    private int bottomGridRow = 0;

    @Inject
    public AboutView(Preferences preferences) {
        super();
        this.preferences = preferences;
    }

    @Override
    public void initialize() {
        initializeResources();
        initializeSeparator();
        initializeSupportAndProviders();
        initializeVersionAndShortcuts();
    }

    private void initializeResources() {
        TitledGroupBg resourcesBg = addTitledGroupBg(leftGridPane, leftGridRow, 5, Res.get("setting.about.resources"));
        GridPane.setColumnSpan(resourcesBg, 1);

        HyperlinkWithIcon tac = new ExternalHyperlink(Res.get("setting.about.resources.tac"));
        tac.setOnAction(e -> new TacWindow(preferences.isTacAcceptedV1_10_1())
                .onAction(() -> preferences.setTacAcceptedV1_10_1(true))
                .show());
        GridPane.setMargin(tac, new Insets(Layout.TWICE_FIRST_ROW_DISTANCE, 0, 0, 0));
        GridPane.setRowIndex(tac, leftGridRow);
        GridPane.setHalignment(tac, HPos.LEFT);
        leftGridPane.getChildren().add(tac);

        HyperlinkWithIcon tradeGuide = new ExternalHyperlink(Res.get("setting.about.resources.tradeRules"));
        tradeGuide.setOnAction(e -> new TradeRulesWindow(preferences.isTradeRulesAccepted())
                .onAction(() -> preferences.setTradeRulesAccepted(true))
                .show());
        GridPane.setRowIndex(tradeGuide, ++leftGridRow);
        GridPane.setHalignment(tradeGuide, HPos.LEFT);
        leftGridPane.getChildren().add(tradeGuide);

        addHyperlinkWithIcon(leftGridPane, ++leftGridRow, Res.get("setting.about.agpl"),
                "https://bisq.network/source/bisq/blob/master/LICENSE");
        addHyperlinkWithIcon(leftGridPane, ++leftGridRow, Res.get("setting.about.code"),
                "https://bisq.network/source/bisq");
        addHyperlinkWithIcon(leftGridPane, ++leftGridRow, Res.get("setting.about.web"),
                "https://bisq.network");

        TitledGroupBg supportBg = addTitledGroupBg(leftGridPane, ++leftGridRow, 2,
                Res.get("setting.about.support"), Layout.GROUP_DISTANCE);
        GridPane.setColumnSpan(supportBg, 1);

        Label supportLabel = addLabel(leftGridPane, leftGridRow, Res.get("setting.about.def"),
                Layout.TWICE_FIRST_ROW_AND_GROUP_DISTANCE);
        supportLabel.setWrapText(true);
        GridPane.setHalignment(supportLabel, HPos.LEFT);
        addHyperlinkWithIcon(leftGridPane, ++leftGridRow, Res.get("setting.about.contribute"),
                "https://bisq.network/contribute");
    }

    private void initializeSeparator() {
        final Separator separator = new Separator(Orientation.VERTICAL);
        separator.setPadding(new Insets(0, 10, 0, 10));
        GridPane.setColumnIndex(separator, 1);
        GridPane.setHalignment(separator, HPos.CENTER);
        GridPane.setRowIndex(separator, 0);
        root.getChildren().add(separator);
    }

    private void initializeSupportAndProviders() {
        boolean isBtc = Res.getBaseCurrencyCode().equals("BTC");
        TitledGroupBg providersBg = addTitledGroupBg(rightGridPane, rightGridRow, isBtc ? 3 : 2,
                Res.get("setting.about.providers"));
        GridPane.setColumnSpan(providersBg, 1);

        Label apiLabel = addLabel(rightGridPane, rightGridRow,
                Res.get(isBtc ? "setting.about.apisWithFee" : "setting.about.apis"),
                Layout.TWICE_FIRST_ROW_DISTANCE);
        apiLabel.setWrapText(true);
        GridPane.setHalignment(apiLabel, HPos.LEFT);
        addCompactTopLabelTextField(rightGridPane, ++rightGridRow, Res.get("setting.about.pricesProvided"),
                "Bisq Price Index (https://bisq.wiki/Bisq_Price_Index)");
        if (isBtc) {
            addCompactTopLabelTextField(rightGridPane, ++rightGridRow, Res.get("setting.about.feeEstimation.label"),
                    "mempool.space (https://mempool.space)");
        }
    }

    private void initializeVersionAndShortcuts() {
        TitledGroupBg versionBg = addTitledGroupBg(bottomGridPane, bottomGridRow, 2,
                Res.get("setting.about.versionDetails"), Layout.GROUP_DISTANCE);
        GridPane.setColumnSpan(versionBg, 1);
        addCompactTopLabelTextField(bottomGridPane, bottomGridRow, Res.get("setting.about.version"),
                Version.VERSION, Layout.TWICE_FIRST_ROW_AND_GROUP_DISTANCE);
        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow,
                Res.get("setting.about.subsystems.label"),
                Res.get("setting.about.subsystems.val",
                        Version.P2P_NETWORK_VERSION,
                        Version.getP2PMessageVersion(),
                        Version.LOCAL_DB_VERSION,
                        Version.TRADE_PROTOCOL_VERSION));

        TitledGroupBg shortcutsBg = addTitledGroupBg(bottomGridPane, ++bottomGridRow, 18,
                Res.get("setting.about.shortcuts"), Layout.GROUP_DISTANCE);
        GridPane.setColumnSpan(shortcutsBg, 1);

        // basics
        addCompactTopLabelTextField(bottomGridPane, bottomGridRow, Res.get("setting.about.shortcuts.menuNav"),
                Res.get("setting.about.shortcuts.menuNav.value"),
                Layout.TWICE_FIRST_ROW_AND_GROUP_DISTANCE);

        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.close"),
                Res.get("setting.about.shortcuts.close.value", "q", "w"));

        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.closePopup"),
                Res.get("setting.about.shortcuts.closePopup.value"));

        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.chatSendMsg"),
                Res.get("setting.about.shortcuts.chatSendMsg.value"));

        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.openDispute"),
                Res.get("setting.about.shortcuts.openDispute.value",
                        Res.get("setting.about.shortcuts.ctrlOrAltOrCmd", "o")));

        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.walletDetails"),
                Res.get("setting.about.shortcuts.ctrlOrAltOrCmd", "j"));

        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.openEmergencyBtcWalletTool"),
                Res.get("setting.about.shortcuts.ctrlOrAltOrCmd", "e"));

        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.openEmergencyBsqWalletTool"),
                Res.get("setting.about.shortcuts.ctrlOrAltOrCmd", "b"));

        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.showTorLogs"),
                Res.get("setting.about.shortcuts.ctrlOrAltOrCmd", "t"));

        // special
        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.removeStuckTrade"),
                Res.get("setting.about.shortcuts.removeStuckTrade.value",
                        Res.get("setting.about.shortcuts.ctrlOrAltOrCmd", "y")));

        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.manualPayoutTxWindow"),
                Res.get("setting.about.shortcuts.ctrlOrAltOrCmd", "g"));

        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.reRepublishAllGovernanceData"),
                Res.get("setting.about.shortcuts.ctrlOrAltOrCmd", "h"));

        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.registerMediator"),
                Res.get("setting.about.shortcuts.registerMediator.value",
                        Res.get("setting.about.shortcuts.ctrlOrAltOrCmd", "d")));

        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.registerRefundAgent"),
                Res.get("setting.about.shortcuts.registerRefundAgent.value",
                        Res.get("setting.about.shortcuts.ctrlOrAltOrCmd", "n")));

        // only for maintainers
        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.sendAlertMsg"),
                Res.get("setting.about.shortcuts.ctrlOrAltOrCmd", "m"));

        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.sendFilter"),
                Res.get("setting.about.shortcuts.ctrlOrAltOrCmd", "f"));

        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.publishNotice"),
                Res.get("setting.about.shortcuts.ctrlOrAltOrCmd", "p"));

        addCompactTopLabelTextField(bottomGridPane, ++bottomGridRow, Res.get("setting.about.shortcuts.sendPrivateNotification"),
                Res.get("setting.about.shortcuts.sendPrivateNotification.value",
                        Res.get("setting.about.shortcuts.ctrlOrAltOrCmd", "r")));

        // Not added:
        // allTradesWithReferralId, allOffersWithReferralId -> ReferralId is not used yet
        // revert tx -> not tested well, high risk
        // debug window -> not maintained, only for devs working on trade protocol relevant
    }

    @Override
    public void activate() {
    }

    @Override
    public void deactivate() {
    }
}
