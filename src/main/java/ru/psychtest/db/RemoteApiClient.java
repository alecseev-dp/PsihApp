package ru.psychtest.db;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.psychtest.model.QuestionnaireScaleResult;
import ru.psychtest.model.RemoteAssignmentSummary;
import ru.psychtest.model.RemoteTestPlan;
import ru.psychtest.model.TestQuestion;
import ru.psychtest.model.TestTrial;
import ru.psychtest.model.TremometryPathPoint;

public final class RemoteApiClient implements TestRepository {
    private final URI baseUri;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final ObjectMapper json = new ObjectMapper();
    private String accessToken;

    public RemoteApiClient(String baseUrl) throws SQLException {
        try {
            baseUri = URI.create(baseUrl.stripTrailing() + "/");
        } catch (IllegalArgumentException exception) {
            throw new SQLException("Некорректный адрес сервера дистанционного тестирования.", exception);
        }
        String scheme = baseUri.getScheme();
        if (!"https".equalsIgnoreCase(scheme)
                && !("http".equalsIgnoreCase(scheme) && isLoopback(baseUri.getHost()))) {
            throw new SQLException(
                    "Для удалённого подключения требуется HTTPS. HTTP допустим только на этом компьютере.");
        }
    }

    public static RemoteApiClient fromEnvironment() throws SQLException {
        String baseUrl = System.getenv("PSYCHTEST_API_BASE_URL");
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new SQLException("Не задана переменная PSYCHTEST_API_BASE_URL.");
        }
        return new RemoteApiClient(baseUrl);
    }

    public LoginResult login(String login, char[] password) throws SQLException {
        LoginResult result = request(
                "POST",
                "api/v1/auth/login",
                new LoginPayload(login, password),
                new TypeReference<>() {},
                false);
        accessToken = result.accessToken();
        return result;
    }

    public void logout() throws SQLException {
        try {
            request("POST", "api/v1/auth/logout", Map.of(), new TypeReference<JsonNode>() {}, true);
        } finally {
            accessToken = null;
        }
    }

    public List<RemoteAssignmentSummary> assignments() throws SQLException {
        return request("GET", "api/v1/assignments", null, new TypeReference<>() {}, true);
    }

    public RemoteTestPlan startAssignment(long assignmentId) throws SQLException {
        return request(
                "POST",
                "api/v1/assignments/" + assignmentId + "/start",
                Map.of(),
                new TypeReference<>() {},
                true);
    }

    @Override
    public List<TestQuestion> findQuestions(long sessionId, int methodId) throws SQLException {
        return request(
                "GET",
                "api/v1/sessions/" + sessionId + "/methods/" + methodId + "/questions",
                null,
                new TypeReference<>() {},
                true);
    }

    @Override
    public long saveRun(
            long sessionId,
            int methodId,
            Double rawScore,
            Map<Long, Integer> answers,
            List<TestTrial> trials,
            Map<String, Long> scaleScores,
            boolean completeSession,
            List<TremometryPathPoint> pathPoints) throws SQLException {
        SaveRunRequest payload = new SaveRunRequest(
                methodId,
                rawScore,
                answers,
                trials,
                scaleScores,
                completeSession,
                pathPoints);
        SaveRunResponse response = request(
                "POST",
                "api/v1/sessions/" + sessionId + "/runs",
                payload,
                new TypeReference<>() {},
                true);
        return response.resultId();
    }

    @Override
    public List<QuestionnaireScaleResult> findQuestionnaireScales(long resultId) throws SQLException {
        return request(
                "GET",
                "api/v1/results/" + resultId + "/scales",
                null,
                new TypeReference<>() {},
                true);
    }

    @Override
    public void refreshAnalyticsViews() throws SQLException {
        request("POST", "api/v1/analytics/refresh", Map.of(), new TypeReference<JsonNode>() {}, true);
    }

    @Override
    public void cancelSession(long sessionId) throws SQLException {
        request(
                "POST",
                "api/v1/sessions/" + sessionId + "/cancel",
                Map.of(),
                new TypeReference<JsonNode>() {},
                true);
    }

    private <T> T request(
            String method,
            String path,
            Object body,
            TypeReference<T> responseType,
            boolean authenticated) throws SQLException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(baseUri.resolve(path))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json");
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            try {
                builder.header("Content-Type", "application/json; charset=utf-8")
                        .method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
            } catch (IOException exception) {
                throw new SQLException("Не удалось подготовить запрос к серверу.", exception);
            }
        }
        if (authenticated) {
            if (accessToken == null) {
                throw new SQLException("Сначала войдите в личный аккаунт.");
            }
            builder.header("Authorization", "Bearer " + accessToken);
        }
        try {
            HttpResponse<String> response = http.send(
                    builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new SQLException(errorMessage(response));
            }
            return json.readValue(response.body(), responseType);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new SQLException("Запрос к серверу был прерван.", exception);
        } catch (IOException exception) {
            throw new SQLException("Не удалось связаться с сервером дистанционного тестирования.", exception);
        }
    }

    private String errorMessage(HttpResponse<String> response) {
        try {
            JsonNode error = json.readTree(response.body()).get("error");
            if (error != null && !error.asText().isBlank()) {
                return error.asText();
            }
        } catch (IOException ignored) {
            return "Сервер вернул ошибку HTTP " + response.statusCode() + ".";
        }
        return "Сервер вернул ошибку HTTP " + response.statusCode() + ".";
    }

    private boolean isLoopback(String host) {
        if (host == null) {
            return false;
        }
        return host.equalsIgnoreCase("localhost")
                || host.equals("127.0.0.1")
                || host.equals("::1")
                || host.equals("[::1]");
    }

    public record LoginResult(String accessToken, long expiresInSeconds, String login) {
    }

    private record LoginPayload(String login, char[] password) {
    }

    private record SaveRunRequest(
            int methodId,
            Double rawScore,
            Map<Long, Integer> answers,
            List<TestTrial> trials,
            Map<String, Long> scaleScores,
            boolean completeSession,
            List<TremometryPathPoint> pathPoints) {
    }

    private record SaveRunResponse(long resultId) {
    }
}
