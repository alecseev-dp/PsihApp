package ru.psychtest.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ru.psychtest.model.TestQuestion;

public final class EvaluationEngine {
    public long calculateQuestionnaireRawScore(
            List<TestQuestion> questions,
            Map<Long, Integer> answers) {
        return calculateQuestionnaireScaleScores(questions, answers)
                .values()
                .stream()
                .mapToLong(Long::longValue)
                .sum();
    }

    public Map<String, Long> calculateQuestionnaireScaleScores(
            List<TestQuestion> questions,
            Map<Long, Integer> answers) {
        if (questions.isEmpty()) {
            throw new IllegalArgumentException("Для расчёта нужны вопросы.");
        }
        Map<String, Long> scaleScores = new LinkedHashMap<>();
        for (TestQuestion question : questions) {
            Integer value = answers.get(question.id());
            if (value == null) {
                throw new IllegalArgumentException("Нет ответа на вопрос " + question.number() + ".");
            }
            if (value < question.minValue() || value > question.maxValue()) {
                throw new IllegalArgumentException(
                        "Ответ на вопрос " + question.number() + " выходит за границы шкалы.");
            }
            long scoredValue = question.reverseScored()
                    ? question.minValue() + question.maxValue() - value
                    : value;
            String scaleCode = question.scaleName() == null || question.scaleName().isBlank()
                    ? "TOTAL"
                    : question.scaleName().trim();
            scaleScores.merge(scaleCode, scoredValue, Long::sum);
        }
        return Map.copyOf(scaleScores);
    }
}
