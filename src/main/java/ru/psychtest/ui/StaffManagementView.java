package ru.psychtest.ui;

import java.sql.SQLException;
import java.util.function.Function;

import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import ru.psychtest.db.AuthRepository;
import ru.psychtest.db.AuthRepository.StaffAccount;

public final class StaffManagementView extends VBox {
    private final AuthRepository repository = new AuthRepository();
    private final TableView<StaffAccount> table = new TableView<>();
    private final TextField login = new TextField();
    private final TextField fullName = new TextField();
    private final PasswordField password = new PasswordField();
    private final ChoiceBox<String> role = new ChoiceBox<>(
            FXCollections.observableArrayList("SPECIALIST", "ADMIN"));

    public StaffManagementView() {
        setSpacing(12);
        setPadding(new Insets(16));
        configureTable();
        login.setPromptText("Логин");
        fullName.setPromptText("ФИО");
        password.setPromptText("Пароль (не менее 12 символов)");
        role.setValue("SPECIALIST");
        Button create = new Button("Создать учётную запись");
        create.setOnAction(event -> createAccount());
        HBox form = new HBox(8, login, fullName, password, role, create);
        getChildren().addAll(
                new Label("Учётные записи сотрудников"),
                table,
                new Label("Новая учётная запись"),
                form);
        reload();
    }

    private void configureTable() {
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        table.getColumns().add(column("ID", StaffAccount::id));
        table.getColumns().add(column("Логин", StaffAccount::login));
        table.getColumns().add(column("ФИО", StaffAccount::fullName));
        table.getColumns().add(column("Роли", StaffAccount::roles));
        table.getColumns().add(column("Активна", account -> account.active() ? "Да" : "Нет"));
        table.setPrefHeight(300);
    }

    private <T> TableColumn<StaffAccount, T> column(
            String title, Function<StaffAccount, T> value) {
        TableColumn<StaffAccount, T> column = new TableColumn<>(title);
        column.setCellValueFactory(cell ->
                new javafx.beans.property.ReadOnlyObjectWrapper<>(value.apply(cell.getValue())));
        return column;
    }

    private void createAccount() {
        String accountLogin = login.getText().trim();
        String name = fullName.getText().trim();
        char[] secret = password.getText().toCharArray();
        try {
            if (accountLogin.isBlank() || name.isBlank()) {
                showError("Заполните логин и ФИО.");
                return;
            }
            if (secret.length < 12) {
                showError("Пароль должен содержать не менее 12 символов.");
                return;
            }
            repository.createStaffUser(accountLogin, name, secret, role.getValue());
            login.clear();
            fullName.clear();
            password.clear();
            reload();
        } catch (SQLException exception) {
            showError("Не удалось создать учётную запись: " + exception.getMessage());
        } finally {
            java.util.Arrays.fill(secret, '\0');
        }
    }

    private void reload() {
        try {
            table.setItems(FXCollections.observableArrayList(repository.findStaffAccounts()));
        } catch (SQLException exception) {
            showError("Не удалось загрузить учётные записи: " + exception.getMessage());
        }
    }

    private void showError(String message) {
        UiDialogs.showError(
                this, "Управление учётными записями", "Операция не выполнена", message);
    }
}
