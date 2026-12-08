package ru.psychtest.service;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

public final class ReactionScorer {
    private static final int MIN_MEDIAN_MEASUREMENTS = 5;
    private static final int MIN_VALID_MEASUREMENTS = 8;

    private ReactionScorer() {
    }

    public static Score score(List<Measurement> measurements) {
        List<Measurement> correct = measurements.stream()
                .filter(Measurement::correct)
                .filter(measurement -> measurement.milliseconds() >= 0)
                .sorted(Comparator.comparingLong(Measurement::milliseconds)
                        .thenComparingInt(Measurement::step))
                .toList();

        if (correct.size() < MIN_MEDIAN_MEASUREMENTS) {
            return new Score(null, Set.of(), correct.size(), false);
        }
        if (correct.size() < MIN_VALID_MEASUREMENTS) {
            List<Long> times = correct.stream().map(Measurement::milliseconds).toList();
            int middle = times.size() / 2;
            double median = times.size() % 2 == 0
                    ? times.get(middle - 1) / 2.0 + times.get(middle) / 2.0
                    : times.get(middle);
            return new Score(median, Set.of(), correct.size(), true);
        }

        Set<Integer> outlierSteps = Set.of(correct.getFirst().step(), correct.getLast().step());
        double trimmedMean = correct.subList(1, correct.size() - 1).stream()
                .mapToLong(Measurement::milliseconds)
                .average()
                .orElseThrow();
        return new Score(trimmedMean, outlierSteps, correct.size(), false);
    }

    public record Measurement(int step, long milliseconds, boolean correct) {
    }

    public record Score(
            Double averageMilliseconds,
            Set<Integer> outlierSteps,
            int correctCount,
            boolean reducedReliability) {
    }
}
