package ru.psychtest.ui;

import java.sql.SQLException;
import java.util.function.Function;

import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import ru.psychtest.db.RespondentRepository;
import ru.psychtest.db.ParticipantAccountRepository;
import ru.psychtest.model.Respondent;
import ru.psychtest.model.StaffUser;

public final class RespondentView extends VBox {
    private final RespondentRepository repository = new RespondentRepository();
    private final ParticipantAccountRepository accountRepository = new ParticipantAccountRepository();
    private final StaffUser currentUser;
    private final TableView<Respondent> table = new TableView<>();
    private final Label status = new Label();
    private final TextField pseudonym = new TextField();
    private final TextField birthYear = new TextField();
    private final ChoiceBox<String> gender = new ChoiceBox<>(
            FXCollections.observableArrayList("", "Женский", "Мужской", "Другое", "Не указано"));
    private final CheckBox consent = new CheckBox("Согласие получено");
    private final Button saveButton = new Button("Добавить");
    private final TextField accountLogin = new TextField();
    private final PasswordField accountPassword = new PasswordField();
    private Long selectedRespondentId;

    public RespondentView(StaffUser currentUser) {
        this.currentUser = currentUser;
        setSpacing(12);
        setPadding(new Insets(16));
        configureTable();
        configureForm();
        accountLogin.setPromptText("Логин клиента");
        accountPassword.setPromptText("Временный пароль (от 12 символов)");
        Button createAccount = new Button("Создать аккаунт клиента");
        createAccount.setOnAction(event -> createAccount());
        HBox accountForm = new HBox(8, accountLogin, accountPassword, createAccount);
        table.getSelectionModel().selectedItemProperty().addListener(
                (observable, previous, selected) -> editSelected(selected));
        getChildren().addAll(
                new Label("Обследуемые"),
                table,
                new Label("Профиль обследуемого"),
                form(),
                new Label("Личный кабинет клиента"),
                accountForm,
                status);
        refresh();
    }

    private final HBox formRow = new HBox(8);

    private HBox form() {
        pseudonym.setPromptText("Псевдоним");
        birthYear.setPromptText("Год рождения (необязательно)");
        gender.setValue("");
        saveButton.setOnAction(event -> saveRespondent());
        Button clearButton = new Button("Очистить");
        clearButton.setOnAction(event -> clearForm());
        formRow.getChildren().setAll(pseudonym, birthYear, gender, consent, saveButton, clearButton);
        return formRow;
    }

    private void configureForm() {
        pseudonym.setPrefWidth(140);
        birthYear.setPrefWidth(170);
    }

    private void configureTable() {
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        table.getColumns().add(column("ID", Respondent::id, 70));
        table.getColumns().add(column("Псевдоним", Respondent::pseudonym, 180));
        table.getColumns().add(column("Год рождения", respondent ->
                respondent.birthYear() == null ? "—" : respondent.birthYear().toString(), 130));
        table.getColumns().add(column("Пол", respondent -> genderTitle(respondent.gender()), 120));
        table.getColumns().add(column("Согласие", respondent ->
                respondent.consentSigned() ? "Да" : "Нет", 120));
        table.setPrefHeight(360);
    }

    private <T> TableColumn<Respondent, T> column(
            String title, Function<Respondent, T> value, double width) {
        TableColumn<Respondent, T> column = new TableColumn<>(title);
        column.setCellValueFactory(cell ->
                new javafx.beans.property.ReadOnlyObjectWrapper<>(value.apply(cell.getValue())));
        column.setPrefWidth(width);
        return column;
    }

    private String genderTitle(String code) {
        if (code == null) {
            return "—";
        }
        return switch (code) {
            case "female" -> "Женский";
            case "male" -> "Мужской";
            case "other" -> "Другое";
            case "unspecified" -> "Не указано";
            default -> code;
        };
    }

    private void saveRespondent() {
        String name = pseudonym.getText().trim();
        if (name.isEmpty()) {
            showError("Введите псевдоним обследуемого.");
            return;
        }

        Integer year = null;
        if (!birthYear.getText().isBlank()) {
            try {
                year = Integer.valueOf(birthYear.getText().trim());
                if (year < 1900 || year > 2100) {
                    showError("Год рождения должен быть в диапазоне 1900–2100.");
                    return;
                }
            } catch (NumberFormatException exception) {
                showError("Год рождения должен быть целым числом.");
                return;
            }
        }

        try {
            if (selectedRespondentId == null) {
                repository.create(name, year, genderCode(gender.getValue()), consent.isSelected());
            } else {
                repository.update(
                        selectedRespondentId, name, year, genderCode(gender.getValue()), consent.isSelected());
            }
            clearForm();
            refresh();
        } catch (SQLException exception) {
            showError("Не удалось сохранить профиль: " + exception.getMessage());
        }
    }

    private void createAccount() {
        if (selectedRespondentId == null) {
            showError("Сначала выберите сохранённый профиль клиента.");
            return;
        }
        String login = accountLogin.getText().trim();
        char[] secret = accountPassword.getText().toCharArray();
        try {
            if (login.isBlank()) {
                showError("Введите логин клиента.");
                return;
            }
            if (secret.length < 12) {
                showError("Временный пароль должен содержать не менее 12 символов.");
                return;
            }
            accountRepository.create(currentUser.id(), selectedRespondentId, login, secret);
            accountLogin.clear();
            accountPassword.clear();
            status.setText("Личный аккаунт создан. Передайте клиенту логин и пароль безопасным способом.");
        } catch (SQLException exception) {
            showError("Не удалось создать личный аккаунт: " + exception.getMessage());
        } finally {
            java.util.Arrays.fill(secret, '\0');
        }
    }

    private void editSelected(Respondent respondent) {
        if (respondent == null) {
            return;
        }
        selectedRespondentId = respondent.id();
        pseudonym.setText(respondent.pseudonym());
        birthYear.setText(respondent.birthYear() == null ? "" : respondent.birthYear().toString());
        gender.setValue(genderTitle(respondent.gender()));
        consent.setSelected(respondent.consentSigned());
        saveButton.setText("Сохранить");
    }

    private void clearForm() {
        selectedRespondentId = null;
        table.getSelectionModel().clearSelection();
        pseudonym.clear();
        birthYear.clear();
        gender.setValue("");
        consent.setSelected(false);
        accountLogin.clear();
        accountPassword.clear();
        saveButton.setText("Добавить");
    }

    private void refresh() {
        try {
            table.setItems(FXCollections.observableArrayList(repository.findAll()));
            status.setText("Профилей: " + table.getItems().size());
        } catch (SQLException exception) {
            status.setText("Не удалось загрузить профили.");
            showError(exception.getMessage());
        }
    }

    private void showError(String message) {
        UiDialogs.showError(this, "Ошибка", "Операция не выполнена", message);
    }

    private String genderCode(String selectedGender) {
        return switch (selectedGender == null ? "" : selectedGender) {
            case "Женский" -> "female";
            case "Мужской" -> "male";
            case "Другое" -> "other";
            case "Не указано" -> "unspecified";
            default -> null;
        };
    }
}
