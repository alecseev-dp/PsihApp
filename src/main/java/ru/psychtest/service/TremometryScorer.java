package ru.psychtest.service;

public final class TremometryScorer {
    private TremometryScorer() {
    }

    public static double coordinationPercent(long totalNanos, long contactNanos) {
        if (totalNanos <= 0 || contactNanos < 0 || contactNanos > totalNanos) {
            throw new IllegalArgumentException("Некорректная длительность прохождения тремометрии.");
        }
        return Math.max(0, Math.min(100,
                (double) (totalNanos - contactNanos) / totalNanos * 100));
    }
}
