package ru.psychtest.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;

import javafx.animation.PauseTransition;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import ru.psychtest.db.TestRepository;
import ru.psychtest.model.TestMethod;
import ru.psychtest.model.TestTrial;
import ru.psychtest.service.ReactionScorer;
import ru.psychtest.tests.ColorGamutTest;

final class ColorGammaTestPane extends TestExecutionPane {
    private static final Color[] PALETTE = {
            Color.RED, Color.ORANGE, Color.YELLOW, Color.LIMEGREEN, Color.GREEN,
            Color.CYAN, Color.DODGERBLUE, Color.BLUE, Color.MEDIUMPURPLE, Color.HOTPINK
    };
    private static final int ROUNDS = 12;
    private static final int SEQUENCE_LENGTH = 4;
    private final Random random = new Random();
    private final HBox sequenceDisplay = new HBox(12);
    private final List<TestTrial> trials = new ArrayList<>();
    private final List<PauseTransition> pendingPauses = new ArrayList<>();
    private final ColorGamutTest test;
    private final Button start = new Button("Начать 12 попыток");
    private int round;
    private int[] sequence;
    private int responseIndex;
    private int errors;
    private boolean roundHadError;
    private boolean showingSequence;
    private long responseStartedAt;

    ColorGammaTestPane(
            TestMethod method,
            long sessionId,
            TestRepository repository,
            boolean completesSession,
            Consumer<String> onSaved,
            Runnable onCancelled) {
        super(method, sessionId, repository, completesSession, onSaved, onCancelled);
        test = new ColorGamutTest(method);
        setFocusTraversable(true);
        HBox palette = new HBox(9);
        palette.setAlignment(Pos.CENTER);
        for (int index = 0; index < PALETTE.length; index++) {
            palette.getChildren().add(colorChip(index));
        }
        sequenceDisplay.setAlignment(Pos.CENTER);
        sequenceDisplay.setMinHeight(64);
        sequenceDisplay.setPrefHeight(64);
        start.setOnAction(event -> beginRound());
        Label detailedText = new Label("""
                1. Нажмите «Начать 12 попыток» и запомните четыре цвета, которые появятся по очереди.
                2. Когда цвета исчезнут, повторите последовательность в том же порядке цифрами.
                3. Соответствие цифр: 1 — красный, 2 — оранжевый, 3 — жёлтый, 4 — салатовый,
                   5 — зелёный, 6 — голубой, 7 — синий, 8 — тёмно-синий, 9 — фиолетовый, 0 — розовый.
                4. После каждого ответа следующая попытка начнётся автоматически после короткой паузы.
                   Всего нужно выполнить 12 попыток.
                5. Не нажимайте клавиши, пока показывается последовательность. Ошибки фиксируются отдельно.
                """);
        detailedText.setWrapText(true);
        detailedText.setMaxWidth(880);
        TitledPane detailedInstruction = new TitledPane("Подробная инструкция", detailedText);
        detailedInstruction.setExpanded(false);
        detailedInstruction.setMaxWidth(900);
        Label paletteCaption = new Label("Цифры соответствуют цветам:");
        VBox testContent = new VBox(
                14, detailedInstruction, paletteCaption, palette, sequenceDisplay, start);
        testContent.setAlignment(Pos.CENTER);
        testContent.setPadding(new Insets(8, 0, 20, 0));
        testContent.setMaxWidth(940);
        getChildren().add(testContent);
        addEventFilter(KeyEvent.KEY_PRESSED, this::onKeyPressed);
    }

    private StackPane colorChip(int index) {
        Circle circle = new Circle(22, PALETTE[index]);
        Label number = new Label(index == 9 ? "0" : Integer.toString(index + 1));
        number.setStyle("-fx-font-weight: bold; -fx-text-fill: black;");
        StackPane chip = new StackPane(circle, number);
        chip.setMinSize(48, 48);
        return chip;
    }

    private void beginRound() {
        if (round >= ROUNDS) {
            return;
        }
        if (!test.isStarted()) {
            test.startTest();
        }
        start.setDisable(true);
        start.setVisible(false);
        start.setManaged(false);
        showingSequence = true;
        responseIndex = 0;
        roundHadError = false;
        sequence = new int[SEQUENCE_LENGTH];
        for (int index = 0; index < sequence.length; index++) {
            sequence[index] = random.nextInt(PALETTE.length);
        }
        status.setText("Попытка " + (round + 1) + " из " + ROUNDS + ": запомните последовательность.");
        showSequenceItem(0);
    }

    private void showSequenceItem(int index) {
        if (index >= sequence.length) {
            sequenceDisplay.getChildren().clear();
            showingSequence = false;
            responseStartedAt = System.nanoTime();
            status.setText("Повторите последовательность.");
            requestFocus();
            return;
        }
        Circle circle = new Circle(26, PALETTE[sequence[index]]);
        sequenceDisplay.getChildren().setAll(circle);
        PauseTransition pause = new PauseTransition(Duration.millis(450));
        pendingPauses.add(pause);
        pause.setOnFinished(event -> {
            pendingPauses.remove(pause);
            sequenceDisplay.getChildren().clear();
            PauseTransition gap = new PauseTransition(Duration.millis(180));
            pendingPauses.add(gap);
            gap.setOnFinished(ignored -> {
                pendingPauses.remove(gap);
                showSequenceItem(index + 1);
            });
            gap.play();
        });
        pause.play();
    }

    private void onKeyPressed(KeyEvent event) {
        if (showingSequence || sequence == null || round >= ROUNDS) {
            return;
        }
        int selected = paletteIndex(event.getCode());
        if (selected < 0) {
            return;
        }
        if (selected != sequence[responseIndex]) {
            errors++;
            roundHadError = true;
        }
        responseIndex++;
        if (responseIndex == SEQUENCE_LENGTH) {
            long elapsed = (System.nanoTime() - responseStartedAt) / 1_000_000;
            trials.add(new TestTrial(round + 1, elapsed, roundHadError ? "incorrect" : "correct", false));
            round++;
            sequence = null;
            sequenceDisplay.getChildren().clear();
            if (round == ROUNDS) {
                status.setText("Готово. Ошибок: " + errors);
                List<ReactionScorer.Measurement> measurements = trials.stream()
                        .map(trial -> new ReactionScorer.Measurement(
                                trial.stepNumber(), (long) trial.measuredValue(), true))
                        .toList();
                ReactionScorer.Score score = test.score(measurements);
                List<TestTrial> scoredTrials = trials.stream()
                        .map(trial -> new TestTrial(
                                trial.stepNumber(),
                                trial.measuredValue(),
                                trial.reactionType(),
                                score.outlierSteps().contains(trial.stepNumber())))
                        .toList();
                status.setText("Готово. Ошибок: " + errors
                        + ". Усечённое среднее рассчитано при минимум 8 валидных попытках.");
                saveResult(score.averageMilliseconds(), Map.of(), scoredTrials);
            } else {
                status.setText("Попытка " + round + " из " + ROUNDS
                        + " завершена. Следующая начнётся автоматически.");
                PauseTransition nextRound = new PauseTransition(Duration.millis(800));
                pendingPauses.add(nextRound);
                nextRound.setOnFinished(ignored -> {
                    pendingPauses.remove(nextRound);
                    beginRound();
                });
                nextRound.play();
            }
        }
        event.consume();
    }

    private int paletteIndex(KeyCode code) {
        return switch (code) {
            case DIGIT1, NUMPAD1 -> 0;
            case DIGIT2, NUMPAD2 -> 1;
            case DIGIT3, NUMPAD3 -> 2;
            case DIGIT4, NUMPAD4 -> 3;
            case DIGIT5, NUMPAD5 -> 4;
            case DIGIT6, NUMPAD6 -> 5;
            case DIGIT7, NUMPAD7 -> 6;
            case DIGIT8, NUMPAD8 -> 7;
            case DIGIT9, NUMPAD9 -> 8;
            case DIGIT0, NUMPAD0 -> 9;
            default -> -1;
        };
    }

    @Override
    protected void stopActivities() {
        pendingPauses.forEach(PauseTransition::stop);
        pendingPauses.clear();
        showingSequence = false;
        sequence = null;
    }
}
