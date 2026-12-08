package ru.psychtest.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

import javafx.animation.PauseTransition;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.util.Duration;
import ru.psychtest.db.TestRepository;
import ru.psychtest.model.TestMethod;
import ru.psychtest.model.TestTrial;
import ru.psychtest.service.ReactionScorer;
import ru.psychtest.tests.LightSignalTest;

final class VisualReactionTestPane extends TestExecutionPane {
    private static final int TRIAL_COUNT = 12;
    private final Rectangle stimulus = new Rectangle(180, 130, Color.BLACK);
    private final Label instruction = new Label(
            "Время реакции измеряется от появления сигнала до щелчка мышью и сохраняется в миллисекундах.");
    private final Button response = new Button("ЛКМ — красный · ПКМ — зелёный");
    private final Button start = new Button("Начать тест");
    private final List<Reaction> reactions = new ArrayList<>();
    private final LightSignalTest test;
    private PauseTransition pendingPause;
    private long stimulusShownAt;
    private String expectedColor;
    private boolean waitingForResponse;

    VisualReactionTestPane(
            TestMethod method,
            long sessionId,
            TestRepository repository,
            boolean completesSession,
            Consumer<String> onSaved,
            Runnable onCancelled) {
        super(method, sessionId, repository, completesSession, onSaved, onCancelled);
        test = new LightSignalTest(method);
        stimulus.setArcWidth(14);
        stimulus.setArcHeight(14);
        response.setDisable(true);
        response.setStyle("-fx-font-size: 15px; -fx-padding: 12 20;");
        response.addEventFilter(MouseEvent.MOUSE_PRESSED, this::onMouseResponse);
        start.setOnAction(event -> scheduleStimulus());
        HBox responseRow = new HBox(response);
        responseRow.setAlignment(Pos.CENTER);
        getChildren().addAll(instruction, stimulus, responseRow, start);
        setAlignment(Pos.TOP_CENTER);
    }

    private void onMouseResponse(MouseEvent event) {
        if (!waitingForResponse) {
            return;
        }
        if (event.getButton() == MouseButton.PRIMARY) {
            respond("left");
        } else if (event.getButton() == MouseButton.SECONDARY) {
            respond("right");
        } else {
            return;
        }
        event.consume();
    }

    private void scheduleStimulus() {
        if (reactions.size() == TRIAL_COUNT) {
            return;
        }
        if (!test.isStarted()) {
            test.startTest();
        }
        start.setDisable(true);
        start.setVisible(false);
        start.setManaged(false);
        response.setDisable(true);
        stimulus.setFill(Color.BLACK);
        instruction.setText("Ожидайте сигнал… Попытка " + (reactions.size() + 1) + " из " + TRIAL_COUNT);
        int delayMillis = ThreadLocalRandom.current().nextInt(3000, 5001);
        pendingPause = new PauseTransition(Duration.millis(delayMillis));
        pendingPause.setOnFinished(event -> {
            pendingPause = null;
            showStimulus();
        });
        pendingPause.play();
    }

    private void showStimulus() {
        boolean red = ThreadLocalRandom.current().nextBoolean();
        expectedColor = red ? "red" : "green";
        stimulus.setFill(red ? Color.RED : Color.LIMEGREEN);
        instruction.setText(red
                ? "КРАСНЫЙ — нажмите ЛКМ по кнопке ниже"
                : "ЗЕЛЁНЫЙ — нажмите ПКМ по кнопке ниже");
        response.setText("ЛКМ — красный · ПКМ — зелёный");
        stimulusShownAt = System.nanoTime();
        waitingForResponse = true;
        response.setDisable(false);
    }

    private void respond(String side) {
        if (!waitingForResponse) {
            return;
        }
        waitingForResponse = false;
        response.setDisable(true);
        response.setText("Ответ принят");
        long elapsed = (System.nanoTime() - stimulusShownAt) / 1_000_000;
        boolean correct = (expectedColor.equals("red") && side.equals("left"))
                || (expectedColor.equals("green") && side.equals("right"));
        reactions.add(new Reaction(elapsed, correct, expectedColor, side));
        stimulus.setFill(Color.BLACK);
        if (reactions.size() == TRIAL_COUNT) {
            saveTrials();
        } else {
            scheduleStimulus();
        }
    }

    private void saveTrials() {
        List<ReactionScorer.Measurement> measurements = new ArrayList<>();
        for (int index = 0; index < reactions.size(); index++) {
            Reaction reaction = reactions.get(index);
            measurements.add(new ReactionScorer.Measurement(
                    index + 1, reaction.elapsedMillis(), isScorable(reaction)));
        }
        ReactionScorer.Score score = test.score(measurements);
        List<TestTrial> trials = new ArrayList<>();
        for (int index = 0; index < reactions.size(); index++) {
            Reaction reaction = reactions.get(index);
            trials.add(new TestTrial(
                    index + 1,
                    reaction.elapsedMillis(),
                    reaction.color() + ":" + reaction.side(),
                    score.outlierSteps().contains(index + 1) || !isScorable(reaction)));
        }
        long correctResponses = reactions.stream().filter(Reaction::correct).count();
        status.setText(score.averageMilliseconds() == null
                ? "Результат невалиден: нужны минимум 5 верных реакций от 120 до 3000 мс, получено "
                    + score.correctCount() + "/" + TRIAL_COUNT + "."
                : score.reducedReliability()
                    ? "Верных ответов: " + correctResponses + "/" + TRIAL_COUNT
                        + ". Сниженная надёжность: медиана по " + score.correctCount()
                        + " валидным реакциям."
                    : "Верных ответов: " + correctResponses + "/" + TRIAL_COUNT
                        + ". Усечённое среднее рассчитано по " + score.correctCount()
                        + " валидным реакциям без минимума и максимума.");
        saveResult(score.averageMilliseconds(), Map.of(), trials);
    }

    private static boolean isScorable(Reaction reaction) {
        return reaction.correct()
                && reaction.elapsedMillis() >= 120
                && reaction.elapsedMillis() <= 3000;
    }

    private record Reaction(long elapsedMillis, boolean correct, String color, String side) {
    }

    @Override
    protected void stopActivities() {
        if (pendingPause != null) {
            pendingPause.stop();
            pendingPause = null;
        }
        waitingForResponse = false;
        response.setDisable(true);
    }
}
