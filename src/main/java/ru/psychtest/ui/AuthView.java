package ru.psychtest.ui;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.function.Consumer;

import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import ru.psychtest.db.AuthRepository;
import ru.psychtest.model.StaffUser;

public final class AuthView extends VBox {
    private final AuthRepository repository = new AuthRepository();
    private final Consumer<StaffUser> onAuthenticated;
    private final TextField login = new TextField();
    private final TextField fullName = new TextField();
    private final PasswordField password = new PasswordField();
    private final PasswordField passwordRepeat = new PasswordField();

    public AuthView(Consumer<StaffUser> onAuthenticated) throws SQLException {
        this.onAuthenticated = onAuthenticated;
        setSpacing(10);
        setPadding(new Insets(24));
        if (repository.hasAccounts()) {
            showLogin();
        } else {
            showFirstAdminSetup();
        }
    }

    private void showLogin() {
        getChildren().setAll(
                new Label("Вход специалиста"),
                login,
                password,
                actionButton("Войти", this::authenticate));
        login.setPromptText("Логин");
        password.setPromptText("Пароль");
    }

    private void showFirstAdminSetup() {
        getChildren().setAll(
                new Label("Первый запуск: создайте учётную запись администратора"),
                login,
                fullName,
                password,
                passwordRepeat,
                actionButton("Создать администратора", this::createAdmin));
        login.setPromptText("Логин");
        fullName.setPromptText("ФИО");
        password.setPromptText("Пароль (не менее 12 символов)");
        passwordRepeat.setPromptText("Повторите пароль");
    }

    private Button actionButton(String title, Runnable action) {
        Button button = new Button(title);
        button.setDefaultButton(true);
        button.setOnAction(event -> action.run());
        return button;
    }

    private void authenticate() {
        char[] secret = password.getText().toCharArray();
        try {
            StaffUser user = repository.authenticate(login.getText().trim(), secret);
            if (user == null || user.roles().isEmpty()) {
                showError("Неверный логин/пароль или учётной записи не назначена роль.");
                return;
            }
            onAuthenticated.accept(user);
        } catch (SQLException exception) {
            showError("Не удалось выполнить вход: " + exception.getMessage());
        } finally {
            Arrays.fill(secret, '\0');
            password.clear();
        }
    }

    private void createAdmin() {
        String accountName = login.getText().trim();
        String name = fullName.getText().trim();
        char[] secret = password.getText().toCharArray();
        char[] repeated = passwordRepeat.getText().toCharArray();
        try {
            if (accountName.isBlank() || name.isBlank()) {
                showError("Заполните логин и ФИО.");
                return;
            }
            if (secret.length < 12) {
                showError("Пароль должен содержать не менее 12 символов.");
                return;
            }
            if (!Arrays.equals(secret, repeated)) {
                showError("Пароли не совпадают.");
                return;
            }
            repository.createFirstAdmin(accountName, secret, name);
            StaffUser admin = repository.authenticate(accountName, secret);
            if (admin == null) {
                showError("Администратор создан, но выполнить вход не удалось.");
                return;
            }
            onAuthenticated.accept(admin);
        } catch (SQLException exception) {
            showError("Не удалось создать администратора: " + exception.getMessage());
        } finally {
            Arrays.fill(secret, '\0');
            Arrays.fill(repeated, '\0');
            password.clear();
            passwordRepeat.clear();
        }
    }

    private void showError(String message) {
        UiDialogs.showError(this, "Ошибка", "Операция не выполнена", message);
    }
}
