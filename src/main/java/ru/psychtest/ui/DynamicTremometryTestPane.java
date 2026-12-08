package ru.psychtest.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import javafx.animation.AnimationTimer;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.paint.Color;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;
import ru.psychtest.db.TestRepository;
import ru.psychtest.model.TestMethod;
import ru.psychtest.model.TestTrial;
import ru.psychtest.model.TremometryPathPoint;
import ru.psychtest.tests.DynamicTremometryTest;

final class DynamicTremometryTestPane extends TestExecutionPane {
    private static final double TRACK_HALF_WIDTH = 20;
    private static final long PATH_SAMPLE_INTERVAL_NANOS = 33_333_333L;
    private static final int MAX_PATH_POINTS = 12_000;
    private final Canvas canvas = new Canvas(760, 340);
    private final Button start = new Button("Начать прохождение");
    private final DynamicTremometryTest test;
    private final Label timer = new Label("Время: 0.000 с");
    private final Label errorsLabel = new Label("Выходы за границу: 0");
    private final List<TremometryPathPoint> pathPoints = new ArrayList<>();
    private final AnimationTimer clock;
    private long startedAt;
    private long contactStartedAt;
    private long contactNanos;
    private long lastPathSampleAt;
    private long pathSampleIntervalNanos = PATH_SAMPLE_INTERVAL_NANOS;
    private double lastTrailX;
    private double lastTrailY;
    private int errors;
    private boolean started;
    private boolean awaitingStart;
    private boolean outsideTrack;
    private boolean hasTrailPoint;

    DynamicTremometryTestPane(
            TestMethod method,
            long sessionId,
            TestRepository repository,
            boolean completesSession,
            Consumer<String> onSaved,
            Runnable onCancelled) {
        super(method, sessionId, repository, completesSession, onSaved, onCancelled);
        test = new DynamicTremometryTest(method);
        canvas.setWidth(760);
        canvas.setHeight(340);
        canvas.setOnMouseMoved(event -> onPointerActivity(event.getX(), event.getY()));
        canvas.setOnMouseDragged(event -> onPointerActivity(event.getX(), event.getY()));
        start.setOnAction(event -> begin());
        clock = new AnimationTimer() {
            @Override
            public void handle(long now) {
                if (started) {
                    timer.setText(String.format("Время: %.3f с", (now - startedAt) / 1_000_000_000.0));
                }
            }
        };
        drawTrack();
        getChildren().addAll(
                new Label("Проведите курсор от старта до финиша внутри дорожки. "
                        + "Время вне дорожки учитывается как время контакта. "
                        + "Синий след показывает движение внутри дорожки, красный — выходы."),
                canvas,
                timer,
                errorsLabel,
                start);
    }

    private void drawTrack() {
        GraphicsContext graphics = canvas.getGraphicsContext2D();
        graphics.setFill(Color.web("#f5f7fb"));
        graphics.fillRect(0, 0, canvas.getWidth(), canvas.getHeight());
        graphics.setStroke(Color.web("#aeb8c7"));
        graphics.setLineWidth(TRACK_HALF_WIDTH * 2);
        graphics.beginPath();
        for (int x = 0; x <= (int) canvas.getWidth(); x += 4) {
            double y = trackY(x);
            if (x == 0) {
                graphics.moveTo(x, y);
            } else {
                graphics.lineTo(x, y);
            }
        }
        graphics.stroke();
        graphics.setStroke(Color.web("#364152"));
        graphics.setLineWidth(2);
        for (int offset : new int[]{-1, 1}) {
            graphics.beginPath();
            for (int x = 0; x <= (int) canvas.getWidth(); x += 4) {
                double y = trackY(x) + offset * TRACK_HALF_WIDTH;
                if (x == 0) {
                    graphics.moveTo(x, y);
                } else {
                    graphics.lineTo(x, y);
                }
            }
            graphics.stroke();
        }
        graphics.setFill(Color.LIMEGREEN);
        graphics.fillOval(4, trackY(4) - 8, 16, 16);
        graphics.setFill(Color.RED);
        graphics.fillOval(canvas.getWidth() - 20, trackY(canvas.getWidth() - 12) - 8, 16, 16);
    }

    private double trackY(double x) {
        double normalized = x / canvas.getWidth();
        return canvas.getHeight() / 2 + Math.sin(normalized * Math.PI * 2.5) * 78;
    }

    private void begin() {
        test.startTest();
        awaitingStart = true;
        started = false;
        pathPoints.clear();
        pathSampleIntervalNanos = PATH_SAMPLE_INTERVAL_NANOS;
        lastPathSampleAt = 0;
        hasTrailPoint = false;
        errors = 0;
        contactNanos = 0;
        contactStartedAt = 0;
        outsideTrack = false;
        start.setDisable(true);
        errorsLabel.setText("Выходы за границу: 0");
        status.setText("Наведите курсор на зелёный стартовый маркер.");
    }

    private void onPointerActivity(double x, double y) {
        long now = System.nanoTime();
        if (awaitingStart) {
            if (x <= 24 && Math.abs(y - trackY(12)) <= 12) {
                awaitingStart = false;
                started = true;
                startedAt = now;
                drawAndRecordTrailPoint(x, y, now, false, true);
                status.setText("Тест начат. Следуйте по дорожке.");
                clock.start();
            }
            return;
        }
        if (!started) {
            return;
        }
        boolean pointOutsideTrack = x < 0 || x > canvas.getWidth()
                || Math.abs(y - trackY(clamp(x, 0, canvas.getWidth()))) > TRACK_HALF_WIDTH;
        if (pointOutsideTrack) {
            if (!outsideTrack) {
                errors++;
                outsideTrack = true;
                contactStartedAt = now;
                errorsLabel.setText("Выходы за границу: " + errors);
            }
        } else {
            if (outsideTrack) {
                contactNanos += now - contactStartedAt;
            }
            outsideTrack = false;
        }
        drawAndRecordTrailPoint(x, y, now, pointOutsideTrack, false);
        if (x >= canvas.getWidth() - 18
                && Math.abs(y - trackY(canvas.getWidth() - 12)) <= TRACK_HALF_WIDTH) {
            finish(now);
        }
    }

    private void drawAndRecordTrailPoint(
            double x, double y, long now, boolean pointOutsideTrack, boolean forceSave) {
        double normalizedX = clamp(x / canvas.getWidth(), 0, 1);
        double normalizedY = clamp(y / canvas.getHeight(), 0, 1);
        double drawX = normalizedX * canvas.getWidth();
        double drawY = normalizedY * canvas.getHeight();
        GraphicsContext graphics = canvas.getGraphicsContext2D();
        if (hasTrailPoint) {
            graphics.setStroke(pointOutsideTrack ? Color.web("#c62828") : Color.web("#1677c8"));
            graphics.setLineWidth(4);
            graphics.setLineCap(StrokeLineCap.ROUND);
            graphics.setLineJoin(StrokeLineJoin.ROUND);
            graphics.strokeLine(lastTrailX, lastTrailY, drawX, drawY);
        } else {
            graphics.setFill(pointOutsideTrack ? Color.web("#c62828") : Color.web("#1677c8"));
            graphics.fillOval(drawX - 3, drawY - 3, 6, 6);
            hasTrailPoint = true;
        }
        lastTrailX = drawX;
        lastTrailY = drawY;

        if (!forceSave && now - lastPathSampleAt < pathSampleIntervalNanos) {
            return;
        }
        if (pathPoints.size() >= MAX_PATH_POINTS) {
            reducePathResolution();
        }
        pathPoints.add(new TremometryPathPoint(
                normalizedX,
                normalizedY,
                Math.max(0, (now - startedAt) / 1_000_000),
                pointOutsideTrack));
        lastPathSampleAt = now;
    }

    private void reducePathResolution() {
        List<TremometryPathPoint> reduced = new ArrayList<>(pathPoints.size() / 2 + 1);
        for (int index = 0; index < pathPoints.size(); index += 2) {
            reduced.add(pathPoints.get(index));
        }
        TremometryPathPoint lastPoint = pathPoints.get(pathPoints.size() - 1);
        if (reduced.get(reduced.size() - 1) != lastPoint) {
            reduced.add(lastPoint);
        }
        pathPoints.clear();
        pathPoints.addAll(reduced);
        pathSampleIntervalNanos *= 2;
    }

    private double clamp(double value, double minimum, double maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private void finish(long finishedAt) {
        started = false;
        clock.stop();
        long elapsedNanos = finishedAt - startedAt;
        long elapsedMillis = elapsedNanos / 1_000_000;
        long contactMillis = contactNanos / 1_000_000;
        double coordination = test.calculateRawScore(elapsedNanos, contactNanos);
        pathPoints.add(new TremometryPathPoint(
                clamp(lastTrailX / canvas.getWidth(), 0, 1),
                clamp(lastTrailY / canvas.getHeight(), 0, 1),
                Math.max(0, elapsedMillis),
                outsideTrack));
        timer.setText(String.format("Время: %.3f с", elapsedMillis / 1000.0));
        status.setText(String.format(
                "Коэффициент координации: %.2f%%. Выходов за границу: %d",
                coordination, errors));
        saveResult(coordination, Map.of(), List.of(
                new TestTrial(1, elapsedMillis, "total_time_ms", false),
                new TestTrial(2, contactMillis, "contact_time_ms", false),
                new TestTrial(3, errors, "boundary_exit_count", false)),
                List.copyOf(pathPoints));
    }

    @Override
    protected void stopActivities() {
        started = false;
        awaitingStart = false;
        clock.stop();
    }
}
