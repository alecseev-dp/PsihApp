package ru.psychtest.model;

public record TestMethod(int id, String code, String title, String type, String instruction) {
    @Override
    public String toString() {
        return title;
    }
}
