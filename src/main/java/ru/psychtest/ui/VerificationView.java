package ru.psychtest.ui;

import java.sql.SQLException;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Function;

import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import ru.psychtest.db.DiagnosticRepository;
import ru.psychtest.model.RemoteSessionPending;
import ru.psychtest.model.StaffUser;

public final class VerificationView extends BorderPane {
    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");
    private final DiagnosticRepository repository = new DiagnosticRepository();
    private final StaffUser specialist;
    private final TableView<RemoteSessionPending> table = new TableView<>();

    public VerificationView(StaffUser specialist) {
        this.specialist = specialist;
        setPadding(new Insets(16));
        configureTable();

        Button refresh = new Button("Обновить список");
        refresh.setOnAction(event -> reload());
        Button accept = new Button("Подтвердить валидность");
        accept.setOnAction(event -> verify(true));
        Button reject = new Button("Отклонить сессию");
        reject.setOnAction(event -> verify(false));
        setTop(new HBox(8, refresh, accept, reject));
        setCenter(new VBox(10, table));
        reload();
    }

    private void configureTable() {
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        table.setPlaceholder(new javafx.scene.control.Label("Нет сессий, ожидающих верификации."));
        table.getColumns().add(column("Сессия", RemoteSessionPending::sessionId));
        table.getColumns().add(column("Код обследуемого", RemoteSessionPending::respondentCode));
        table.getColumns().add(column("Возрастная группа", RemoteSessionPending::ageGroup));
        table.getColumns().add(column("Пол", RemoteSessionPending::gender));
        table.getColumns().add(column("Завершена", row -> DATE_FORMAT.format(row.finishedAt())));
        table.getColumns().add(column("Специалист", RemoteSessionPending::specialistName));
        table.getColumns().add(column("Контекст", RemoteSessionPending::contextFactors));
        table.getColumns().add(column("Первичная валидность",
                row -> row.primaryValidity() ? "Предварительно валидна" : "Есть замечания"));
    }

    private <T> TableColumn<RemoteSessionPending, T> column(
            String title, Function<RemoteSessionPending, T> value) {
        TableColumn<RemoteSessionPending, T> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new javafx.beans.property.ReadOnlyObjectWrapper<>(
                value.apply(cell.getValue())));
        return column;
    }

    private void reload() {
        try {
            List<RemoteSessionPending> pending = repository.findRemoteSessionsPending();
            table.setItems(FXCollections.observableArrayList(pending));
        } catch (SQLException exception) {
            showError("Не удалось загрузить очередь верификации: " + exception.getMessage());
        }
    }

    private void verify(boolean valid) {
        RemoteSessionPending selected = table.getSelectionModel().getSelectedItem();
        if (selected == null) {
            showError("Выберите дистанционную сессию.");
            return;
        }

        TextInputDialog dialog = new TextInputDialog();
        UiDialogs.prepare(dialog, this);
        dialog.setTitle(valid ? "Подтверждение сессии" : "Отклонение сессии");
        dialog.setHeaderText("Введите заключение специалиста");
        dialog.setContentText("Заключение:");
        String conclusion = dialog.showAndWait().orElse("").trim();
        if (conclusion.isBlank()) {
            return;
        }

        try {
            repository.verifyRemoteSession(
                    selected.sessionId(), specialist.id(), valid, conclusion);
            String refreshWarning = "";
            try {
                repository.refreshAnalyticsViews();
            } catch (SQLException exception) {
                refreshWarning = "\nВерификация сохранена, но витрина динамики не обновлена: "
                        + exception.getMessage();
            }
            reload();
            UiDialogs.showAlert(
                    this,
                    refreshWarning.isEmpty()
                            ? Alert.AlertType.INFORMATION : Alert.AlertType.WARNING,
                    "Верификация сохранена",
                    valid ? "Сессия подтверждена" : "Сессия отклонена",
                    refreshWarning.isEmpty()
                    ? "Заключение сохранено."
                    : refreshWarning.trim());
        } catch (SQLException exception) {
            showError("Не удалось выполнить верификацию: " + exception.getMessage());
        }
    }

    private void showError(String message) {
        UiDialogs.showError(this, "Ошибка верификации", "Операция не выполнена", message);
    }
}
