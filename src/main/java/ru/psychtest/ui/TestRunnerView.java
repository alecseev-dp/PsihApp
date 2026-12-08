package ru.psychtest.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import ru.psychtest.db.TestRepository;
import ru.psychtest.model.TestMethod;

public final class TestRunnerView extends BorderPane {
    private final List<TestMethod> methods;
    private final long sessionId;
    private final TestRepository repository;
    private final boolean reactiveStaiOnly;
    private Consumer<String> onFinished = ignored -> { };
    private int currentMethod;
    private final List<String> resultSummaries = new ArrayList<>();

    public TestRunnerView(
            List<TestMethod> methods,
            long sessionId,
            TestRepository repository) {
        this(methods, sessionId, repository, false);
    }

    public TestRunnerView(
            List<TestMethod> methods,
            long sessionId,
            TestRepository repository,
            boolean reactiveStaiOnly) {
        if (methods.isEmpty()) {
            throw new IllegalArgumentException("Для запуска нужна хотя бы одна методика.");
        }
        this.methods = List.copyOf(methods);
        this.sessionId = sessionId;
        this.repository = repository;
        this.reactiveStaiOnly = reactiveStaiOnly;
        setPadding(new Insets(8));
        showCurrentMethod();
    }

    public void setOnFinished(Consumer<String> onFinished) {
        this.onFinished = onFinished;
    }

    private void showCurrentMethod() {
        TestMethod method = methods.get(currentMethod);
        boolean completesSession = currentMethod == methods.size() - 1;
        Label progress = new Label("Методика " + (currentMethod + 1) + " из " + methods.size()
                + ": " + method.title());
        if (reactiveStaiOnly && "SPIELBERGER_STAI".equals(method.code())) {
            progress.setText(progress.getText() + " — реактивная тревожность, 20 вопросов");
        }
        progress.setWrapText(true);
        progress.setMaxWidth(Double.MAX_VALUE);
        progress.setAlignment(Pos.CENTER);
        progress.setStyle("-fx-font-size: 16px; -fx-font-weight: normal;");
        VBox header = new VBox(progress);
        header.setAlignment(Pos.CENTER);
        header.setPadding(new Insets(8, 0, 16, 0));
        setTop(header);
        setCenter(createExecutionPane(method, completesSession));
    }

    private TestExecutionPane createExecutionPane(TestMethod method, boolean completesSession) {
        Consumer<String> saveAndAdvance = this::saveAndAdvance;
        Runnable cancel = () -> onFinished.accept("Сессия отменена. Незавершённые результаты не сохранены.");
        return switch (method.type()) {
            case "color_sequence" -> new ColorGammaTestPane(
                    method, sessionId, repository, completesSession, saveAndAdvance, cancel);
            case "visual_reaction" -> new VisualReactionTestPane(
                    method, sessionId, repository, completesSession, saveAndAdvance, cancel);
            case "motor_tracking" -> new DynamicTremometryTestPane(
                    method, sessionId, repository, completesSession, saveAndAdvance, cancel);
            default -> new QuestionnaireTestPane(
                    method,
                    sessionId,
                    repository,
                    completesSession,
                    saveAndAdvance,
                    cancel,
                    reactiveStaiOnly);
        };
    }

    private void saveAndAdvance(String resultSummary) {
        resultSummaries.add(resultSummary);
        currentMethod++;
        if (currentMethod < methods.size()) {
            showCurrentMethod();
        } else {
            onFinished.accept(String.join("\n\n", resultSummaries));
        }
    }
}
