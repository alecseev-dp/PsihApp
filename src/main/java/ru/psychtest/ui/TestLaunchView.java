package ru.psychtest.ui;

import java.sql.SQLException;
import java.util.List;
import java.util.function.Consumer;

import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.RadioButton;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import ru.psychtest.db.DiagnosticRepository;
import ru.psychtest.model.Respondent;
import ru.psychtest.model.StaffUser;
import ru.psychtest.model.TestMethod;

public final class TestLaunchView extends VBox {
    private final DiagnosticRepository repository = new DiagnosticRepository();
    private final StaffUser specialist;
    private final Consumer<TestRunnerView> onTestStarted;
    private final ComboBox<Respondent> respondents = new ComboBox<>();
    private final Label respondentStatus = new Label();
    private final ListView<TestMethod> methods = new ListView<>();
    private final RadioButton complexMode = new RadioButton("Комплексное — все 5 методик");
    private final RadioButton pointMode = new RadioButton("Точечное — 1–2 методики");
    private final Label modeHint = new Label();
    private final Label launchStatus = new Label();
    private final Label resultNotice = new Label();
    private final CheckBox reactiveStaiOnly =
            new CheckBox("Только реактивная тревожность STAI (20 вопросов)");
    private final Button start = new Button();
    private final ChoiceBox<String> testMode = new ChoiceBox<>(
            FXCollections.observableArrayList("Очное", "Дистанционное"));
    private final TextArea instructions = new TextArea();

    public TestLaunchView(StaffUser specialist, Consumer<TestRunnerView> onTestStarted) {
        this.specialist = specialist;
        this.onTestStarted = onTestStarted;
        setSpacing(12);
        setPadding(new Insets(20));
        respondents.setPromptText("Выберите обследуемого");
        respondents.setPrefWidth(280);
        respondents.valueProperty().addListener((observable, previous, selected) -> updateLaunchState());
        methods.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        methods.setPrefHeight(180);
        methods.setMaxHeight(220);
        testMode.setValue("Очное");
        testMode.valueProperty().addListener((observable, previous, selected) -> updateLaunchState());
        instructions.setEditable(false);
        instructions.setWrapText(true);
        instructions.setPrefRowCount(5);
        instructions.setMinHeight(120);
        VBox.setVgrow(instructions, Priority.ALWAYS);

        ToggleGroup analysisModes = new ToggleGroup();
        complexMode.setToggleGroup(analysisModes);
        pointMode.setToggleGroup(analysisModes);
        complexMode.setSelected(true);
        complexMode.setOnAction(event -> applyAnalysisMode());
        pointMode.setOnAction(event -> applyAnalysisMode());
        methods.getSelectionModel().getSelectedItems().addListener(
                (javafx.collections.ListChangeListener<TestMethod>) change -> {
                    showInstructions();
                    updateLaunchState();
                });
        reactiveStaiOnly.setOnAction(event -> updateLaunchState());
        Button refreshRespondents = new Button("Обновить список");
        refreshRespondents.setOnAction(event -> refreshRespondents());
        HBox respondentPicker = new HBox(8, respondents, refreshRespondents, respondentStatus);
        HBox analysisModesRow = new HBox(20, complexMode, pointMode);
        analysisModesRow.setAlignment(Pos.CENTER_LEFT);
        respondentStatus.setWrapText(true);
        modeHint.setWrapText(true);
        launchStatus.setWrapText(true);
        launchStatus.setStyle("-fx-font-size: 14px;");
        resultNotice.setWrapText(true);
        resultNotice.setMaxWidth(Double.MAX_VALUE);
        resultNotice.setStyle(
                "-fx-background-color: #edf7f0; -fx-text-fill: #245c3b; -fx-padding: 10px;");
        resultNotice.setVisible(false);
        resultNotice.setManaged(false);
        start.setOnAction(event -> startTest());
        HBox startRow = new HBox(start);
        startRow.setAlignment(Pos.CENTER);
        getChildren().addAll(
                new Label("Новое обследование"),
                resultNotice,
                new Label("Обследуемый"),
                respondentPicker,
                new Label("Режим анализа"),
                analysisModesRow,
                modeHint,
                new Label("Методики"),
                methods,
                reactiveStaiOnly,
                new Label("Формат проведения"),
                testMode,
                new Label("Краткие инструкции выбранных методик"),
                instructions,
                launchStatus,
                startRow);
        reload();
    }

    public void showResultSummary(String summary) {
        resultNotice.setText(summary);
        resultNotice.setVisible(!summary.isBlank());
        resultNotice.setManaged(!summary.isBlank());
    }

    private void reload() {
        refreshRespondents();
        try {
            methods.setItems(FXCollections.observableArrayList(repository.findActiveMethods()));
            applyAnalysisMode();
        } catch (SQLException exception) {
            showError("Не удалось загрузить методики: " + exception.getMessage());
        }
    }

    public void refreshRespondents() {
        Respondent selected = respondents.getValue();
        try {
            List<Respondent> available = repository.findRespondents();
            respondents.setItems(FXCollections.observableArrayList(available));
            if (selected != null) {
                respondents.setValue(available.stream()
                        .filter(respondent -> respondent.id() == selected.id())
                        .findFirst()
                        .orElse(null));
            }
            respondentStatus.setText(available.isEmpty()
                    ? "Нет профилей — добавьте обследуемого."
                    : "Профилей: " + available.size());
            updateLaunchState();
        } catch (SQLException exception) {
            respondentStatus.setText("Не удалось загрузить профили.");
            showError("Не удалось загрузить профили: " + exception.getMessage());
        }
    }

    private void applyAnalysisMode() {
        boolean complex = complexMode.isSelected();
        if (complex) {
            reactiveStaiOnly.setSelected(false);
        }
        methods.setDisable(complex);
        methods.getSelectionModel().clearSelection();
        if (complex) {
            for (int index = 0; index < methods.getItems().size(); index++) {
                methods.getSelectionModel().select(index);
            }
            start.setText("Начать комплексное обследование");
        } else {
            start.setText("Начать точечное обследование");
        }
        showInstructions();
        updateLaunchState();
    }

    private void updateLaunchState() {
        int availableMethods = methods.getItems().size();
        int selectedMethodCount = methods.getSelectionModel().getSelectedItems().size();
        boolean complex = complexMode.isSelected();
        boolean hasStai = methods.getSelectionModel().getSelectedItems().stream()
                .anyMatch(method -> "SPIELBERGER_STAI".equals(method.code()));
        if (!hasStai) {
            reactiveStaiOnly.setSelected(false);
        }
        reactiveStaiOnly.setVisible(!complex && hasStai);
        reactiveStaiOnly.setManaged(!complex && hasStai);
        boolean reactiveStaiOnlySelected =
                !complex && hasStai && reactiveStaiOnly.isSelected();
        boolean validMethodCount = complex
                ? availableMethods == 5 && selectedMethodCount == 5
                : selectedMethodCount >= 1 && selectedMethodCount <= 2;
        Respondent respondent = respondents.getValue();
        boolean respondentReady = respondent != null && respondent.consentSigned();

        if (complex) {
            if (availableMethods == 5) {
                modeHint.setText("Выбраны все 5 методик. По завершении будет рассчитан интегральный индекс.");
                modeHint.setStyle("-fx-text-fill: #246b45;");
            } else {
                modeHint.setText("Для комплексного анализа нужны 5 активных методик, сейчас доступно "
                        + availableMethods + ". Проверьте, что загружены и активны все методики, включая STAI.");
                modeHint.setStyle("-fx-text-fill: #9a5b00;");
            }
        } else {
            modeHint.setText("Выберите 1–2 методики. На macOS удерживайте ⌘, чтобы выбрать несколько.");
            modeHint.setStyle("-fx-text-fill: #46566b;");
        }

        if (respondents.getItems().isEmpty()) {
            launchStatus.setText("Сначала добавьте обследуемого во вкладке «Обследуемые».");
        } else if (respondent == null) {
            launchStatus.setText("Выберите обследуемого.");
        } else if (!respondent.consentSigned()) {
            launchStatus.setText("Для выбранного профиля не зафиксировано согласие.");
        } else if (!validMethodCount && !complex) {
            launchStatus.setText("В точечном режиме выберите одну или две методики (выбрано: "
                    + selectedMethodCount + ").");
        } else if (!validMethodCount) {
            launchStatus.setText("Комплексное обследование недоступно, пока не настроены все 5 методик.");
        } else if (reactiveStaiOnlySelected && "Дистанционное".equals(testMode.getValue())) {
            launchStatus.setText(
                    "Для дистанционного назначения доступна полная STAI; снимите отметку о субшкале.");
        } else {
            launchStatus.setText("Готово к запуску.");
        }
        launchStatus.setStyle("-fx-font-size: 14px; -fx-text-fill: #344054;");
        start.setDisable(!respondentReady
                || !validMethodCount
                || (reactiveStaiOnlySelected && "Дистанционное".equals(testMode.getValue())));
    }

    private void showInstructions() {
        instructions.setText(methods.getSelectionModel().getSelectedItems().stream()
                .map(method -> method.title() + ": "
                        + (method.instruction() == null ? "" : method.instruction()))
                .collect(java.util.stream.Collectors.joining("\n\n")));
    }

    private void startTest() {
        showResultSummary("");
        Respondent respondent = respondents.getValue();
        List<TestMethod> selectedMethods = List.copyOf(methods.getSelectionModel().getSelectedItems());
        if (respondent == null) {
            showError("Выберите обследуемого.");
            return;
        }
        if (complexMode.isSelected() && (methods.getItems().size() != 5 || selectedMethods.size() != 5)) {
            showError("Для комплексного анализа нужны 5 активных методик. "
                    + "Переключитесь в точечный режим или проверьте настройки базы данных.");
            return;
        }
        if (pointMode.isSelected() && (selectedMethods.size() < 1 || selectedMethods.size() > 2)) {
            showError("В точечном режиме выберите одну или две методики.");
            return;
        }
        boolean reactiveSubscaleOnly = pointMode.isSelected()
                && reactiveStaiOnly.isVisible()
                && reactiveStaiOnly.isSelected();
        if (reactiveSubscaleOnly && "Дистанционное".equals(testMode.getValue())) {
            showError("Для дистанционного назначения доступна полная STAI.");
            return;
        }
        if (!respondent.consentSigned()) {
            showError("Для начала тестирования необходимо зафиксировать согласие обследуемого.");
            return;
        }
        try {
            if ("Дистанционное".equals(testMode.getValue())) {
                long assignmentId = repository.createRemoteAssignment(
                        respondent.id(), specialist.id(), selectedMethods);
                launchStatus.setText("Дистанционное назначение №" + assignmentId
                        + " создано. Клиент увидит его после входа в личный аккаунт.");
                return;
            }
            long sessionId = repository.createSession(
                    respondent.id(), specialist.id(), testModeCode(testMode.getValue()),
                    selectedMethods.size());
            onTestStarted.accept(new TestRunnerView(
                    selectedMethods, sessionId, repository, reactiveSubscaleOnly));
        } catch (SQLException exception) {
            showError("Не удалось создать сессию: " + exception.getMessage());
        }
    }

    private String testModeCode(String value) {
        return "Дистанционное".equals(value) ? "remote" : "in_person";
    }

    private void showError(String message) {
        launchStatus.setText(message);
        launchStatus.setStyle("-fx-font-size: 16px; -fx-text-fill: #a4262c; -fx-font-weight: bold;");
    }
}
