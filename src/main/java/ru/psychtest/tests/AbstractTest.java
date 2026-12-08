package ru.psychtest.tests;

import ru.psychtest.model.TestMethod;

public abstract class AbstractTest<I> {
    private final String title;
    private final String description;
    private Double rawScore;
    private boolean started;

    protected AbstractTest(TestMethod method) {
        this.title = method.title();
        this.description = method.instruction() == null ? "" : method.instruction();
    }

    public final String title() {
        return title;
    }

    public final String description() {
        return description;
    }

    public final Double rawScore() {
        return rawScore;
    }

    public final boolean isStarted() {
        return started;
    }

    public final void startTest() {
        if (started) {
            throw new IllegalStateException("Методика уже запущена.");
        }
        started = true;
        rawScore = null;
        onStart();
    }

    public final Double calculateRawScore(I input) {
        ensureStarted();
        rawScore = calculate(input);
        return rawScore;
    }

    protected void onStart() {
    }

    protected final void ensureStarted() {
        if (!started) {
            throw new IllegalStateException("Перед расчётом необходимо запустить методику.");
        }
    }

    protected abstract Double calculate(I input);
}
