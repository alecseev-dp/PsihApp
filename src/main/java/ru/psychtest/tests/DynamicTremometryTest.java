package ru.psychtest.tests;

import ru.psychtest.model.TestMethod;
import ru.psychtest.service.TremometryScorer;

public final class DynamicTremometryTest extends AbstractTest<DynamicTremometryTest.Measurement> {
    public DynamicTremometryTest(TestMethod method) {
        super(method);
    }

    public double calculateRawScore(long totalNanos, long contactNanos) {
        return calculateRawScore(new Measurement(totalNanos, contactNanos));
    }

    @Override
    protected Double calculate(Measurement measurement) {
        return TremometryScorer.coordinationPercent(
                measurement.totalNanos(), measurement.contactNanos());
    }

    public record Measurement(long totalNanos, long contactNanos) {
    }
}
