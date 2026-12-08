package ru.psychtest.model;

public record TestQuestion(
        long id,
        int number,
        String scaleName,
        String text,
        int minValue,
        int maxValue,
        boolean reverseScored) {
}
