package ru.psychtest.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javafx.geometry.Rectangle2D;
import javafx.stage.Screen;

public final class ClientCompatibility {
    private ClientCompatibility() {
    }

    public static List<String> checkCurrentDevice() {
        Rectangle2D screen = Screen.getPrimary().getBounds();
        return check(
                System.getProperty("os.name", ""),
                System.getProperty("os.arch", ""),
                Runtime.version().feature(),
                screen.getWidth(),
                screen.getHeight());
    }

    public static List<String> check(
            String osName, String architecture, int javaFeature, double width, double height) {
        List<String> issues = new ArrayList<>();
        String os = osName.toLowerCase(Locale.ROOT);
        if (!(os.contains("mac") || os.contains("win") || os.contains("linux"))) {
            issues.add("Операционная система не входит в поддерживаемый список.");
        }

        String arch = architecture.toLowerCase(Locale.ROOT);
        if (!(arch.equals("amd64") || arch.equals("x86_64")
                || arch.equals("aarch64") || arch.equals("arm64"))) {
            issues.add("Требуется 64-разрядный процессор x86_64 или ARM64.");
        }
        if (javaFeature < 25) {
            issues.add("Требуется Java 25 или новее.");
        }
        if (width < 1280 || height < 720) {
            issues.add("Минимальное разрешение экрана — 1280 × 720.");
        }
        return List.copyOf(issues);
    }
}
