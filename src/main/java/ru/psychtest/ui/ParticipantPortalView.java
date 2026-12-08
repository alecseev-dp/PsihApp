package ru.psychtest.ui;

import java.sql.SQLException;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import ru.psychtest.db.RemoteApiClient;
import ru.psychtest.model.RemoteAssignmentSummary;
import ru.psychtest.model.RemoteTestPlan;
import ru.psychtest.service.ClientCompatibility;

public final class ParticipantPortalView extends VBox {
    private final Consumer<TestRunnerView> onTestStarted;
    private final Runnable onExit;
    private final VBox body = new VBox(12);
    private final Label status = new Label();
    private RemoteApiClient api;
    private TableView<RemoteAssignmentSummary> assignments;
    private String loginName;

    public ParticipantPortalView(Consumer<TestRunnerView> onTestStarted, Runnable onExit) {
        this.onTestStarted = onTestStarted;
        this.onExit = onExit;
        setSpacing(14);
        setPadding(new Insets(24));
        getChildren().add(body);
        showLogin();
    }

    public void showResultSummary(String summary) {
        if (api != null) {
            showAssignments(summary);
        }
    }

    private void showLogin() {
        TextField login = new TextField();
        login.setPromptText("Логин");
        login.setMaxWidth(360);
        PasswordField password = new PasswordField();
        password.setPromptText("Пароль");
        password.setMaxWidth(360);
        Button enter = new Button("Войти в личный кабинет");
        enter.setDefaultButton(true);
        enter.setOnAction(event -> authenticate(login, password));
        Button back = new Button("На главную");
        back.setOnAction(event -> onExit.run());
        status.setWrapText(true);
        body.getChildren().setAll(
                new Label("Личный кабинет клиента"),
                new Label("Введите данные, выданные специалистом."),
                login,
                password,
                enter,
                back,
                status);
    }

    private void authenticate(TextField login, PasswordField password) {
        char[] secret = password.getText().toCharArray();
        try {
            api = RemoteApiClient.fromEnvironment();
            RemoteApiClient.LoginResult session = api.login(login.getText().trim(), secret);
            loginName = session.login();
            showAssignments("");
        } catch (SQLException exception) {
            status.setText(exception.getMessage());
        } finally {
            java.util.Arrays.fill(secret, '\0');
            password.clear();
        }
    }

    private void showAssignments(String notice) {
        assignments = new TableView<>();
        assignments.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        assignments.setPlaceholder(new Label("Нет назначенных дистанционных тестирований."));
        assignments.getColumns().add(column("Назначение", RemoteAssignmentSummary::assignmentId));
        assignments.getColumns().add(column("Специалист", RemoteAssignmentSummary::specialistName));
        assignments.getColumns().add(column("Методик", RemoteAssignmentSummary::methodCount));
        assignments.getColumns().add(column("Статус", row ->
                "assigned".equals(row.status()) ? "Ожидает прохождения" : "Уже начато"));
        assignments.getColumns().add(column("Создано", RemoteAssignmentSummary::createdAt));
        assignments.setPrefHeight(300);
        VBox.setVgrow(assignments, Priority.ALWAYS);

        Button refresh = new Button("Обновить список");
        refresh.setOnAction(event -> reloadAssignments());
        Button start = new Button("Начать выбранное тестирование");
        start.setDisable(true);
        assignments.getSelectionModel().selectedItemProperty().addListener((observable, old, selected) -> {
            boolean canStart = selected != null && "assigned".equals(selected.status());
            start.setDisable(!canStart);
            if (selected != null && "in_progress".equals(selected.status())) {
                status.setText("Это тестирование уже начато. Для продолжения обратитесь к специалисту.");
            }
        });
        start.setOnAction(event -> startSelected());
        Button logout = new Button("Выйти из аккаунта");
        logout.setOnAction(event -> logout());
        HBox actions = new HBox(8, start, refresh, logout);
        status.setText(notice);
        status.setWrapText(true);
        body.getChildren().setAll(
                new Label("Здравствуйте, " + loginName),
                new Label("Дистанционные назначения специалиста"),
                assignments,
                actions,
                status);
        reloadAssignments();
    }

    private void logout() {
        try {
            api.logout();
        } catch (SQLException exception) {
            status.setText("Не удалось завершить сеанс на сервере: " + exception.getMessage());
            return;
        }
        api = null;
        loginName = null;
        onExit.run();
    }

    private <T> TableColumn<RemoteAssignmentSummary, T> column(
            String title, Function<RemoteAssignmentSummary, T> value) {
        TableColumn<RemoteAssignmentSummary, T> column = new TableColumn<>(title);
        column.setCellValueFactory(cell ->
                new javafx.beans.property.ReadOnlyObjectWrapper<>(value.apply(cell.getValue())));
        return column;
    }

    private void reloadAssignments() {
        if (api == null) {
            return;
        }
        try {
            List<RemoteAssignmentSummary> available = api.assignments();
            assignments.setItems(FXCollections.observableArrayList(available));
            if (available.isEmpty() && status.getText().isBlank()) {
                status.setText("Ожидайте, пока специалист назначит тестирование.");
            }
        } catch (SQLException exception) {
            status.setText("Не удалось обновить назначения: " + exception.getMessage());
        }
    }

    private void startSelected() {
        RemoteAssignmentSummary selected = assignments.getSelectionModel().getSelectedItem();
        if (selected == null) {
            status.setText("Выберите назначение из списка.");
            return;
        }
        if (!"assigned".equals(selected.status())) {
            status.setText("Это назначение уже запущено. Обратитесь к специалисту.");
            return;
        }
        List<String> compatibilityIssues = ClientCompatibility.checkCurrentDevice();
        if (!compatibilityIssues.isEmpty()) {
            status.setText("Это устройство не соответствует требованиям:\n"
                    + String.join("\n", compatibilityIssues));
            return;
        }
        try {
            RemoteTestPlan plan = api.startAssignment(selected.assignmentId());
            onTestStarted.accept(new TestRunnerView(plan.methods(), plan.sessionId(), api));
        } catch (SQLException exception) {
            status.setText("Не удалось начать тестирование: " + exception.getMessage());
        }
    }
}
