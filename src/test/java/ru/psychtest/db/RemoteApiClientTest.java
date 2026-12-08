package ru.psychtest.db;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.SQLException;

import org.junit.jupiter.api.Test;

class RemoteApiClientTest {
    @Test
    void allowsHttpsAndLoopbackDevelopmentHttp() {
        assertDoesNotThrow(() -> new RemoteApiClient("https://testing.example"));
        assertDoesNotThrow(() -> new RemoteApiClient("http://127.0.0.1:8081"));
    }

    @Test
    void rejectsNonTlsRemoteEndpoints() {
        assertThrows(SQLException.class, () -> new RemoteApiClient("http://testing.example"));
    }
}
