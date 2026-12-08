package ru.psychtest;

import java.sql.SQLException;

import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import ru.psychtest.db.Database;
import ru.psychtest.ui.AuthView;
import ru.psychtest.ui.ParticipantPortalView;
import ru.psychtest.ui.UiDialogs;
import ru.psychtest.ui.WorkplaceView;

public final class PsychTestApplication extends Application {
    @Override
    public void start(Stage stage) {
        BorderPane root = new BorderPane();
        Label status = new Label("Выберите вход сотрудника или клиента.");
        showHome(root, status);
        stage.setTitle("Психофизиологическое тестирование");
        stage.setScene(new Scene(root, 1000, 680));
        stage.show();
    }

    private void showHome(BorderPane root, Label status) {
        status.setText("Выберите вход сотрудника или клиента.");
        Button staffLogin = new Button("Вход сотрудника");
        staffLogin.setOnAction(event -> connect(root, status));
        Button participantLogin = new Button("Личный кабинет клиента");
        participantLogin.setOnAction(event -> {
            status.setText("Подключение клиента выполняется через защищённый API.");
            openParticipantPortal(root, status);
        });
        VBox header = new VBox(
                8,
                new Label("Психофизиологическое тестирование"),
                status,
                new HBox(8, staffLogin, participantLogin));
        header.setPadding(new Insets(16));
        root.setTop(header);
        root.setCenter(new Label("Выберите вход сотрудника или личный кабинет клиента."));
    }

    private void openParticipantPortal(BorderPane root, Label status) {
        root.setTop(null);
        java.util.concurrent.atomic.AtomicReference<ParticipantPortalView> portalReference =
                new java.util.concurrent.atomic.AtomicReference<>();
        ParticipantPortalView portal = new ParticipantPortalView(runner -> {
            runner.setOnFinished(summary -> {
                ParticipantPortalView currentPortal = portalReference.get();
                currentPortal.showResultSummary(summary);
                root.setCenter(currentPortal);
            });
            root.setCenter(runner);
        }, () -> showHome(root, status));
        portalReference.set(portal);
        root.setCenter(portal);
    }

    private void connect(BorderPane root, Label status) {
        try (var connection = Database.openConnection()) {
            status.setText("PostgreSQL: " + connection.getMetaData().getDatabaseProductVersion());
            root.setCenter(new AuthView(user -> {
                root.setTop(null);
                root.setCenter(new WorkplaceView(user, () -> showHome(root, status)));
            }));
        } catch (SQLException | IllegalStateException exception) {
            status.setText("Подключение не выполнено.");
            showError(root, "Не удалось открыть приложение", exception.getMessage());
        }
    }

    private void showError(BorderPane owner, String header, String message) {
        UiDialogs.showError(
                owner, "Ошибка подключения к PostgreSQL", header, message);
    }

    public static void main(String[] args) {
        launch(args);
    }
}
