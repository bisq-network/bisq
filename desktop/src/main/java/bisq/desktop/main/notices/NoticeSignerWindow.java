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


package bisq.desktop.main.notices;

import bisq.desktop.components.AutoTooltipButton;
import bisq.desktop.components.AutoTooltipCheckBox;
import bisq.desktop.components.BisqScrollPane;
import bisq.desktop.components.BisqTextArea;
import bisq.desktop.components.InputTextField;
import bisq.desktop.components.TextFieldWithCopyIcon;
import bisq.desktop.main.overlays.Overlay;
import bisq.desktop.main.overlays.popups.Popup;
import bisq.desktop.util.DisplayUtils;
import bisq.desktop.util.FormBuilder;
import bisq.desktop.util.Layout;

import bisq.core.locale.Res;
import bisq.core.notice.Notice;
import bisq.core.notice.NoticeEntry;
import bisq.core.notice.NoticeService;
import bisq.core.notice.NoticeSigner;
import bisq.core.notice.NoticeSigners;
import bisq.core.notice.NoticeType;
import bisq.core.notice.SignedNotice;

import bisq.common.config.Config;
import bisq.common.util.Tuple3;

import com.google.inject.Inject;

import javax.inject.Named;

import com.google.common.annotations.VisibleForTesting;

import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import javafx.geometry.HPos;
import javafx.geometry.Insets;
import javafx.geometry.Pos;

import javafx.util.StringConverter;

import java.util.Date;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Here a signer creates a notice, signs it and publishes it. The notice replaces the current notice of its type, see
 * docs/specifications/application/signed-notices.md.
 */
public class NoticeSignerWindow extends Overlay<NoticeSignerWindow> {
    private final NoticeService noticeService;
    private final NoticeSigners noticeSigners;
    private final boolean useDevPrivilegeKeys;

    private final VBox content = new VBox(10);
    private final VBox fieldBox = new VBox(10);
    private final Map<NoticeEntry.Kind, TextInputControl> textInputByKind = new EnumMap<>(NoticeEntry.Kind.class);
    private final Map<NoticeEntry.Kind, CheckBox> checkBoxByKind = new EnumMap<>(NoticeEntry.Kind.class);
    private ScrollPane scrollPane;
    private ComboBox<NoticeType> typeComboBox;
    private Label currentNoticeLabel, formatLabel, checkLabel;
    private NoticeDraft draft;
    private ComboBox<NoticeSigner> signerComboBox;
    private Region signerBox, pgpBox;
    private TextFieldWithCopyIcon pgpCommandTextField;
    private TextArea pgpSignatureTextArea;
    private Label signatureLabel;
    private Button publishButton;

    @Inject
    public NoticeSignerWindow(NoticeService noticeService,
                              NoticeSigners noticeSigners,
                              @Named(Config.USE_DEV_PRIVILEGE_KEYS) boolean useDevPrivilegeKeys) {
        this.noticeService = noticeService;
        this.noticeSigners = noticeSigners;
        this.useDevPrivilegeKeys = useDevPrivilegeKeys;
        type = Type.Attention;
    }

    @Override
    public void show() {
        width = 1000;
        headLine = Res.get("noticeSigner.headline");
        createGridPane();
        gridPane.setPadding(new Insets(32, 64, 32, 64));
        gridPane.getColumnConstraints().remove(1);
        gridPane.getColumnConstraints().get(0).setHalignment(HPos.LEFT);

        scrollPane = new BisqScrollPane();
        scrollPane.setContent(gridPane);
        scrollPane.setFitToWidth(true);
        scrollPane.setFitToHeight(true);
        scrollPane.setMaxHeight(Layout.MIN_WINDOW_HEIGHT - 3 * Layout.PADDING_WINDOW);
        scrollPane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);

        addHeadLine();
        addContent();
        applyStyles();
        display();
    }

    @Override
    protected Region getRootContainer() {
        return scrollPane;
    }

    @Override
    protected void setupKeyHandler(Scene scene) {
        scene.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ESCAPE) {
                event.consume();
                doClose();
            }
        });
    }


    ///////////////////////////////////////////////////////////////////////////////////////////
    // Content
    ///////////////////////////////////////////////////////////////////////////////////////////

    private void addContent() {
        GridPane.setRowIndex(content, ++rowIndex);
        gridPane.getChildren().add(content);

        addLabel().setText(Res.get("noticeSigner.info"));

        Tuple3<VBox, Label, ComboBox<NoticeType>> typeTuple =
                FormBuilder.addTopLabelComboBox(Res.get("noticeSigner.type"), "");
        content.getChildren().add(typeTuple.first);
        typeComboBox = typeTuple.third;
        typeComboBox.getItems().setAll(NoticeType.values());
        typeComboBox.setConverter(toStringConverter(NoticeTexts::getHeadline));
        currentNoticeLabel = addLabel();
        formatLabel = addLabel();
        content.getChildren().add(fieldBox);
        checkLabel = addLabel();
        addSigning();

        publishButton = new AutoTooltipButton(Res.get("noticeSigner.publish"));
        publishButton.getStyleClass().add("action-button");
        publishButton.setOnAction(event -> signAndPublish());
        closeButton = new AutoTooltipButton(Res.get("shared.close"));
        closeButton.setOnAction(event -> doClose());
        HBox hBox = new HBox(10, publishButton, closeButton);
        VBox.setMargin(hBox, new Insets(10, 0, 0, 0));
        content.getChildren().add(hBox);

        typeComboBox.getSelectionModel().selectedItemProperty()
                .addListener((observable, oldValue, newValue) -> showCurrentNotice(newValue));
        typeComboBox.getSelectionModel().select(0);
    }

    private void addSigning() {
        Tuple3<VBox, Label, ComboBox<NoticeSigner>> signerTuple =
                FormBuilder.addTopLabelComboBox(Res.get("noticeSigner.signer"), "");
        signerComboBox = signerTuple.third;
        HBox signerRow = new HBox(10, signerTuple.first, FingerprintCopy.button(signerComboBox::getValue));
        signerRow.setAlignment(Pos.BOTTOM_LEFT);
        signerBox = signerRow;
        signerComboBox.setConverter(toStringConverter(NoticeTexts::getName));
        signerComboBox.getSelectionModel().selectedItemProperty()
                .addListener((observable, oldValue, newValue) -> updateSigning());

        pgpCommandTextField = new TextFieldWithCopyIcon();
        pgpSignatureTextArea = new BisqTextArea();
        pgpSignatureTextArea.setPrefHeight(80);
        pgpSignatureTextArea.textProperty().addListener((observable, oldValue, newValue) -> updateSigning());
        pgpBox = new VBox(10,
                FormBuilder.getTopLabelWithVBox(Res.get("noticeSigner.pgp.command"), pgpCommandTextField).second,
                FormBuilder.getTopLabelWithVBox(Res.get("noticeSigner.pgp.signature"), pgpSignatureTextArea).second);

        content.getChildren().addAll(signerBox, pgpBox);
        signatureLabel = addLabel();
    }

    private static void setShown(Region region, boolean isShown) {
        region.setVisible(isShown);
        region.setManaged(isShown);
    }

    private static <T> StringConverter<T> toStringConverter(Function<T, String> toString) {
        return new StringConverter<>() {
            @Override
            public String toString(T item) {
                return item == null ? "" : toString.apply(item);
            }

            @Override
            public T fromString(String text) {
                return null;
            }
        };
    }

    private Label addLabel() {
        Label label = new Label();
        label.setWrapText(true);
        label.setMinHeight(Region.USE_PREF_SIZE);
        label.managedProperty().bind(label.textProperty().isNotEmpty());
        content.getChildren().add(label);
        return label;
    }

    // The new notice replaces the current one, so it starts with its entries
    private void showCurrentNotice(NoticeType type) {
        draft = new NoticeDraft(noticeService, type);
        textInputByKind.clear();
        checkBoxByKind.clear();
        Map<NoticeEntry.Kind, List<String>> fields = NoticeFields.toFields(draft.getCurrentContent());
        fieldBox.getChildren().setAll(NoticeFields.getKinds(type).stream()
                .map(kind -> createInput(kind, fields.getOrDefault(kind, List.of())))
                .toList());
        formatLabel.setText(Res.get("noticeSigner.format." + type.name()));
        describeCurrentNotice();
        update();

        List<NoticeSigner> signers = noticeSigners.getSigners(type);
        signerComboBox.getSelectionModel().clearSelection();
        signerComboBox.getItems().setAll(signers);
        // The developer key is the last one
        signerComboBox.getSelectionModel().select(useDevPrivilegeKeys ? signers.size() - 1 : 0);
        updateSigning();
    }

    private void describeCurrentNotice() {
        noticeService.getNotice(getType()).ifPresentOrElse(current -> {
            NoticeSigner signer = noticeService.getSigner(getType()).orElseThrow();
            currentNoticeLabel.setText(Res.get("noticeSigner.current",
                    DisplayUtils.formatDateTime(new Date(current.getDate())), NoticeTexts.getName(signer)));
            FingerprintCopy.attach(currentNoticeLabel, signer);
        }, () -> {
            currentNoticeLabel.setText(Res.get("noticeSigner.current.none"));
            FingerprintCopy.attach(currentNoticeLabel, null);
        });
    }

    private Region createInput(NoticeEntry.Kind kind, List<String> values) {
        String title = Res.get("noticeSigner.field." + kind.name());
        if (NoticeFields.isFlag(kind)) {
            CheckBox checkBox = new AutoTooltipCheckBox(title);
            checkBox.setSelected(!values.isEmpty());
            checkBox.selectedProperty().addListener((observable, oldValue, newValue) -> update());
            checkBoxByKind.put(kind, checkBox);
            return checkBox;
        }
        TextInputControl input;
        Region region;
        if (NoticeFields.isVersion(kind)) {
            InputTextField textField = new InputTextField();
            textField.setLabelFloat(true);
            textField.setPromptText(title);
            VBox.setMargin(textField, new Insets(Layout.FLOATING_LABEL_DISTANCE, 0, 0, 0));
            input = textField;
            region = textField;
        } else {
            TextArea textArea = new BisqTextArea();
            textArea.setWrapText(true);
            textArea.setPrefHeight(80);
            input = textArea;
            region = FormBuilder.getTopLabelWithVBox(title, textArea).second;
        }
        input.setText(String.join("\n", values));
        input.textProperty().addListener((observable, oldValue, newValue) -> update());
        textInputByKind.put(kind, input);
        return region;
    }

    private void update() {
        checkLabel.setText(draft.update(getFields()));
        updateSigning();
    }

    private void updateSigning() {
        Optional<Notice> notice = draft.getNotice();
        NoticeSigner signer = signerComboBox.getSelectionModel().getSelectedItem();
        setShown(signerBox, signer != null);
        setShown(pgpBox, signer != null);
        if (signer == null) {
            signatureLabel.setText(Res.get("noticeSigner.noSigner"));
            FingerprintCopy.attach(signatureLabel, null);
            publishButton.setDisable(true);
            return;
        }

        pgpCommandTextField.setText(notice
                .map(noticeToSign -> getPgpCommand(NoticeSigners.getTextToSign(noticeToSign), signer.getId()))
                .orElse(""));
        boolean hasSignature = notice.isPresent() && !pgpSignatureTextArea.getText().isBlank();
        Optional<NoticeSigner> signerOfSignature = hasSignature ?
                sign().flatMap(noticeSigners::findSigner) :
                Optional.empty();
        signatureLabel.setText(!hasSignature ? "" : signerOfSignature
                .map(key -> Res.get("noticeSigner.pgp.valid", NoticeTexts.getName(key)))
                .orElse(Res.get("noticeSigner.pgp.invalid")));
        FingerprintCopy.attach(signatureLabel, signerOfSignature.orElse(null));
        publishButton.setDisable(signerOfSignature.isEmpty());
    }

    // The exclamation mark keeps GnuPG from using a subkey of the key. The options keep it from using SHA-1 and from
    // signing the text as a text document if its configuration asks for that. Nodes would accept none of these.
    @VisibleForTesting
    static String getPgpCommand(String text, String fingerprint) {
        return "printf '%s' '" + text + "' | " +
                "gpg --digest-algo SHA256 --no-textmode --armor --detach-sign --local-user '" + fingerprint + "!'";
    }

    private void signAndPublish() {
        Optional<SignedNotice> signedNotice = sign();
        if (signedNotice.isEmpty()) {
            warn(Res.get("noticeSigner.pgp.invalid"));
            return;
        }
        draft.getWarning().ifPresentOrElse(warning -> new Popup()
                        .warning(warning + "\n\n" + Res.get("noticeSigner.publishAnyway"))
                        .actionButtonText(Res.get("noticeSigner.publish"))
                        .onAction(() -> publish(signedNotice.get()))
                        .closeButtonText(Res.get("shared.cancel"))
                        .onClose(this::blurAgain)
                        .show(),
                () -> publish(signedNotice.get()));
    }

    // Empty without a signature of a key which can sign the notice
    private Optional<SignedNotice> sign() {
        Notice notice = draft.getNotice().orElseThrow();
        try {
            SignedNotice signedNotice = NoticeSigners.withPgpSignature(notice, pgpSignatureTextArea.getText());
            return noticeSigners.findSigner(signedNotice).map(signer -> signedNotice);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private void publish(SignedNotice signedNotice) {
        try {
            draft.publish(signedNotice);
            hide();
            new Popup().feedback(Res.get("noticeSigner.published")).show();
        } catch (IllegalArgumentException e) {
            // The typed entries stay, so the changes show what the new notice removes from one which has arrived
            describeCurrentNotice();
            update();
            warn(e.getMessage());
        }
    }

    private void warn(String text) {
        new Popup().warning(text).onClose(this::blurAgain).show();
    }

    private NoticeType getType() {
        return typeComboBox.getSelectionModel().getSelectedItem();
    }

    private Map<NoticeEntry.Kind, List<String>> getFields() {
        Map<NoticeEntry.Kind, List<String>> fields = new EnumMap<>(NoticeEntry.Kind.class);
        textInputByKind.forEach((kind, input) -> fields.put(kind, NoticeFields.toValues(kind, input.getText())));
        checkBoxByKind.forEach((kind, checkBox) -> fields.put(kind, checkBox.isSelected() ? List.of("") : List.of()));
        return fields;
    }
}
