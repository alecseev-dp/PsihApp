package ru.psychtest.ui;

import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Dialog;
import javafx.scene.layout.Region;
import javafx.stage.Modality;
import javafx.stage.Window;

public final class UiDialogs {
    private UiDialogs() {
    }

    public static void showError(Node owner, String title, String header, String message) {
        showAlert(owner, Alert.AlertType.ERROR, title, header, message);
    }

    public static void showAlert(
            Node owner,
            Alert.AlertType type,
            String title,
            String header,
            String message) {
        Alert alert = new Alert(type);
        prepare(alert, owner);
        alert.setTitle(title);
        alert.setHeaderText(header);
        alert.setContentText(message);
        alert.getDialogPane().setPrefWidth(460);
        alert.getDialogPane().setMinWidth(Region.USE_PREF_SIZE);
        alert.getDialogPane().setMaxWidth(620);
        alert.showAndWait();
    }

    public static void prepare(Dialog<?> dialog, Node owner) {
        Window ownerWindow = owner == null || owner.getScene() == null
                ? Window.getWindows().stream()
                        .filter(Window::isShowing)
                        .filter(Window::isFocused)
                        .findFirst()
                        .orElse(null)
                : owner.getScene().getWindow();
        if (ownerWindow == null) {
            dialog.initModality(Modality.APPLICATION_MODAL);
        } else {
            dialog.initOwner(ownerWindow);
            dialog.initModality(Modality.WINDOW_MODAL);
        }
        dialog.setResizable(false);
    }
}
