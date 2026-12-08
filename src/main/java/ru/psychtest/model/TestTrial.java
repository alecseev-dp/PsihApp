package ru.psychtest.model;

public record TestTrial(int stepNumber, double measuredValue, String reactionType, boolean outlier) {
}
