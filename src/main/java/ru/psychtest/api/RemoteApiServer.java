package ru.psychtest.api;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import ru.psychtest.db.Database;
import ru.psychtest.db.DiagnosticRepository;
import ru.psychtest.db.ParticipantAccountRepository;
import ru.psychtest.model.QuestionnaireScaleResult;
import ru.psychtest.model.ParticipantAccount;
import ru.psychtest.model.RemoteTestPlan;
import ru.psychtest.model.TestQuestion;
import ru.psychtest.model.TestTrial;
import ru.psychtest.model.TremometryPathPoint;

public final class RemoteApiServer {
    private static final Duration TOKEN_LIFETIME = Duration.ofHours(8);
    private static final Duration LOGIN_WINDOW = Duration.ofMinutes(1);
    private static final Duration ANALYTICS_REFRESH_WINDOW = Duration.ofMinutes(1);
    private static final int MAX_LOGIN_ATTEMPTS = 5;

    private final ObjectMapper json = new ObjectMapper();
    private final ParticipantAccountRepository accounts = new ParticipantAccountRepository();
    private final DiagnosticRepository diagnostics = new DiagnosticRepository();
    private final SecureRandom random = new SecureRandom();
    private final Map<String, LoginToken> tokens = new ConcurrentHashMap<>();
    private final Map<String, LoginAttempts> loginAttempts = new ConcurrentHashMap<>();
    private final Map<String, Instant> analyticsRefreshes = new ConcurrentHashMap<>();
    private final HttpServer server;
    private final ExecutorService executor = Executors.newFixedThreadPool(8);

    public RemoteApiServer(int port) throws IOException {
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 32);
        server.createContext("/api/v1", this::handle);
        server.setExecutor(executor);
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(1);
        executor.shutdown();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            if ("GET".equals(exchange.getRequestMethod()) && "/api/v1/health".equals(path)) {
                send(exchange, 200, Map.of("status", "ok"));
            } else if ("POST".equals(exchange.getRequestMethod())
                    && "/api/v1/auth/login".equals(path)) {
                login(exchange);
            } else if ("POST".equals(exchange.getRequestMethod())
                    && "/api/v1/auth/logout".equals(path)) {
                logout(exchange);
            } else if ("GET".equals(exchange.getRequestMethod())
                    && "/api/v1/assignments".equals(path)) {
                listAssignments(exchange);
            } else if ("POST".equals(exchange.getRequestMethod())
                    && path.matches("/api/v1/assignments/\\d+/start")) {
                startAssignment(exchange, pathId(path, 4));
            } else if ("GET".equals(exchange.getRequestMethod())
                    && path.matches("/api/v1/sessions/\\d+/methods/\\d+/questions")) {
                listQuestions(exchange, pathId(path, 4), pathId(path, 6));
            } else if ("POST".equals(exchange.getRequestMethod())
                    && path.matches("/api/v1/sessions/\\d+/runs")) {
                saveRun(exchange, pathId(path, 4));
            } else if ("GET".equals(exchange.getRequestMethod())
                    && path.matches("/api/v1/results/\\d+/scales")) {
                listScales(exchange, pathId(path, 4));
            } else if ("POST".equals(exchange.getRequestMethod())
                    && path.matches("/api/v1/sessions/\\d+/cancel")) {
                cancelSession(exchange, pathId(path, 4));
            } else if ("POST".equals(exchange.getRequestMethod())
                    && "/api/v1/analytics/refresh".equals(path)) {
                requireRespondent(exchange);
                String token = bearerToken(exchange);
                Instant previousRefresh = analyticsRefreshes.putIfAbsent(token, Instant.now());
                if (previousRefresh != null
                        && previousRefresh.plus(ANALYTICS_REFRESH_WINDOW).isAfter(Instant.now())) {
                    send(exchange, 429, Map.of("error", "Обновление аналитики недавно выполнялось."));
                    return;
                }
                analyticsRefreshes.put(token, Instant.now());
                diagnostics.refreshAnalyticsViews();
                send(exchange, 200, Map.of("status", "refreshed"));
            } else {
                send(exchange, 404, Map.of("error", "Маршрут не найден."));
            }
        } catch (RequestHandledException ignored) {
            return;
        } catch (JsonProcessingException exception) {
            send(exchange, 400, Map.of("error", "Некорректный JSON-запрос."));
        } catch (SQLException exception) {
            send(exchange, 503, Map.of("error", "Сервис временно недоступен."));
            System.err.println("Remote API database error: " + exception.getMessage());
        } catch (IllegalArgumentException exception) {
            send(exchange, 400, Map.of("error", exception.getMessage()));
        } finally {
            exchange.close();
        }
    }

    private void login(HttpExchange exchange) throws IOException, SQLException {
        byte[] body = exchange.getRequestBody().readNBytes(8193);
        if (body.length > 8192) {
            send(exchange, 413, Map.of("error", "Запрос слишком большой."));
            return;
        }
        LoginRequest request = json.readValue(body, LoginRequest.class);
        if (request == null) {
            send(exchange, 400, Map.of("error", "Запрос входа пуст."));
            return;
        }
        String address = exchange.getRemoteAddress().getAddress().getHostAddress()
                + ":" + (request.login() == null ? "" : request.login().toLowerCase(java.util.Locale.ROOT));
        if (!allowLogin(address)) {
            send(exchange, 429, Map.of("error", "Слишком много попыток входа. Попробуйте позже."));
            return;
        }
        char[] password = request.password() == null ? new char[0] : request.password();
        ParticipantAccount account;
        try {
            account = accounts.authenticate(request.login(), password);
        } finally {
            java.util.Arrays.fill(password, '\0');
        }
        if (account == null) {
            send(exchange, 401, Map.of("error", "Неверный логин или пароль."));
            return;
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);
        Instant now = Instant.now();
        tokens.entrySet().removeIf(entry -> entry.getValue().expiresAt().isBefore(now));
        tokens.put(token, new LoginToken(account.respondentId(), Instant.now().plus(TOKEN_LIFETIME)));
        send(exchange, 200, Map.of(
                "accessToken", token,
                "expiresInSeconds", TOKEN_LIFETIME.toSeconds(),
                "login", account.login()));
    }

    private void logout(HttpExchange exchange) throws IOException {
        String token = bearerToken(exchange);
        if (token != null) {
            tokens.remove(token);
            analyticsRefreshes.remove(token);
        }
        send(exchange, 200, Map.of("status", "signed_out"));
    }

    private void listAssignments(HttpExchange exchange) throws IOException, SQLException {
        long respondentId = requireRespondent(exchange);
        String sql = """
                SELECT a.assignment_id, r.pseudonym, u.full_name AS specialist_name,
                       a.assignment_status, count(am.method_id) AS method_count,
                       a.created_at
                FROM remote_test_assignments a
                JOIN respondents r ON r.respondent_id = a.respondent_id
                JOIN staff_users u ON u.staff_id = a.specialist_id
                LEFT JOIN remote_assignment_methods am ON am.assignment_id = a.assignment_id
                WHERE a.respondent_id = ?
                  AND a.assignment_status IN ('assigned', 'in_progress')
                GROUP BY a.assignment_id, r.pseudonym, u.full_name, a.assignment_status, a.created_at
                ORDER BY a.created_at DESC
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, respondentId);
            try (ResultSet resultSet = statement.executeQuery()) {
                var assignments = new java.util.ArrayList<Map<String, Object>>();
                while (resultSet.next()) {
                    assignments.add(Map.of(
                            "assignmentId", resultSet.getLong("assignment_id"),
                            "respondentName", resultSet.getString("pseudonym"),
                            "specialistName", resultSet.getString("specialist_name"),
                            "status", resultSet.getString("assignment_status"),
                            "methodCount", resultSet.getInt("method_count"),
                            "createdAt", resultSet.getTimestamp("created_at").toInstant().toString()));
                }
                send(exchange, 200, assignments);
            }
        }
    }

    private void startAssignment(HttpExchange exchange, long assignmentId)
            throws IOException, SQLException {
        long respondentId = requireRespondent(exchange);
        RemoteTestPlan plan = diagnostics.startRemoteAssignment(assignmentId, respondentId);
        send(exchange, 200, plan);
    }

    private void listQuestions(HttpExchange exchange, long sessionId, long methodId)
            throws IOException, SQLException {
        long respondentId = requireRespondent(exchange);
        if (!isAssignedMethod(sessionId, methodId, respondentId)) {
            send(exchange, 403, Map.of("error", "Методика не назначена для этой сессии."));
            return;
        }
        List<TestQuestion> questions = diagnostics.findQuestions(sessionId, Math.toIntExact(methodId));
        send(exchange, 200, questions);
    }

    private void saveRun(HttpExchange exchange, long sessionId) throws IOException, SQLException {
        long respondentId = requireRespondent(exchange);
        byte[] body = exchange.getRequestBody().readNBytes(10_485_761);
        if (body.length > 10_485_760) {
            send(exchange, 413, Map.of("error", "Пакет результата слишком большой."));
            return;
        }
        SaveRunRequest request = json.readValue(body, SaveRunRequest.class);
        if (request.answers() == null || request.trials() == null
                || request.scaleScores() == null || request.pathPoints() == null) {
            send(exchange, 400, Map.of("error", "В запросе не хватает данных результата."));
            return;
        }
        Long existingResult = existingResultId(sessionId, request.methodId(), respondentId);
        if (existingResult != null) {
            send(exchange, 200, Map.of("resultId", existingResult, "alreadySaved", true));
            return;
        }
        if (!isAssignedMethod(sessionId, request.methodId(), respondentId)) {
            send(exchange, 403, Map.of("error", "Нет доступа к этой методике или сессии."));
            return;
        }
        try {
            long resultId = diagnostics.saveRun(
                    sessionId,
                    request.methodId(),
                    request.rawScore(),
                    request.answers(),
                    request.trials(),
                    request.scaleScores(),
                    request.completeSession(),
                    request.pathPoints());
            send(exchange, 201, Map.of("resultId", resultId, "alreadySaved", false));
        } catch (SQLException exception) {
            existingResult = existingResultId(sessionId, request.methodId(), respondentId);
            if (existingResult == null) {
                throw exception;
            }
            send(exchange, 200, Map.of("resultId", existingResult, "alreadySaved", true));
        }
    }

    private void listScales(HttpExchange exchange, long resultId) throws IOException, SQLException {
        long respondentId = requireRespondent(exchange);
        if (!ownsResult(resultId, respondentId)) {
            send(exchange, 403, Map.of("error", "Нет доступа к этому результату."));
            return;
        }
        List<QuestionnaireScaleResult> scales = diagnostics.findQuestionnaireScales(resultId);
        send(exchange, 200, scales);
    }

    private void cancelSession(HttpExchange exchange, long sessionId) throws IOException, SQLException {
        long respondentId = requireRespondent(exchange);
        if (!ownsSession(sessionId, respondentId)) {
            send(exchange, 403, Map.of("error", "Нет доступа к этой сессии."));
            return;
        }
        diagnostics.cancelSession(sessionId);
        send(exchange, 200, Map.of("status", "cancelled"));
    }

    private boolean isAssignedMethod(long sessionId, long methodId, long respondentId)
            throws SQLException {
        String sql = """
                SELECT EXISTS (
                    SELECT 1
                    FROM remote_test_assignments a
                    JOIN remote_assignment_methods am ON am.assignment_id = a.assignment_id
                    WHERE a.session_id = ? AND a.respondent_id = ?
                      AND a.assignment_status = 'in_progress' AND am.method_id = ?
                )
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, sessionId);
            statement.setLong(2, respondentId);
            statement.setLong(3, methodId);
            try (ResultSet resultSet = statement.executeQuery()) {
                resultSet.next();
                return resultSet.getBoolean(1);
            }
        }
    }

    private boolean ownsSession(long sessionId, long respondentId) throws SQLException {
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT EXISTS (SELECT 1 FROM remote_test_assignments "
                             + "WHERE session_id = ? AND respondent_id = ?)")) {
            statement.setLong(1, sessionId);
            statement.setLong(2, respondentId);
            try (ResultSet resultSet = statement.executeQuery()) {
                resultSet.next();
                return resultSet.getBoolean(1);
            }
        }
    }

    private boolean ownsResult(long resultId, long respondentId) throws SQLException {
        String sql = """
                SELECT EXISTS (
                    SELECT 1 FROM test_results tr
                    JOIN remote_test_assignments a ON a.session_id = tr.session_id
                    WHERE tr.result_id = ? AND a.respondent_id = ?
                )
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, resultId);
            statement.setLong(2, respondentId);
            try (ResultSet resultSet = statement.executeQuery()) {
                resultSet.next();
                return resultSet.getBoolean(1);
            }
        }
    }

    private Long existingResultId(long sessionId, int methodId, long respondentId) throws SQLException {
        String sql = """
                SELECT tr.result_id
                FROM test_results tr
                JOIN remote_test_assignments a ON a.session_id = tr.session_id
                WHERE tr.session_id = ? AND tr.method_id = ? AND a.respondent_id = ?
                """;
        try (Connection connection = Database.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, sessionId);
            statement.setInt(2, methodId);
            statement.setLong(3, respondentId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getLong("result_id") : null;
            }
        }
    }

    private long requireRespondent(HttpExchange exchange) throws IOException {
        Long respondentId = authenticatedRespondent(exchange);
        if (respondentId == null) {
            send(exchange, 401, Map.of("error", "Требуется войти в личный аккаунт."));
            throw new RequestHandledException();
        }
        return respondentId;
    }

    private long pathId(String path, int segment) {
        String[] parts = path.split("/");
        return Long.parseLong(parts[segment]);
    }

    private Long authenticatedRespondent(HttpExchange exchange) {
        String token = bearerToken(exchange);
        if (token == null) {
            return null;
        }
        LoginToken session = tokens.get(token);
        if (session == null) {
            return null;
        }
        if (session.expiresAt().isBefore(Instant.now())) {
            tokens.remove(token, session);
            return null;
        }
        return session.respondentId();
    }

    private String bearerToken(HttpExchange exchange) {
        String header = exchange.getRequestHeaders().getFirst("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return null;
        }
        return header.substring("Bearer ".length()).trim();
    }

    private boolean allowLogin(String address) {
        Instant now = Instant.now();
        LoginAttempts attempts = loginAttempts.compute(address, (ignored, current) -> {
            if (current == null || current.startedAt().plus(LOGIN_WINDOW).isBefore(now)) {
                return new LoginAttempts(now, 1);
            }
            return new LoginAttempts(current.startedAt(), current.count() + 1);
        });
        loginAttempts.entrySet().removeIf(entry ->
                entry.getValue().startedAt().plus(LOGIN_WINDOW.multipliedBy(2)).isBefore(now));
        return attempts.count() <= MAX_LOGIN_ATTEMPTS;
    }

    private void send(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] response = json.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(status, response.length);
        exchange.getResponseBody().write(response);
    }

    private record SaveRunRequest(
            int methodId,
            Double rawScore,
            Map<Long, Integer> answers,
            java.util.List<TestTrial> trials,
            Map<String, Long> scaleScores,
            boolean completeSession,
            java.util.List<TremometryPathPoint> pathPoints) {
    }

    private record LoginRequest(String login, char[] password) {
    }

    private record LoginToken(long respondentId, Instant expiresAt) {
    }

    private record LoginAttempts(Instant startedAt, int count) {
    }

    private static final class RequestHandledException extends IOException {
        private static final long serialVersionUID = 1L;
    }
}
