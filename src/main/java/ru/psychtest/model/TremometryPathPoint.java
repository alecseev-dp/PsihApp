package ru.psychtest.model;

public record TremometryPathPoint(
        double xRatio,
        double yRatio,
        long elapsedMillis,
        boolean outsideTrack) {
    public TremometryPathPoint {
        if (!Double.isFinite(xRatio) || xRatio < 0 || xRatio > 1
                || !Double.isFinite(yRatio) || yRatio < 0 || yRatio > 1
                || elapsedMillis < 0) {
            throw new IllegalArgumentException("Invalid tremometry path point");
        }
    }
}
