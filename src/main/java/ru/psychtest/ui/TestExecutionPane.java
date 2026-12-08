package ru.psychtest.ui;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextAlignment;
import ru.psychtest.db.TestRepository;
import ru.psychtest.model.TestMethod;
import ru.psychtest.model.TestTrial;
import ru.psychtest.model.TremometryPathPoint;

abstract class TestExecutionPane extends VBox {
    protected final TestMethod method;
    protected final long sessionId;
    protected final TestRepository repository;
    private final Consumer<String> onSaved;
    private final Runnable onCancelled;
    private final boolean completesSession;
    private final Button cancel = new Button("Отменить тест");
    private final Button continueTest = new Button("Продолжить тестирование");
    private final Button confirmCancel = new Button("Да, отменить");
    private final VBox cancelConfirmation = new VBox(10);
    private final Button retrySave = new Button("Повторить сохранение результата");
    protected final Label status = new Label();
    private Runnable pendingSave;

    TestExecutionPane(
            TestMethod method,
            long sessionId,
            TestRepository repository,
            boolean completesSession,
            Consumer<String> onSaved,
            Runnable onCancelled) {
        this.method = method;
        this.sessionId = sessionId;
        this.repository = repository;
        this.completesSession = completesSession;
        this.onSaved = onSaved;
        this.onCancelled = onCancelled;
        setSpacing(16);
        setPadding(new Insets(24));
        setAlignment(Pos.TOP_CENTER);
        Label title = new Label(method.title());
        title.setStyle("-fx-font-size: 20px; -fx-font-weight: normal;");
        Label instruction = new Label(method.instruction() == null ? "" : method.instruction());
        instruction.setWrapText(true);
        instruction.setTextAlignment(TextAlignment.CENTER);
        instruction.setMaxWidth(1000);
        instruction.setStyle("-fx-font-size: 15px;");
        status.setWrapText(true);
        status.setTextAlignment(TextAlignment.CENTER);
        status.setMaxWidth(1000);
        cancel.setOnAction(event -> requestCancel());
        continueTest.setOnAction(event -> hideCancelConfirmation());
        confirmCancel.setOnAction(event -> cancelSession());
        retrySave.setVisible(false);
        retrySave.setManaged(false);
        retrySave.setOnAction(event -> {
            if (pendingSave != null) {
                pendingSave.run();
            }
        });
        HBox actions = new HBox(cancel);
        actions.setAlignment(Pos.CENTER);
        HBox cancelChoices = new HBox(12, continueTest, confirmCancel);
        cancelChoices.setAlignment(Pos.CENTER);
        Label cancelMessage = new Label("Текущая сессия будет отменена без сохранения незавершённых результатов.");
        cancelMessage.setWrapText(true);
        cancelMessage.setTextAlignment(TextAlignment.CENTER);
        cancelConfirmation.getChildren().setAll(cancelMessage, cancelChoices);
        cancelConfirmation.setAlignment(Pos.CENTER);
        cancelConfirmation.setPadding(new Insets(14));
        cancelConfirmation.setStyle(
                "-fx-background-color: #fff7ed; -fx-border-color: #f2c078; -fx-border-radius: 6;");
        cancelConfirmation.setVisible(false);
        cancelConfirmation.setManaged(false);
        getChildren().addAll(title, instruction, status, actions, cancelConfirmation, retrySave);
    }

    protected final void saveResult(Double rawScore, Map<Long, Integer> answers, List<TestTrial> trials) {
        saveResult(rawScore, answers, trials, Map.of(), List.of());
    }

    protected final void saveResult(
            Double rawScore,
            Map<Long, Integer> answers,
            List<TestTrial> trials,
            Map<String, Long> scaleScores) {
        saveResult(rawScore, answers, trials, scaleScores, List.of());
    }

    protected final void saveResult(
            Double rawScore,
            Map<Long, Integer> answers,
            List<TestTrial> trials,
            List<TremometryPathPoint> pathPoints) {
        saveResult(rawScore, answers, trials, Map.of(), pathPoints);
    }

    private void saveResult(
            Double rawScore,
            Map<Long, Integer> answers,
            List<TestTrial> trials,
            Map<String, Long> scaleScores,
            List<TremometryPathPoint> pathPoints) {
        List<TremometryPathPoint> savedPath = List.copyOf(pathPoints);
        pendingSave = () -> persistResult(rawScore, answers, trials, scaleScores, savedPath);
        pendingSave.run();
    }

    private void persistResult(
            Double rawScore,
            Map<Long, Integer> answers,
            List<TestTrial> trials,
            Map<String, Long> scaleScores,
            List<TremometryPathPoint> pathPoints) {
        try {
            long resultId = repository.saveRun(
                    sessionId, method.id(), rawScore, answers, trials, scaleScores,
                    completesSession, pathPoints);
            pendingSave = null;
            retrySave.setVisible(false);
            retrySave.setManaged(false);
            String scaleSummary = "";
            if (!scaleScores.isEmpty()) {
                try {
                    scaleSummary = repository.findQuestionnaireScales(resultId).stream()
                            .map(scale -> scale.scaleTitle() + ": " + scale.rawScore()
                                    + (scale.averageScore() == null
                                        ? "" : " (среднее: " + scale.averageScore() + ")")
                                    + (scale.normalizedScore() == null
                                        ? "" : " (0–100: " + scale.normalizedScore() + ")")
                                    + " — " + scale.interpretation())
                            .collect(Collectors.joining("\n"));
                } catch (SQLException detailsException) {
                    UiDialogs.showAlert(
                            this,
                            Alert.AlertType.WARNING,
                            "Результат сохранён",
                            "Не удалось загрузить расшифровку шкал",
                            "Повторное сохранение не требуется.\n" + detailsException.getMessage());
                }
            }
            if (completesSession) {
                try {
                    repository.refreshAnalyticsViews();
                } catch (SQLException refreshException) {
                    UiDialogs.showAlert(
                            this,
                            Alert.AlertType.WARNING,
                            "Сессия сохранена",
                            "Не удалось обновить аналитические витрины",
                            "Результат сохранён; повторное сохранение не требуется. "
                                    + "Обновите историю позже.\n" + refreshException.getMessage());
                }
            }
            String resultSummary = method.title()
                    + "\nНомер результата: " + resultId
                    + (rawScore == null ? "\nСырой показатель не рассчитан."
                        : "\nСырой показатель: " + rawScore)
                    + (pathPoints.isEmpty()
                        ? "" : "\nТраектория курсора сохранена (" + pathPoints.size() + " точек).")
                    + (scaleSummary.isBlank() ? "" : "\n\n" + scaleSummary)
                    + (completesSession ? "\nСессия завершена." : "");
            onSaved.accept(resultSummary);
        } catch (SQLException exception) {
            status.setText("Не удалось сохранить результат. Повторите попытку или отмените сессию.");
            retrySave.setVisible(true);
            retrySave.setManaged(true);
            showError("Результат не сохранён: " + exception.getMessage());
        }
    }

    protected void stopActivities() {
    }

    private void requestCancel() {
        cancel.setDisable(true);
        cancelConfirmation.setVisible(true);
        cancelConfirmation.setManaged(true);
        status.setText("");
    }

    private void hideCancelConfirmation() {
        cancelConfirmation.setVisible(false);
        cancelConfirmation.setManaged(false);
        cancel.setDisable(false);
    }

    private void cancelSession() {
        try {
            repository.cancelSession(sessionId);
            stopActivities();
            onCancelled.run();
        } catch (SQLException exception) {
            showError("Не удалось отменить сессию: " + exception.getMessage());
        }
    }

    protected final void showError(String message) {
        status.setText(message);
        status.setStyle("-fx-text-fill: #a4262c; -fx-font-size: 15px; -fx-font-weight: bold;");
        UiDialogs.showError(this, "Ошибка тестирования", "Операция не выполнена", message);
    }
}
