package ru.psychtest.service;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ClientCompatibilityTest {
    @Test
    void acceptsSupportedDesktopAndRuntime() {
        assertTrue(ClientCompatibility.check("Mac OS X", "aarch64", 25, 1440, 900).isEmpty());
        assertTrue(ClientCompatibility.check("Windows 11", "amd64", 25, 1920, 1080).isEmpty());
    }

    @Test
    void reportsUnsupportedSystemArchitectureRuntimeAndDisplay() {
        var issues = ClientCompatibility.check("ChromeOS", "armv7", 21, 1024, 600);
        assertTrue(issues.size() == 4);
    }
}
