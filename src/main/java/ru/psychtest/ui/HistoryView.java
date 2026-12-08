package ru.psychtest.ui;

import java.sql.SQLException;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Function;

import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.layout.BorderPane;
import ru.psychtest.db.DiagnosticRepository;
import ru.psychtest.model.DynamicsPoint;
import ru.psychtest.model.QuestionnaireScaleResult;
import ru.psychtest.model.SessionMethodDetail;
import ru.psychtest.model.TestResultSummary;

public final class HistoryView extends BorderPane {
    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");
    private final DiagnosticRepository repository = new DiagnosticRepository();
    private final TableView<TestResultSummary> table = new TableView<>();
    private final LineChart<Number, Number> chart;

    public HistoryView() {
        setPadding(new Insets(16));
        NumberAxis xAxis = new NumberAxis();
        xAxis.setLabel("Номер измерения");
        NumberAxis yAxis = new NumberAxis(0, 100, 10);
        yAxis.setLabel("Интегральный индекс");
        chart = new LineChart<>(xAxis, yAxis);
        chart.setTitle("Динамика результатов обследуемого");
        chart.setLegendVisible(false);
        chart.setCreateSymbols(true);
        chart.setPrefHeight(260);
        configureTable();
        Button refresh = new Button("Обновить");
        refresh.setOnAction(event -> reload());
        Button details = new Button("Подробности методик");
        details.setOnAction(event -> showDetails());
        setTop(new Label("История обследований (последние 500 сессий)"));
        table.getSelectionModel().selectedItemProperty().addListener(
                (observable, previous, selected) -> updateChart(selected));
        VBox content = new VBox(10, table, chart, new javafx.scene.layout.HBox(8, refresh, details));
        setCenter(content);
        reload();
    }

    private void configureTable() {
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        table.getColumns().add(column("Сессия", TestResultSummary::sessionId));
        table.getColumns().add(column("Код обследуемого", TestResultSummary::respondentCode));
        table.getColumns().add(column("Специалист", TestResultSummary::specialist));
        table.getColumns().add(column("Статус", TestResultSummary::status));
        table.getColumns().add(column("Дата", row -> DATE_FORMAT.format(row.startedAt())));
        table.getColumns().add(column("Интегральный индекс", row -> value(row.overallIndex())));
        table.getColumns().add(column("Методика", TestResultSummary::method));
        table.getColumns().add(column("Сырой балл", row -> value(row.rawScore())));
        table.getColumns().add(column("Нормированный балл", row -> value(row.normalizedScore())));
        table.getColumns().add(column("Изменение к прошлому", row -> value(row.baselineDelta())));
    }

    private <T> TableColumn<TestResultSummary, T> column(
            String title, Function<TestResultSummary, T> value) {
        TableColumn<TestResultSummary, T> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new javafx.beans.property.ReadOnlyObjectWrapper<>(
                value.apply(cell.getValue())));
        return column;
    }

    private String value(java.math.BigDecimal number) {
        return number == null ? "—" : number.stripTrailingZeros().toPlainString();
    }

    private void reload() {
        try {
            table.setItems(FXCollections.observableArrayList(repository.findRecentResults()));
            if (!table.getItems().isEmpty()) {
                table.getSelectionModel().selectFirst();
            } else {
                chart.getData().clear();
            }
        } catch (SQLException exception) {
            UiDialogs.showError(
                    this, "Ошибка загрузки", "Не удалось загрузить историю", exception.getMessage());
        }
    }

    private void updateChart(TestResultSummary selected) {
        chart.getData().clear();
        if (selected == null) {
            return;
        }
        try {
            List<DynamicsPoint> points =
                    repository.findUserDynamicsReport(selected.respondentCode(), true);
            XYChart.Series<Number, Number> series = new XYChart.Series<>();
            for (int index = 0; index < points.size(); index++) {
                DynamicsPoint point = points.get(index);
                XYChart.Data<Number, Number> data = new XYChart.Data<>(
                        index + 1, point.integralIndex().doubleValue());
                data.setExtraValue(point.measuredAt().format(DATE_FORMAT)
                        + " — " + point.sessionMode()
                        + "; отклонение: " + value(point.baselineDelta())
                        + "; ранг: " + point.sessionRank()
                        + "/" + point.denseRank());
                series.getData().add(data);
            }
            var chartData = FXCollections.<XYChart.Series<Number, Number>>observableArrayList();
            chartData.add(series);
            chart.setData(chartData);
            if (points.isEmpty()) {
                chart.setTitle("Нет завершённых валидных сессий для динамики");
            } else {
                chart.setTitle("Динамика результатов: " + selected.respondentCode());
            }
        } catch (SQLException exception) {
            UiDialogs.showError(
                    this, "Ошибка загрузки", "Не удалось построить график", exception.getMessage());
        }
    }

    private void showDetails() {
        TestResultSummary selected = table.getSelectionModel().getSelectedItem();
        if (selected == null) {
            return;
        }
        try {
            List<SessionMethodDetail> details = repository.findSessionDetails(selected.sessionId());
            List<QuestionnaireScaleResult> scales =
                    repository.findQuestionnaireScalesForSession(selected.sessionId());

            VBox content = new VBox(14);
            content.setPadding(new Insets(18));
            content.setStyle("-fx-font-family: 'Arial';");
            Label heading = new Label("Сессия №" + selected.sessionId());
            heading.setStyle("-fx-font-size: 20px; -fx-font-weight: bold;");
            Label overall = new Label("Интегральный индекс: " + value(selected.overallIndex()));
            overall.setStyle("-fx-font-size: 16px; -fx-text-fill: #46566b;");
            content.getChildren().addAll(heading, overall);

            if (!details.isEmpty()) {
                content.getChildren().add(sectionHeading("Результаты по методикам"));
                details.stream().map(this::methodCard).forEach(content.getChildren()::add);
            }
            if (!scales.isEmpty()) {
                content.getChildren().add(sectionHeading("Результаты по шкалам"));
                scales.stream().map(this::scaleCard).forEach(content.getChildren()::add);
            }
            if (details.isEmpty() && scales.isEmpty()) {
                content.getChildren().add(new Label("В этой сессии пока нет результатов."));
            }

            ScrollPane scroll = new ScrollPane(content);
            scroll.setFitToWidth(true);
            scroll.setPrefViewportHeight(
                    Math.min(560, Math.max(300, 180 + details.size() * 145 + scales.size() * 120)));

            Dialog<Void> dialog = new Dialog<>();
            UiDialogs.prepare(dialog, this);
            dialog.setTitle("Результаты обследования");
            dialog.getDialogPane().setHeaderText(null);
            dialog.getDialogPane().setStyle("-fx-font-family: 'Arial';");
            dialog.getDialogPane().setPrefWidth(780);
            dialog.getDialogPane().setContent(scroll);
            dialog.getDialogPane().getButtonTypes().add(
                    new ButtonType("Закрыть", ButtonBar.ButtonData.CANCEL_CLOSE));
            dialog.showAndWait();
        } catch (SQLException exception) {
            UiDialogs.showError(
                    this,
                    "Ошибка загрузки",
                    "Не удалось загрузить детали сессии",
                    exception.getMessage());
        }
    }

    private Label sectionHeading(String text) {
        Label heading = new Label(text);
        heading.setStyle("-fx-font-size: 16px; -fx-font-weight: bold; -fx-text-fill: #344054;");
        return heading;
    }

    private VBox methodCard(SessionMethodDetail detail) {
        Label title = new Label(detail.methodTitle());
        title.setWrapText(true);
        title.setStyle("-fx-font-size: 17px; -fx-font-weight: bold; -fx-text-fill: #24364b;");

        HBox scores = new HBox(
                16,
                metric("Сырой балл", value(detail.rawScore())),
                metric("Нормированный", value(detail.normalizedScore())),
                metric("Изменение", value(detail.baselineDelta())));
        scores.setAlignment(Pos.CENTER_LEFT);
        scores.getChildren().forEach(node -> HBox.setHgrow(node, Priority.ALWAYS));

        Label validity = new Label(validityText(detail.validityStatus()));
        validity.setStyle("-fx-text-fill: #596579;");
        Label interpretation = new Label(displayText(detail.interpretation()));
        interpretation.setWrapText(true);
        return detailCard(title, scores, validity, interpretation);
    }

    private VBox scaleCard(QuestionnaireScaleResult scale) {
        Label title = new Label(scale.methodTitle() + " — " + scale.scaleTitle());
        title.setWrapText(true);
        title.setStyle("-fx-font-size: 16px; -fx-font-weight: bold; -fx-text-fill: #24364b;");

        HBox scores = new HBox(
                16,
                metric("Сумма", value(scale.rawScore())),
                metric("Среднее", value(scale.averageScore())),
                metric("Нормированный", value(scale.normalizedScore())),
                metric("Изменение", value(scale.baselineDelta())));
        scores.setAlignment(Pos.CENTER_LEFT);
        scores.getChildren().forEach(node -> HBox.setHgrow(node, Priority.ALWAYS));

        Label validity = new Label(validityText(scale.validityStatus()));
        validity.setStyle("-fx-text-fill: #596579;");
        Label interpretation = new Label(displayText(scale.interpretation()));
        interpretation.setWrapText(true);
        return detailCard(title, scores, validity, interpretation);
    }

    private VBox metric(String caption, String number) {
        Label label = new Label(caption);
        label.setStyle("-fx-font-size: 12px; -fx-text-fill: #667085;");
        Label value = new Label(number);
        value.setStyle("-fx-font-size: 17px; -fx-font-weight: bold; -fx-text-fill: #24364b;");
        return new VBox(4, label, value);
    }

    private VBox detailCard(javafx.scene.Node... nodes) {
        VBox card = new VBox(9, nodes);
        card.setPadding(new Insets(14));
        card.setStyle(
                "-fx-background-color: white; -fx-border-color: #d7dee8; "
                        + "-fx-border-radius: 8; -fx-background-radius: 8;");
        return card;
    }

    private String validityText(String validityStatus) {
        if ("VALID".equalsIgnoreCase(validityStatus)) {
            return "Результат валиден";
        }
        if ("INVALID".equalsIgnoreCase(validityStatus)) {
            return "Результат требует проверки";
        }
        return displayText(validityStatus);
    }

    private String displayText(String text) {
        return text == null || text.isBlank() ? "—" : text;
    }
}
