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


package bisq.desktop.main.securityadvisory;

import bisq.desktop.components.AutoTooltipButton;
import bisq.desktop.components.AutoTooltipCheckBox;
import bisq.desktop.components.BisqScrollPane;
import bisq.desktop.components.BisqTextArea;
import bisq.desktop.components.InputTextField;
import bisq.desktop.components.TextFieldWithCopyIcon;
import bisq.desktop.main.MainView;
import bisq.desktop.main.overlays.Overlay;
import bisq.desktop.main.overlays.popups.Popup;
import bisq.desktop.util.FormBuilder;
import bisq.desktop.util.Layout;

import bisq.core.locale.Res;
import bisq.core.securityadvisory.SecurityAdvisory;
import bisq.core.securityadvisory.SecurityAdvisoryEntry;
import bisq.core.securityadvisory.SecurityAdvisoryService;
import bisq.core.securityadvisory.SecurityAdvisorySigner;
import bisq.core.securityadvisory.SecurityAdvisorySigners;
import bisq.core.securityadvisory.SecurityAdvisoryType;
import bisq.core.securityadvisory.SignedSecurityAdvisory;
import bisq.core.user.CookieKey;
import bisq.core.user.User;

import bisq.common.UserThread;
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

import javafx.beans.property.ReadOnlyDoubleProperty;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.value.ChangeListener;

import javafx.util.StringConverter;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import javax.annotation.Nullable;

/**
 * Here a signer creates a security advisory, signs it and publishes it. The security advisory replaces the current security advisory of its type, see
 * docs/specifications/application/security-advisories.md.
 */
public class SecurityAdvisorySignerWindow extends Overlay<SecurityAdvisorySignerWindow> {
    private final SecurityAdvisoryService securityAdvisoryService;
    private final SecurityAdvisorySigners securityAdvisorySigners;
    private final User user;
    private final boolean useDevPrivilegeKeys;

    private final VBox content = new VBox(10);
    private final VBox fieldBox = new VBox(10);
    private final Map<SecurityAdvisoryEntry.Kind, TextInputControl> textInputByKind = new EnumMap<>(SecurityAdvisoryEntry.Kind.class);
    private final Map<SecurityAdvisoryEntry.Kind, CheckBox> checkBoxByKind = new EnumMap<>(SecurityAdvisoryEntry.Kind.class);
    private ScrollPane scrollPane;
    private ComboBox<SecurityAdvisoryType> typeComboBox;
    private Label currentSecurityAdvisoryLabel, ownershipLabel, olderSecurityAdvisoriesLabel, formatLabel, checkLabel;
    private Button removeButton, removeOlderButton;
    // The signer withdraws the current security advisory with a new one without entries. What they have entered stays in
    // the hidden fields.
    private boolean isRemoving;
    // What the window shows of the chosen type, so that the signer removes exactly the ones which they have seen
    private List<SecurityAdvisoryService.OlderSecurityAdvisory> olderSecurityAdvisories = List.of();
    private SecurityAdvisoryDraft draft;
    private ComboBox<SecurityAdvisorySigner> signerComboBox;
    // Null without a main window
    @Nullable
    private ReadOnlyDoubleProperty mainWindowHeight;
    private final ChangeListener<Number> mainWindowHeightListener =
            (observable, oldValue, newValue) -> onMainWindowHeightChanged(newValue.doubleValue());
    private final ChangeListener<Number> contentHeightListener =
            (observable, oldValue, newValue) -> requestResize();
    private final ChangeListener<SecurityAdvisoryType> typeListener =
            (observable, oldValue, newValue) -> showCurrentSecurityAdvisory(newValue);
    private final ChangeListener<Object> fieldListener = (observable, oldValue, newValue) -> update();
    private final ChangeListener<SecurityAdvisorySigner> signerListener =
            (observable, oldValue, newValue) -> onSignerSelected(newValue);
    private final ChangeListener<String> pgpSignatureListener = (observable, oldValue, newValue) -> updateSigning();
    private Region signerBox, pgpBox;
    private TextFieldWithCopyIcon pgpCommandTextField;
    private TextArea pgpSignatureTextArea;
    private Label signatureLabel;
    private Button publishButton;

    @Inject
    public SecurityAdvisorySignerWindow(SecurityAdvisoryService securityAdvisoryService,
                              SecurityAdvisorySigners securityAdvisorySigners,
                              User user,
                              @Named(Config.USE_DEV_PRIVILEGE_KEYS) boolean useDevPrivilegeKeys) {
        this.securityAdvisoryService = securityAdvisoryService;
        this.securityAdvisorySigners = securityAdvisorySigners;
        this.user = user;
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
        addHeightListeners();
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

    // The window gets as high as its content, up to the height of the main window. The content changes with the type and
    // with what the signer enters.
    private void addHeightListeners() {
        mainWindowHeight = getMainWindowHeight();
        if (mainWindowHeight == null) {
            scrollPane.setMaxHeight(getMaxHeight(0));
        } else {
            scrollPane.setMaxHeight(getMaxHeight(mainWindowHeight.get()));
            mainWindowHeight.addListener(mainWindowHeightListener);
        }
        gridPane.heightProperty().addListener(contentHeightListener);
    }

    @VisibleForTesting
    @Nullable
    ReadOnlyDoubleProperty getMainWindowHeight() {
        if (owner == null) {
            owner = MainView.getRootContainer();
        }
        return owner == null || owner.getScene() == null ? null : owner.getScene().heightProperty();
    }

    private void onMainWindowHeightChanged(double height) {
        scrollPane.setMaxHeight(getMaxHeight(height));
        requestResize();
    }

    @VisibleForTesting
    static double getMaxHeight(double mainWindowHeight) {
        return Math.max(mainWindowHeight, Layout.MIN_WINDOW_HEIGHT) - 3 * Layout.PADDING_WINDOW;
    }

    @VisibleForTesting
    void requestResize() {
        UserThread.execute(this::resize);
    }

    private void resize() {
        if (stage != null && stage.isShowing()) {
            // The scroll pane itself would not consider that the texts wrap
            scrollPane.setPrefHeight(gridPane.prefHeight(width));
            stage.sizeToScene();
            layout();
        }
    }

    @Override
    protected void cleanup() {
        super.cleanup();

        if (mainWindowHeight != null) {
            mainWindowHeight.removeListener(mainWindowHeightListener);
        }
        gridPane.heightProperty().removeListener(contentHeightListener);
        typeComboBox.getSelectionModel().selectedItemProperty().removeListener(typeListener);
        signerComboBox.getSelectionModel().selectedItemProperty().removeListener(signerListener);
        pgpSignatureTextArea.textProperty().removeListener(pgpSignatureListener);
        removeFieldListeners();
    }

    private void removeFieldListeners() {
        textInputByKind.values().forEach(input -> input.textProperty().removeListener(fieldListener));
        checkBoxByKind.values().forEach(checkBox -> checkBox.selectedProperty().removeListener(fieldListener));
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

        Tuple3<VBox, Label, ComboBox<SecurityAdvisoryType>> typeTuple =
                FormBuilder.addTopLabelComboBox(Res.get("noticeSigner.type"), "");
        content.getChildren().add(typeTuple.first);
        typeComboBox = typeTuple.third;
        typeComboBox.getItems().setAll(SecurityAdvisoryType.values());
        typeComboBox.setConverter(toStringConverter(SecurityAdvisoryTexts::getHeadline));
        currentSecurityAdvisoryLabel = addLabel();
        ownershipLabel = addLabel();
        removeButton = new AutoTooltipButton();
        removeButton.setOnAction(event -> setRemoving(!isRemoving));
        content.getChildren().add(removeButton);
        olderSecurityAdvisoriesLabel = addLabel();
        removeOlderButton = new AutoTooltipButton(Res.get("noticeSigner.older.remove"));
        removeOlderButton.setOnAction(event -> removeOlderSecurityAdvisories());
        content.getChildren().add(removeOlderButton);
        formatLabel = addLabel();
        content.getChildren().add(fieldBox);
        checkLabel = addLabel();
        addSigning();

        publishButton = new AutoTooltipButton();
        publishButton.getStyleClass().add("action-button");
        publishButton.setOnAction(event -> signAndPublish());
        closeButton = new AutoTooltipButton(Res.get("shared.close"));
        closeButton.setOnAction(event -> doClose());
        HBox hBox = new HBox(10, publishButton, closeButton);
        VBox.setMargin(hBox, new Insets(10, 0, 0, 0));
        content.getChildren().add(hBox);

        typeComboBox.getSelectionModel().selectedItemProperty().addListener(typeListener);
        typeComboBox.getSelectionModel().select(0);
    }

    private void addSigning() {
        Tuple3<VBox, Label, ComboBox<SecurityAdvisorySigner>> signerTuple =
                FormBuilder.addTopLabelComboBox(Res.get("noticeSigner.signer"), "");
        signerComboBox = signerTuple.third;
        HBox signerRow = new HBox(10, signerTuple.first, FingerprintCopy.button(signerComboBox::getValue));
        signerRow.setAlignment(Pos.BOTTOM_LEFT);
        signerBox = signerRow;
        signerComboBox.setConverter(toStringConverter(SecurityAdvisoryTexts::getName));

        pgpCommandTextField = new TextFieldWithCopyIcon();
        pgpSignatureTextArea = new BisqTextArea();
        pgpSignatureTextArea.setPrefHeight(80);
        pgpSignatureTextArea.textProperty().addListener(pgpSignatureListener);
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

    // The new security advisory replaces the current one, so it starts with its entries
    private void showCurrentSecurityAdvisory(SecurityAdvisoryType type) {
        draft = new SecurityAdvisoryDraft(securityAdvisoryService, type);
        removeFieldListeners();
        textInputByKind.clear();
        checkBoxByKind.clear();
        Map<SecurityAdvisoryEntry.Kind, List<String>> fields = SecurityAdvisoryFields.toFields(draft.getCurrentContent());
        fieldBox.getChildren().setAll(SecurityAdvisoryFields.getKinds(type).stream()
                .map(kind -> createInput(kind, fields.getOrDefault(kind, List.of())))
                .toList());
        isRemoving = false;
        showSigners(securityAdvisorySigners.getSigners(type));
        describeExistingSecurityAdvisories();
        showForm();
        update();
    }

    private void setRemoving(boolean isRemoving) {
        this.isRemoving = isRemoving;
        showForm();
        update();
    }

    private void showForm() {
        setShown(fieldBox, !isRemoving);
        formatLabel.setText(Res.get(isRemoving ? "noticeSigner.remove.info" : "noticeSigner.format." + getType().name()));
        removeButton.setText(Res.get(isRemoving ? "noticeSigner.remove.cancel" : "noticeSigner.remove"));
        publishButton.setText(getPublishText());
    }

    private String getPublishText() {
        return Res.get(isRemoving ? "noticeSigner.remove.publish" : "noticeSigner.publish");
    }

    // Only a choice of the signer is stored, and not the one which the window makes for a type without the stored key
    private void showSigners(List<SecurityAdvisorySigner> signers) {
        ReadOnlyObjectProperty<SecurityAdvisorySigner> selectedSigner = signerComboBox.getSelectionModel().selectedItemProperty();
        selectedSigner.removeListener(signerListener);
        signerComboBox.getSelectionModel().clearSelection();
        signerComboBox.getItems().setAll(signers);
        String storedKey = user.getCookie().get(CookieKey.SECURITY_ADVISORY_SIGNER_KEY);
        signers.stream()
                .filter(signer -> signer.getId().equals(storedKey))
                .findFirst()
                .ifPresentOrElse(signer -> signerComboBox.getSelectionModel().select(signer),
                        // The developer key is the last one
                        () -> signerComboBox.getSelectionModel().select(useDevPrivilegeKeys ? signers.size() - 1 : 0));
        selectedSigner.addListener(signerListener);
    }

    private void onSignerSelected(SecurityAdvisorySigner signer) {
        if (signer != null) {
            user.getCookie().put(CookieKey.SECURITY_ADVISORY_SIGNER_KEY, signer.getId());
            user.requestPersistence();
        }
        describeOwnership();
        update();
    }

    // The current one of the type, and the older ones of this node which its P2P data still contain
    private void describeExistingSecurityAdvisories() {
        securityAdvisoryService.getSecurityAdvisory(getType()).ifPresentOrElse(current -> {
            SecurityAdvisorySigner signer = securityAdvisoryService.getSigner(getType()).orElseThrow();
            currentSecurityAdvisoryLabel.setText(hasFields(current) ?
                    SecurityAdvisoryTexts.getCurrent(current.getDate(), signer) :
                    SecurityAdvisoryTexts.getRemoved(current.getDate(), signer));
            FingerprintCopy.attach(currentSecurityAdvisoryLabel, signer);
        }, () -> {
            currentSecurityAdvisoryLabel.setText(Res.get("noticeSigner.current.none"));
            FingerprintCopy.attach(currentSecurityAdvisoryLabel, null);
        });
        describeOwnership();
        describeOlderSecurityAdvisories();
    }

    // Bisq does not know which of the keys the signer has, so the selected one counts
    private void describeOwnership() {
        Optional<Boolean> isMine = securityAdvisoryService.getSecurityAdvisory(getType())
                .filter(SecurityAdvisorySignerWindow::hasFields)
                .flatMap(current -> securityAdvisoryService.getSigner(getType()))
                .map(this::isSelected);
        ownershipLabel.setText(isMine
                .map(mine -> Res.get(mine ? "noticeSigner.current.mine" : "noticeSigner.current.notMine"))
                .orElse(""));
        boolean canRemove = isMine.orElse(false);
        setShown(removeButton, canRemove);
        if (isRemoving && !canRemove) {
            isRemoving = false;
            showForm();
        }
    }

    // One without fields only withdraws the one before
    private static boolean hasFields(SecurityAdvisory securityAdvisory) {
        return SecurityAdvisoryFields.hasFields(securityAdvisory.getContent());
    }

    private boolean isSelected(SecurityAdvisorySigner signer) {
        SecurityAdvisorySigner selectedSigner = signerComboBox.getSelectionModel().getSelectedItem();
        return selectedSigner != null && selectedSigner.getId().equals(signer.getId());
    }

    private void describeOlderSecurityAdvisories() {
        olderSecurityAdvisories = securityAdvisoryService.getMyOlderSecurityAdvisories(getType());
        boolean hasOlder = !olderSecurityAdvisories.isEmpty();
        olderSecurityAdvisoriesLabel.setText(hasOlder ?
                SecurityAdvisoryTexts.getOlderSecurityAdvisories(olderSecurityAdvisories,
                        securityAdvisoryService.getSigner(getType()).orElseThrow()) :
                securityAdvisoryService.getSecurityAdvisory(getType())
                        .map(current -> Res.get("noticeSigner.older.none"))
                        .orElse(""));
        setShown(removeOlderButton, hasOlder);
    }

    private void removeOlderSecurityAdvisories() {
        try {
            int numRemoved = securityAdvisoryService.removeMyOlderSecurityAdvisories(getType(),
                    draft.getBaseSecurityAdvisoryId(),
                    olderSecurityAdvisories);
            describeOlderSecurityAdvisories();
            if (!olderSecurityAdvisories.isEmpty()) {
                warn(Res.get("noticeSigner.older.notRemoved"));
            } else if (numRemoved > 0) {
                olderSecurityAdvisoriesLabel.setText(Res.get("noticeSigner.older.removed", numRemoved));
            }
        } catch (IllegalArgumentException e) {
            // Another security advisory can have arrived, so the window shows the current ones and the draft starts
            // from the current one before the signer tries again
            draft.startFromCurrentSecurityAdvisory();
            describeExistingSecurityAdvisories();
            update();
            warn(e.getMessage());
        }
    }

    private Region createInput(SecurityAdvisoryEntry.Kind kind, List<String> values) {
        String title = Res.get("noticeSigner.field." + kind.name());
        if (SecurityAdvisoryFields.isFlag(kind)) {
            CheckBox checkBox = new AutoTooltipCheckBox(title);
            checkBox.setSelected(!values.isEmpty());
            checkBox.selectedProperty().addListener(fieldListener);
            checkBoxByKind.put(kind, checkBox);
            return checkBox;
        }
        TextInputControl input;
        Region region;
        if (SecurityAdvisoryFields.isVersion(kind)) {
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
        input.textProperty().addListener(fieldListener);
        textInputByKind.put(kind, input);
        return region;
    }

    private void update() {
        checkLabel.setText(draft.update(getFields()));
        updateSigning();
    }

    private void updateSigning() {
        Optional<SecurityAdvisory> securityAdvisory = draft.getSecurityAdvisory();
        SecurityAdvisorySigner signer = signerComboBox.getSelectionModel().getSelectedItem();
        setShown(signerBox, signer != null);
        setShown(pgpBox, signer != null);
        if (signer == null) {
            signatureLabel.setText(Res.get("noticeSigner.noSigner"));
            FingerprintCopy.attach(signatureLabel, null);
            publishButton.setDisable(true);
            return;
        }

        pgpCommandTextField.setText(securityAdvisory
                .map(securityAdvisoryToSign -> getPgpCommand(SecurityAdvisorySigners.getTextToSign(securityAdvisoryToSign), signer.getId()))
                .orElse(""));
        boolean hasSignature = securityAdvisory.isPresent() && !pgpSignatureTextArea.getText().isBlank();
        Optional<SecurityAdvisorySigner> signerOfSignature = hasSignature ?
                sign().flatMap(securityAdvisorySigners::findSigner) :
                Optional.empty();
        signatureLabel.setText(!hasSignature ? "" : signerOfSignature
                .map(SecurityAdvisoryTexts::getValidSignature)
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
        Optional<SignedSecurityAdvisory> signedSecurityAdvisory = sign();
        if (signedSecurityAdvisory.isEmpty()) {
            warn(Res.get("noticeSigner.pgp.invalid"));
            return;
        }
        draft.getWarning().ifPresentOrElse(warning -> new Popup()
                        .warning(warning + "\n\n" + Res.get(isRemoving ? "noticeSigner.remove.anyway" : "noticeSigner.publishAnyway"))
                        .actionButtonText(getPublishText())
                        .onAction(() -> publish(signedSecurityAdvisory.get()))
                        .closeButtonText(Res.get("shared.cancel"))
                        .onClose(this::blurAgain)
                        .show(),
                () -> publish(signedSecurityAdvisory.get()));
    }

    // Empty without a signature of a key which can sign the security advisory
    private Optional<SignedSecurityAdvisory> sign() {
        SecurityAdvisory securityAdvisory = draft.getSecurityAdvisory().orElseThrow();
        try {
            SignedSecurityAdvisory signedSecurityAdvisory = SecurityAdvisorySigners.withPgpSignature(securityAdvisory, pgpSignatureTextArea.getText());
            return securityAdvisorySigners.findSigner(signedSecurityAdvisory).map(signer -> signedSecurityAdvisory);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private void publish(SignedSecurityAdvisory signedSecurityAdvisory) {
        try {
            int numRemoved = draft.publish(signedSecurityAdvisory);
            hide();
            confirm(SecurityAdvisoryTexts.getPublished(isRemoving, numRemoved));
        } catch (IllegalArgumentException e) {
            // The typed entries stay, so the changes show what the new security advisory removes from one which has arrived
            describeExistingSecurityAdvisories();
            update();
            warn(e.getMessage());
        }
    }

    @VisibleForTesting
    void confirm(String text) {
        new Popup().feedback(text).show();
    }

    @VisibleForTesting
    void warn(String text) {
        new Popup().warning(text).onClose(this::blurAgain).show();
    }

    private SecurityAdvisoryType getType() {
        return typeComboBox.getSelectionModel().getSelectedItem();
    }

    private Map<SecurityAdvisoryEntry.Kind, List<String>> getFields() {
        if (isRemoving) {
            return Map.of();
        }
        Map<SecurityAdvisoryEntry.Kind, List<String>> fields = new EnumMap<>(SecurityAdvisoryEntry.Kind.class);
        textInputByKind.forEach((kind, input) -> fields.put(kind, SecurityAdvisoryFields.toValues(kind, input.getText())));
        checkBoxByKind.forEach((kind, checkBox) -> fields.put(kind, checkBox.isSelected() ? List.of("") : List.of()));
        return fields;
    }
}
