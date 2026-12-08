package ru.psychtest.model;

public record Respondent(
        long id,
        String pseudonym,
        Integer birthYear,
        String gender,
        boolean consentSigned) {
    @Override
    public String toString() {
        return pseudonym;
    }
}
