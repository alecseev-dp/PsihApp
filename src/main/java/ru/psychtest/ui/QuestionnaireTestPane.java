package ru.psychtest.ui;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Slider;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextAlignment;
import javafx.util.Duration;
import ru.psychtest.db.TestRepository;
import ru.psychtest.model.TestMethod;
import ru.psychtest.model.TestQuestion;
import ru.psychtest.tests.QuestionnaireTest;

final class QuestionnaireTestPane extends TestExecutionPane {
    private static final List<String> STAI_RESPONSE_OPTIONS = List.of(
            "Нет, это совсем не так",
            "Пожалуй, так",
            "Верно",
            "Совершенно верно");

    private final Map<Long, Integer> answers = new HashMap<>();
    private QuestionnaireTest questionnaireTest;
    private final Label questionPosition = new Label();
    private final Label progressText = new Label();
    private final Label timerText = new Label("Время: 00:00");
    private final ProgressBar progressBar = new ProgressBar(0);
    private final Button previous = new Button("← Назад");
    private final Button next = new Button("Вперёд →");
    private final VBox questionCard = new VBox(20);
    private final Timeline timer = new Timeline(
            new KeyFrame(Duration.seconds(1), event -> updateTimer()));
    private List<TestQuestion> questions = List.of();
    private int currentIndex;
    private long startedAt;

    QuestionnaireTestPane(
            TestMethod method,
            long sessionId,
            TestRepository repository,
            boolean completesSession,
            Consumer<String> onSaved,
            Runnable onCancelled,
            boolean reactiveStaiOnly) {
        super(method, sessionId, repository, completesSession, onSaved, onCancelled);
        setStyle("-fx-font-family: 'Arial';");
        try {
            questions = repository.findQuestions(sessionId, method.id());
            if (reactiveStaiOnly && "SPIELBERGER_STAI".equals(method.code())) {
                questions = questions.stream()
                        .filter(question -> "STAI_S".equals(question.scaleName()))
                        .toList();
            }
            if (questions.isEmpty()) {
                getChildren().add(new Label(
                        "Для этой методики пока нет вопросов. Добавьте их в таблицу test_questions."));
                return;
            }
            if (questions.stream().anyMatch(question ->
                    (long) question.maxValue() - question.minValue() > 1000)) {
                showError("Диапазон ответов слишком велик для отображения шкалы.");
                return;
            }

            questionnaireTest = new QuestionnaireTest(method, questions);
            questionnaireTest.startTest();
            buildHeader();
            buildQuestionCard();
            getChildren().add(questionCard);
            previous.setOnAction(event -> showQuestion(currentIndex - 1));
            next.setOnAction(event -> {
                if (currentIndex == questions.size() - 1) {
                    submit();
                } else {
                    showQuestion(currentIndex + 1);
                }
            });

            showQuestion(0);
            startedAt = System.nanoTime();
            timer.setCycleCount(Animation.INDEFINITE);
            timer.play();
        } catch (SQLException exception) {
            showError("Не удалось загрузить вопросы: " + exception.getMessage());
        }
    }

    private void buildHeader() {
        HBox navigation = new HBox(10, previous, questionPosition, next);
        navigation.setAlignment(Pos.CENTER);

        progressText.setWrapText(true);
        progressBar.setMaxWidth(520);
        HBox.setHgrow(progressBar, Priority.ALWAYS);
        timerText.setStyle("-fx-font-family: 'Arial'; -fx-font-size: 12px; -fx-text-fill: #596579;");
        HBox progress = new HBox(12, progressText, progressBar, timerText);
        progress.setAlignment(Pos.CENTER);

        VBox header = new VBox(10, navigation, progress);
        header.setAlignment(Pos.CENTER);
        header.setPadding(new Insets(4, 0, 10, 0));
        getChildren().add(3, header);
    }

    private void buildQuestionCard() {
        questionCard.setAlignment(Pos.CENTER);
        questionCard.setPadding(new Insets(28, 36, 32, 36));
        questionCard.setMaxWidth(920);
        questionCard.setStyle(
                "-fx-background-color: white; -fx-border-color: #d7dee8; "
                        + "-fx-border-radius: 8; -fx-background-radius: 8;");
    }

    private void showQuestion(int index) {
        if (index < 0 || index >= questions.size()) {
            return;
        }
        currentIndex = index;
        TestQuestion question = questions.get(currentIndex);
        status.setText("");
        status.setStyle("");

        questionPosition.setText(letterSpaced(
                "Вопрос " + (currentIndex + 1) + " из " + questions.size()));
        Slider slider = new Slider(question.minValue(), question.maxValue(), question.minValue());
        slider.setShowTickMarks(true);
        slider.setShowTickLabels(true);
        slider.setMajorTickUnit(1);
        slider.setMinorTickCount(0);
        slider.setBlockIncrement(1);
        slider.setSnapToTicks(true);
        slider.setMaxWidth(720);

        Label selectedValue = new Label();
        selectedValue.setStyle("-fx-font-family: 'Arial'; -fx-font-size: 16px;");
        Integer previousAnswer = answers.get(question.id());
        if (previousAnswer == null) {
            selectedValue.setText(letterSpaced("Оценка ещё не выбрана"));
        } else {
            slider.setValue(previousAnswer);
            selectedValue.setText(letterSpaced(answerCaption(previousAnswer)));
        }
        slider.valueProperty().addListener((observable, oldValue, newValue) ->
                recordAnswer(question, (int) Math.round(newValue.doubleValue()), selectedValue));
        slider.addEventHandler(MouseEvent.MOUSE_RELEASED, event ->
                recordAnswer(question, (int) Math.round(slider.getValue()), selectedValue));

        if ("SPIELBERGER_STAI".equals(method.code())) {
            Label questionText = new Label(question.text());
            questionText.setWrapText(true);
            questionText.setMaxWidth(820);
            questionText.setAlignment(Pos.CENTER);
            questionText.setTextAlignment(TextAlignment.CENTER);
            questionText.setStyle(
                    "-fx-font-family: 'Arial'; -fx-font-size: 19px; "
                            + "-fx-text-fill: #344054;");
            questionCard.getChildren().setAll(
                    questionText, slider, staiOptionsRow(), selectedValue);
        } else {
            String[] endpoints = endpointLabels(question);
            Label firstEndpoint = endpointLabel(endpoints[0], Pos.CENTER_LEFT);
            Label secondEndpoint = endpointLabel(endpoints[1], Pos.CENTER_RIGHT);
            HBox endpointsRow = new HBox(28, firstEndpoint, secondEndpoint);
            endpointsRow.setAlignment(Pos.CENTER);
            HBox.setHgrow(firstEndpoint, Priority.ALWAYS);
            HBox.setHgrow(secondEndpoint, Priority.ALWAYS);
            questionCard.getChildren().setAll(endpointsRow, slider, selectedValue);
        }
        updateProgress();
    }

    private HBox staiOptionsRow() {
        HBox options = new HBox(8);
        options.setAlignment(Pos.CENTER);
        for (int index = 0; index < STAI_RESPONSE_OPTIONS.size(); index++) {
            Label label = new Label((index + 1) + ". " + STAI_RESPONSE_OPTIONS.get(index));
            label.setWrapText(true);
            label.setAlignment(Pos.CENTER);
            label.setMaxWidth(Double.MAX_VALUE);
            label.setStyle(
                    "-fx-font-family: 'Arial'; -fx-font-size: 13px; "
                            + "-fx-text-fill: #46566b; -fx-padding: 7px; "
                            + "-fx-background-color: #f2f5f8; -fx-background-radius: 6px;");
            HBox.setHgrow(label, Priority.ALWAYS);
            options.getChildren().add(label);
        }
        return options;
    }

    private String answerCaption(int value) {
        if ("SPIELBERGER_STAI".equals(method.code())
                && value >= 1 && value <= STAI_RESPONSE_OPTIONS.size()) {
            return "Ваша оценка: " + value + " — " + STAI_RESPONSE_OPTIONS.get(value - 1);
        }
        return "Ваша оценка: " + value;
    }

    private Label endpointLabel(String text, Pos alignment) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.setMaxWidth(390);
        label.setAlignment(alignment);
        label.setStyle("-fx-font-family: 'Arial'; -fx-font-size: 16px; -fx-text-fill: #46566b;");
        label.setText(letterSpaced(text));
        return label;
    }

    private String letterSpaced(String text) {
        int[] characters = text.codePoints().toArray();
        StringBuilder spaced = new StringBuilder(text.length() + characters.length);
        for (int index = 0; index < characters.length; index++) {
            int current = characters[index];
            spaced.appendCodePoint(current);
            if (index + 1 < characters.length
                    && Character.isLetter(current)
                    && Character.isLetter(characters[index + 1])) {
                spaced.append('\u2009');
            }
        }
        return spaced.toString();
    }

    private String[] endpointLabels(TestQuestion question) {
        String[] pair = question.text().split("\\s+—\\s+", 2);
        if (pair.length == 2) {
            return pair;
        }
        return new String[] {
            "Минимальное значение: " + question.minValue(),
            "Максимальное значение: " + question.maxValue()
        };
    }

    private void recordAnswer(TestQuestion question, int value, Label selectedValue) {
        answers.put(question.id(), value);
        selectedValue.setText(letterSpaced(answerCaption(value)));
        updateProgress();
    }

    private void updateProgress() {
        int total = questions.size();
        int answered = answers.size();
        int percentage = total == 0 ? 0 : (answered * 100 / total);
        progressBar.setProgress(total == 0 ? 0 : (double) answered / total);
        progressText.setText(letterSpaced(
                "Пройдено: " + answered + " из " + total + " (" + percentage + "%)"));
        previous.setDisable(currentIndex == 0);
        next.setText(currentIndex == total - 1 ? "Завершить методику" : "Вперёд →");
        next.setDisable(!answers.containsKey(questions.get(currentIndex).id()));
        questionPosition.setText(letterSpaced("Вопрос " + (currentIndex + 1) + " из " + total));
    }

    private void updateTimer() {
        long seconds = (System.nanoTime() - startedAt) / 1_000_000_000;
        timerText.setText(String.format("Время: %02d:%02d", seconds / 60, seconds % 60));
    }

    private void submit() {
        if (answers.size() != questions.size()) {
            for (int index = 0; index < questions.size(); index++) {
                if (!answers.containsKey(questions.get(index).id())) {
                    showQuestion(index);
                    showError("Ответьте на вопрос " + (index + 1) + " перед завершением.");
                    return;
                }
            }
        }
        Map<String, Long> scaleScores;
        Double rawScore;
        try {
            scaleScores = questionnaireTest.calculateScaleScores(answers);
            rawScore = questionnaireTest.calculateRawScore(answers);
        } catch (IllegalArgumentException exception) {
            showError(exception.getMessage());
            return;
        }
        timer.stop();
        saveResult(rawScore, answers, List.of(), scaleScores);
    }

    @Override
    protected void stopActivities() {
        timer.stop();
    }
}
