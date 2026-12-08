# Листинги основных программных модулей на Java

Фрагменты ниже взяты из исходного кода проекта. Это выдержки для пояснения ключевой логики, а не самостоятельные файлы для компиляции. В тексте курсовой можно перенумеровать листинги в соответствии с их расположением в главе 3.

## Листинг 3.1 — общий жизненный цикл диагностической методики

Источник: `src/main/java/ru/psychtest/tests/AbstractTest.java`.

Базовый класс хранит общие сведения о методике, допускает запуск только один раз и передаёт расчёт сырого результата конкретной реализации.

```java
public abstract class AbstractTest<I> {
    private final String title;
    private final String description;
    private Double rawScore;
    private boolean started;

    protected AbstractTest(TestMethod method) {
        this.title = method.title();
        this.description = method.instruction() == null ? "" : method.instruction();
    }

    public final void startTest() {
        if (started) {
            throw new IllegalStateException("Методика уже запущена.");
        }
        started = true;
        rawScore = null;
        onStart();
    }

    public final Double calculateRawScore(I input) {
        ensureStarted();
        rawScore = calculate(input);
        return rawScore;
    }

    protected void onStart() {
    }

    protected final void ensureStarted() {
        if (!started) {
            throw new IllegalStateException("Перед расчётом необходимо запустить методику.");
        }
    }

    protected abstract Double calculate(I input);
}
```

## Листинг 3.2 — расчёт первичных баллов по шкалам анкеты

Источник: `src/main/java/ru/psychtest/service/EvaluationEngine.java`.

Метод проверяет полноту и диапазон ответов, инвертирует обратные пункты и группирует сумму по шкалам.

```java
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
            throw new IllegalArgumentException(
                    "Нет ответа на вопрос " + question.number() + ".");
        }
        if (value < question.minValue() || value > question.maxValue()) {
            throw new IllegalArgumentException(
                    "Ответ на вопрос " + question.number()
                            + " выходит за границы шкалы.");
        }
        long scoredValue = question.reverseScored()
                ? question.minValue() + question.maxValue() - value
                : value;
        String scaleCode = question.scaleName() == null
                || question.scaleName().isBlank()
                ? "TOTAL"
                : question.scaleName().trim();
        scaleScores.merge(scaleCode, scoredValue, Long::sum);
    }
    return Map.copyOf(scaleScores);
}
```

## Листинг 3.3 — обработка серии сенсомоторных реакций

Источник: `src/main/java/ru/psychtest/service/ReactionScorer.java`.

Для серии из 5–7 учтённых реакций вычисляется медиана со сниженной надёжностью. При 8 и более реакциях рассчитывается усечённое среднее без крайних значений.

```java
public static Score score(List<Measurement> measurements) {
    List<Measurement> correct = measurements.stream()
            .filter(Measurement::correct)
            .filter(measurement -> measurement.milliseconds() >= 0)
            .sorted(Comparator.comparingLong(Measurement::milliseconds)
                    .thenComparingInt(Measurement::step))
            .toList();

    if (correct.size() < MIN_MEDIAN_MEASUREMENTS) {
        return new Score(null, Set.of(), correct.size(), false);
    }
    if (correct.size() < MIN_VALID_MEASUREMENTS) {
        List<Long> times = correct.stream()
                .map(Measurement::milliseconds)
                .toList();
        int middle = times.size() / 2;
        double median = times.size() % 2 == 0
                ? times.get(middle - 1) / 2.0 + times.get(middle) / 2.0
                : times.get(middle);
        return new Score(median, Set.of(), correct.size(), true);
    }

    Set<Integer> outlierSteps =
            Set.of(correct.getFirst().step(), correct.getLast().step());
    double trimmedMean = correct.subList(1, correct.size() - 1).stream()
            .mapToLong(Measurement::milliseconds)
            .average()
            .orElseThrow();
    return new Score(trimmedMean, outlierSteps, correct.size(), false);
}

public record Measurement(int step, long milliseconds, boolean correct) {
}

public record Score(
        Double averageMilliseconds,
        Set<Integer> outlierSteps,
        int correctCount,
        boolean reducedReliability) {
}
```

## Листинг 3.4 — расчёт коэффициента координации

Источник: `src/main/java/ru/psychtest/service/TremometryScorer.java`.

```java
public static double coordinationPercent(long totalNanos, long contactNanos) {
    if (totalNanos <= 0 || contactNanos < 0 || contactNanos > totalNanos) {
        throw new IllegalArgumentException(
                "Некорректная длительность прохождения тремометрии.");
    }
    return Math.max(0, Math.min(100,
            (double) (totalNanos - contactNanos) / totalNanos * 100));
}
```

## Листинг 3.5 — регистрация светового стимула и реакции

Источник: `src/main/java/ru/psychtest/ui/VisualReactionTestPane.java`.

Момент предъявления сигнала и ответ измеряются монотонным таймером. В результат попадают правильные ответы в диапазоне от 120 до 3000 мс.

```java
private void showStimulus() {
    boolean red = ThreadLocalRandom.current().nextBoolean();
    expectedColor = red ? "red" : "green";
    stimulus.setFill(red ? Color.RED : Color.LIMEGREEN);
    instruction.setText(red
            ? "КРАСНЫЙ — нажмите ЛКМ по кнопке ниже"
            : "ЗЕЛЁНЫЙ — нажмите ПКМ по кнопке ниже");
    response.setText("ЛКМ — красный · ПКМ — зелёный");
    stimulusShownAt = System.nanoTime();
    waitingForResponse = true;
    response.setDisable(false);
}

private void respond(String side) {
    if (!waitingForResponse) {
        return;
    }
    waitingForResponse = false;
    response.setDisable(true);
    long elapsed = (System.nanoTime() - stimulusShownAt) / 1_000_000;
    boolean correct = (expectedColor.equals("red") && side.equals("left"))
            || (expectedColor.equals("green") && side.equals("right"));
    reactions.add(new Reaction(elapsed, correct, expectedColor, side));
    stimulus.setFill(Color.BLACK);
    if (reactions.size() == TRIAL_COUNT) {
        saveTrials();
    } else {
        scheduleStimulus();
    }
}

private static boolean isScorable(Reaction reaction) {
    return reaction.correct()
            && reaction.elapsedMillis() >= 120
            && reaction.elapsedMillis() <= 3000;
}
```

## Листинг 3.6 — выбор панели методики и переход между этапами

Источник: `src/main/java/ru/psychtest/ui/TestRunnerView.java`.

```java
private TestExecutionPane createExecutionPane(
        TestMethod method, boolean completesSession) {
    Consumer<String> saveAndAdvance = this::saveAndAdvance;
    Runnable cancel = () -> onFinished.accept(
            "Сессия отменена. Незавершённые результаты не сохранены.");
    return switch (method.type()) {
        case "color_sequence" -> new ColorGammaTestPane(
                method, sessionId, repository, completesSession, saveAndAdvance, cancel);
        case "visual_reaction" -> new VisualReactionTestPane(
                method, sessionId, repository, completesSession, saveAndAdvance, cancel);
        case "motor_tracking" -> new DynamicTremometryTestPane(
                method, sessionId, repository, completesSession, saveAndAdvance, cancel);
        default -> new QuestionnaireTestPane(
                method, sessionId, repository, completesSession,
                saveAndAdvance, cancel, reactiveStaiOnly);
    };
}

private void saveAndAdvance(String resultSummary) {
    resultSummaries.add(resultSummary);
    currentMethod++;
    if (currentMethod < methods.size()) {
        showCurrentMethod();
    } else {
        onFinished.accept(String.join("\n\n", resultSummaries));
    }
}
```

## Листинг 3.7 — обработка движения курсора при тремометрии

Источник: `src/main/java/ru/psychtest/ui/DynamicTremometryTestPane.java`.

```java
private void onPointerActivity(double x, double y) {
    long now = System.nanoTime();
    if (awaitingStart) {
        if (x <= 24 && Math.abs(y - trackY(12)) <= 12) {
            awaitingStart = false;
            started = true;
            startedAt = now;
            drawAndRecordTrailPoint(x, y, now, false, true);
            status.setText("Тест начат. Следуйте по дорожке.");
            clock.start();
        }
        return;
    }
    if (!started) {
        return;
    }

    boolean pointOutsideTrack = x < 0 || x > canvas.getWidth()
            || Math.abs(y - trackY(clamp(x, 0, canvas.getWidth())))
                    > TRACK_HALF_WIDTH;
    if (pointOutsideTrack) {
        if (!outsideTrack) {
            errors++;
            outsideTrack = true;
            contactStartedAt = now;
            errorsLabel.setText("Выходы за границу: " + errors);
        }
    } else {
        if (outsideTrack) {
            contactNanos += now - contactStartedAt;
        }
        outsideTrack = false;
    }
    drawAndRecordTrailPoint(x, y, now, pointOutsideTrack, false);
    if (x >= canvas.getWidth() - 18
            && Math.abs(y - trackY(canvas.getWidth() - 12))
                    <= TRACK_HALF_WIDTH) {
        finish(now);
    }
}
```

## Листинг 3.8 — транзакционное сохранение результата

Источник: `src/main/java/ru/psychtest/db/DiagnosticRepository.java`.

Ниже приведён сокращённый фрагмент порядка операций метода `saveRun`: блоки INSERT и SQL-нормирования опущены. В полном коде `resultId` присваивается из `RETURNING result_id`.

```java
try (Connection connection = Database.openConnection()) {
    connection.setAutoCommit(false);
    try {
        setAuditUser(connection, sessionSpecialistId(connection, sessionId));
        ensureSessionInProgress(connection, sessionId);

        // INSERT test_results и получение resultId.
        // Нормирование результата через fn_normalize_score(...).
        saveAnswers(connection, resultId, answers);
        saveTrials(connection, resultId, trials);
        saveTremometryPath(connection, resultId, pathPoints);
        saveQuestionnaireScales(
                connection, sessionId, methodId, resultId, scaleScores);
        updateQuestionnaireNormalizedScore(connection, resultId);

        // Расчёт baseline через fn_calc_baseline_delta(...).
        if (completeSession) {
            try (PreparedStatement statement = connection.prepareStatement(
                    "CALL sp_finalize_session(?)")) {
                statement.setLong(1, sessionId);
                statement.execute();
            }
        }
        connection.commit();
        return resultId;
    } catch (SQLException | RuntimeException exception) {
        rollback(connection, exception);
        throw exception;
    }
}
```

## Дополнительные листинги при описании безопасности и дистанционного режима

### Листинг 3.9 — создание и проверка хеша пароля

Источник: `src/main/java/ru/psychtest/security/PasswordHasher.java`.

```java
private static final String ALGORITHM = "PBKDF2WithHmacSHA256";
private static final int ITERATIONS = 310_000;
private static final int SALT_BYTES = 16;
private static final int HASH_BITS = 256;

public static String hash(char[] password) {
    byte[] salt = new byte[SALT_BYTES];
    RANDOM.nextBytes(salt);
    byte[] derived = derive(password, salt, ITERATIONS);
    return "pbkdf2_sha256$" + ITERATIONS + "$"
            + HexFormat.of().formatHex(salt) + "$"
            + HexFormat.of().formatHex(derived);
}

public static boolean verify(char[] password, String encoded) {
    try {
        String[] parts = encoded.split("\\$", -1);
        if (parts.length != 4 || !parts[0].equals("pbkdf2_sha256")) {
            return false;
        }
        int iterations = Integer.parseInt(parts[1]);
        if (iterations < 10_000 || iterations > 2_000_000) {
            return false;
        }
        byte[] expected = HexFormat.of().parseHex(parts[3]);
        byte[] salt = HexFormat.of().parseHex(parts[2]);
        if (salt.length != SALT_BYTES || expected.length != HASH_BITS / 8) {
            return false;
        }
        byte[] actual = derive(password, salt, iterations);
        return MessageDigest.isEqual(expected, actual);
    } catch (IllegalArgumentException exception) {
        return false;
    }
}
```

### Листинг 3.10 — аутентификация клиента дистанционного API

Источник: `src/main/java/ru/psychtest/api/RemoteApiServer.java`.

```java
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
            + ":" + (request.login() == null
                    ? "" : request.login().toLowerCase(Locale.ROOT));
    if (!allowLogin(address)) {
        send(exchange, 429, Map.of(
                "error", "Слишком много попыток входа. Попробуйте позже."));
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
    tokens.put(token,
            new LoginToken(account.respondentId(), Instant.now().plus(TOKEN_LIFETIME)));
    send(exchange, 200, Map.of(
            "accessToken", token,
            "expiresInSeconds", TOKEN_LIFETIME.toSeconds(),
            "login", account.login()));
}
```

`allowLogin` ограничивает частоту попыток. Для удалённого подключения API публикуется через HTTPS reverse proxy; сам сервер привязывается к loopback.
