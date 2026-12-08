INSERT INTO test_methods (method_code, title, method_type, instruction, is_active)
VALUES
    (
        'COLOR_GAMMA',
        'Цветовая гамма',
        'color_sequence',
        'Запомните показанную последовательность из четырёх цветов и повторите её цифрами 1–9 или 0. Всего будет 12 попыток.',
        TRUE
    ),
    (
        'LIGHT_SIGNAL',
        'Световая реакция',
        'visual_reaction',
        'На красный сигнал нажмите ЛКМ на кнопке ответа, на зелёный — ПКМ. Время от появления сигнала до щелчка записывается в миллисекундах; всего 12 попыток.',
        TRUE
    ),
    (
        'DYNAMIC_TREMOMETRY',
        'Динамическая тремометрия',
        'motor_tracking',
        'Проведите курсор по дорожке, не касаясь её границ, за минимальное время.',
        TRUE
    ),
    (
        'SAN',
        'Самочувствие, активность, настроение (САН)',
        'questionnaire',
        'Выберите, какое из двух слов ближе к вашему состоянию. Крайние оценки соответствуют словам под шкалой, промежуточные — смешанному состоянию.',
        FALSE
    ),
    (
        'SPIELBERGER_STAI',
        'Шкала тревожности Спилбергера—Ханина',
        'questionnaire',
        'Вопросы и ключи загружены. Методика пока неактивна до утверждения вариантов ответов для обеих субшкал.',
        FALSE
    )
ON CONFLICT (method_code) DO NOTHING;

UPDATE test_methods
SET instruction = 'Запомните показанную последовательность из четырёх цветов и повторите её цифрами 1–9 или 0. Всего будет 12 попыток.'
WHERE method_code = 'COLOR_GAMMA';

UPDATE test_methods
SET instruction = 'На красный сигнал нажмите ЛКМ на кнопке ответа, на зелёный — ПКМ. Время от появления сигнала до щелчка записывается в миллисекундах; всего 12 попыток.'
WHERE method_code = 'LIGHT_SIGNAL';

INSERT INTO test_method_scales (method_id, scale_code, scale_title, score_min, score_max)
SELECT tm.method_id, scale_data.scale_code, scale_data.scale_title,
       scale_data.score_min, scale_data.score_max
FROM test_methods tm
JOIN (VALUES
    ('SAN', 'SAN_W', 'Самочувствие', 10::NUMERIC, 70::NUMERIC),
    ('SAN', 'SAN_A', 'Активность', 10::NUMERIC, 70::NUMERIC),
    ('SAN', 'SAN_M', 'Настроение', 10::NUMERIC, 70::NUMERIC),
    ('SPIELBERGER_STAI', 'STAI_S', 'Реактивная тревожность', NULL::NUMERIC, NULL::NUMERIC),
    ('SPIELBERGER_STAI', 'STAI_T', 'Личностная тревожность', NULL::NUMERIC, NULL::NUMERIC)
) AS scale_data(method_code, scale_code, scale_title, score_min, score_max)
    ON scale_data.method_code = tm.method_code
ON CONFLICT (method_id, scale_code) DO UPDATE
SET scale_title = EXCLUDED.scale_title,
    score_min = EXCLUDED.score_min,
    score_max = EXCLUDED.score_max;

UPDATE test_method_scales ms
SET score_min = ranges.score_min,
    score_max = ranges.score_max,
    score_weight = ranges.score_weight
FROM test_methods tm
JOIN (VALUES
    ('SAN', 'SAN_W', 10::NUMERIC, 70::NUMERIC, 0.3333::NUMERIC),
    ('SAN', 'SAN_A', 10::NUMERIC, 70::NUMERIC, 0.3333::NUMERIC),
    ('SAN', 'SAN_M', 10::NUMERIC, 70::NUMERIC, 0.3333::NUMERIC),
    ('SPIELBERGER_STAI', 'STAI_S', 20::NUMERIC, 80::NUMERIC, 0.5::NUMERIC),
    ('SPIELBERGER_STAI', 'STAI_T', 20::NUMERIC, 80::NUMERIC, 0.5::NUMERIC)
) AS ranges(method_code, scale_code, score_min, score_max, score_weight)
    ON ranges.method_code = tm.method_code
WHERE ms.method_id = tm.method_id
  AND ms.scale_code = ranges.scale_code;

UPDATE test_methods
SET score_weight = 1
WHERE method_code IN ('COLOR_GAMMA', 'LIGHT_SIGNAL', 'DYNAMIC_TREMOMETRY');

INSERT INTO reference_ranges (
    method_id, scale_id, description, raw_min, raw_max,
    normalized_min, normalized_max, reverse_direction)
SELECT tm.method_id,
       ms.scale_id,
       'scale-normalization-v1',
       ranges.raw_min,
       ranges.raw_max,
       0,
       100,
       ranges.reverse_direction
FROM test_methods tm
JOIN (VALUES
    ('SAN', 'SAN_W', 10::NUMERIC, 70::NUMERIC, FALSE),
    ('SAN', 'SAN_A', 10::NUMERIC, 70::NUMERIC, FALSE),
    ('SAN', 'SAN_M', 10::NUMERIC, 70::NUMERIC, FALSE),
    ('SPIELBERGER_STAI', 'STAI_S', 20::NUMERIC, 80::NUMERIC, TRUE),
    ('SPIELBERGER_STAI', 'STAI_T', 20::NUMERIC, 80::NUMERIC, TRUE)
) AS ranges(method_code, scale_code, raw_min, raw_max, reverse_direction)
    ON ranges.method_code = tm.method_code
JOIN test_method_scales ms
    ON ms.method_id = tm.method_id
   AND ms.scale_code = ranges.scale_code
WHERE NOT EXISTS (
    SELECT 1
    FROM reference_ranges existing
    WHERE existing.method_id = tm.method_id
      AND existing.scale_id = ms.scale_id
      AND existing.description = 'scale-normalization-v1');

INSERT INTO test_scale_interpretations (scale_id, raw_min, raw_max, interpretation)
SELECT ms.scale_id, bands.raw_min, bands.raw_max, bands.interpretation
FROM test_methods tm
JOIN (VALUES
    ('SAN', 'SAN_W', 10::NUMERIC, 39::NUMERIC, 'Низкое самочувствие'),
    ('SAN', 'SAN_W', 40::NUMERIC, 50::NUMERIC, 'Нормальный уровень самочувствия'),
    ('SAN', 'SAN_W', 51::NUMERIC, 70::NUMERIC, 'Высокое самочувствие'),
    ('SAN', 'SAN_A', 10::NUMERIC, 39::NUMERIC, 'Сниженная активность'),
    ('SAN', 'SAN_A', 40::NUMERIC, 50::NUMERIC, 'Нормальная активность'),
    ('SAN', 'SAN_A', 51::NUMERIC, 70::NUMERIC, 'Высокая активность'),
    ('SAN', 'SAN_M', 10::NUMERIC, 39::NUMERIC, 'Сниженное настроение'),
    ('SAN', 'SAN_M', 40::NUMERIC, 50::NUMERIC, 'Нормальное настроение'),
    ('SAN', 'SAN_M', 51::NUMERIC, 70::NUMERIC, 'Высокое настроение'),
    ('SPIELBERGER_STAI', 'STAI_S', 20::NUMERIC, 30::NUMERIC, 'Низкая ситуативная тревожность'),
    ('SPIELBERGER_STAI', 'STAI_S', 31::NUMERIC, 44::NUMERIC, 'Умеренная ситуативная тревожность'),
    ('SPIELBERGER_STAI', 'STAI_S', 45::NUMERIC, 80::NUMERIC, 'Высокая ситуативная тревожность'),
    ('SPIELBERGER_STAI', 'STAI_T', 20::NUMERIC, 30::NUMERIC, 'Низкая личностная тревожность'),
    ('SPIELBERGER_STAI', 'STAI_T', 31::NUMERIC, 44::NUMERIC, 'Умеренная личностная тревожность'),
    ('SPIELBERGER_STAI', 'STAI_T', 45::NUMERIC, 80::NUMERIC, 'Высокая личностная тревожность')
) AS bands(method_code, scale_code, raw_min, raw_max, interpretation)
    ON bands.method_code = tm.method_code
JOIN test_method_scales ms
    ON ms.method_id = tm.method_id
   AND ms.scale_code = bands.scale_code
WHERE NOT EXISTS (
    SELECT 1
    FROM test_scale_interpretations existing
    WHERE existing.scale_id = ms.scale_id
      AND existing.raw_min = bands.raw_min
      AND existing.raw_max = bands.raw_max);

INSERT INTO reference_ranges (
    method_id, description, raw_min, raw_max,
    normalized_min, normalized_max, reverse_direction)
SELECT tm.method_id,
       'method-normalization-v1',
       bands.raw_min,
       bands.raw_max,
       0,
       100,
       bands.reverse_direction
FROM test_methods tm
JOIN (VALUES
    ('LIGHT_SIGNAL', 180::NUMERIC, 600::NUMERIC, TRUE),
    ('COLOR_GAMMA', 350::NUMERIC, 1200::NUMERIC, TRUE),
    ('DYNAMIC_TREMOMETRY', 0::NUMERIC, 100::NUMERIC, FALSE)
) AS bands(method_code, raw_min, raw_max, reverse_direction)
    ON bands.method_code = tm.method_code
WHERE NOT EXISTS (
    SELECT 1
    FROM reference_ranges existing
    WHERE existing.method_id = tm.method_id
      AND existing.scale_id IS NULL
      AND existing.description = 'method-normalization-v1');

INSERT INTO test_method_interpretations (method_id, raw_min, raw_max, interpretation)
SELECT tm.method_id, bands.raw_min, bands.raw_max, bands.interpretation
FROM test_methods tm
JOIN (VALUES
    ('LIGHT_SIGNAL', 0::NUMERIC, 260::NUMERIC, 'Высокая скорость реакции'),
    ('LIGHT_SIGNAL', 261::NUMERIC, 380::NUMERIC, 'Нормальное время реакции'),
    ('LIGHT_SIGNAL', 381::NUMERIC, 9999999.999::NUMERIC, 'Замедление реакции или утомление'),
    ('COLOR_GAMMA', 0::NUMERIC, 550::NUMERIC, 'Высокая скорость обработки'),
    ('COLOR_GAMMA', 551::NUMERIC, 850::NUMERIC, 'Нормальное время выполнения'),
    ('COLOR_GAMMA', 851::NUMERIC, 9999999.999::NUMERIC, 'Возможно снижение внимания'),
    ('DYNAMIC_TREMOMETRY', 0::NUMERIC, 74::NUMERIC, 'Выраженный тремор'),
    ('DYNAMIC_TREMOMETRY', 75::NUMERIC, 89::NUMERIC, 'Умеренное утомление'),
    ('DYNAMIC_TREMOMETRY', 90::NUMERIC, 100::NUMERIC, 'Высокая координация')
) AS bands(method_code, raw_min, raw_max, interpretation)
    ON bands.method_code = tm.method_code
ON CONFLICT (method_id, raw_min, raw_max) DO UPDATE
SET interpretation = EXCLUDED.interpretation;

-- SAN responses use the displayed word order; reverse-scored items are inverted for scoring.
INSERT INTO test_questions (
    method_id, question_number, scale_name, question_text, min_value, max_value, reverse_scored)
SELECT tm.method_id,
       question_data.question_number,
       question_data.scale_code,
       question_data.question_text,
       1,
       7,
       question_data.reverse_scored
FROM test_methods tm
JOIN (VALUES
    (1, 'SAN_W', 'Самочувствие хорошее — Самочувствие плохое', TRUE),
    (2, 'SAN_W', 'Чувствую себя сильным — Чувствую себя слабым', TRUE),
    (3, 'SAN_A', 'Пассивный — Активный', FALSE),
    (4, 'SAN_A', 'Малоподвижный — Подвижный', FALSE),
    (5, 'SAN_M', 'Весёлый — Грустный', TRUE),
    (6, 'SAN_M', 'Хорошее настроение — Плохое настроение', TRUE),
    (7, 'SAN_W', 'Работоспособный — Разбитый', TRUE),
    (8, 'SAN_W', 'Полный сил — Обессиленный', TRUE),
    (9, 'SAN_A', 'Медлительный — Быстрый', FALSE),
    (10, 'SAN_A', 'Бездеятельный — Деятельный', FALSE),
    (11, 'SAN_M', 'Счастливый — Несчастный', TRUE),
    (12, 'SAN_M', 'Жизнерадостный — Мрачный', TRUE),
    (13, 'SAN_W', 'Напряжённый — Расслабленный', FALSE),
    (14, 'SAN_W', 'Здоровый — Больной', TRUE),
    (15, 'SAN_A', 'Безучастный — Увлечённый', FALSE),
    (16, 'SAN_A', 'Равнодушный — Взволнованный', FALSE),
    (17, 'SAN_M', 'Восторженный — Унылый', TRUE),
    (18, 'SAN_M', 'Радостный — Печальный', TRUE),
    (19, 'SAN_W', 'Отдохнувший — Усталый', TRUE),
    (20, 'SAN_W', 'Свежий — Изнурённый', TRUE),
    (21, 'SAN_A', 'Сонливый — Возбуждённый', FALSE),
    (22, 'SAN_A', 'Желание отдохнуть — Желание работать', FALSE),
    (23, 'SAN_M', 'Спокойный — Озабоченный', TRUE),
    (24, 'SAN_M', 'Оптимистичный — Пессимистичный', TRUE),
    (25, 'SAN_W', 'Выносливый — Утомляемый', TRUE),
    (26, 'SAN_W', 'Бодрый — Вялый', TRUE),
    (27, 'SAN_A', 'Соображать трудно — Соображать легко', FALSE),
    (28, 'SAN_A', 'Рассеянный — Внимательный', FALSE),
    (29, 'SAN_M', 'Полный надежд — Разочарованный', TRUE),
    (30, 'SAN_M', 'Довольный — Недовольный', TRUE)
) AS question_data(question_number, scale_code, question_text, reverse_scored)
    ON TRUE
WHERE tm.method_code = 'SAN'
ON CONFLICT (method_id, question_number) DO UPDATE
SET scale_name = EXCLUDED.scale_name,
    question_text = EXCLUDED.question_text,
    min_value = EXCLUDED.min_value,
    max_value = EXCLUDED.max_value,
    reverse_scored = EXCLUDED.reverse_scored;

UPDATE test_methods
SET is_active = TRUE,
    instruction = 'Выберите, какое из двух слов ближе к вашему состоянию. Крайние оценки соответствуют словам под шкалой, промежуточные — смешанному состоянию.'
WHERE method_code = 'SAN';

INSERT INTO test_questions (
    method_id, question_number, scale_name, question_text, min_value, max_value, reverse_scored)
SELECT tm.method_id,
       question_data.question_number,
       question_data.scale_code,
       question_data.question_text,
       1,
       4,
       question_data.reverse_scored
FROM test_methods tm
JOIN (VALUES
    (1, 'STAI_S', 'Я спокоен', TRUE),
    (2, 'STAI_S', 'Мне ничто не угрожает', TRUE),
    (3, 'STAI_S', 'Я нахожусь в напряжении', FALSE),
    (4, 'STAI_S', 'Я испытываю сожаление', FALSE),
    (5, 'STAI_S', 'Я чувствую себя свободно', TRUE),
    (6, 'STAI_S', 'Я расстроен', FALSE),
    (7, 'STAI_S', 'Меня волнуют возможные неудачи', FALSE),
    (8, 'STAI_S', 'Я чувствую себя отдохнувшим', TRUE),
    (9, 'STAI_S', 'Я встревожен', FALSE),
    (10, 'STAI_S', 'Я испытываю чувство внутреннего удовлетворения', TRUE),
    (11, 'STAI_S', 'Я уверен в себе', TRUE),
    (12, 'STAI_S', 'Я нервничаю', FALSE),
    (13, 'STAI_S', 'Я не нахожу себе места', FALSE),
    (14, 'STAI_S', 'Я взвинчен', FALSE),
    (15, 'STAI_S', 'Я не чувствую скованности, напряжённости', TRUE),
    (16, 'STAI_S', 'Я доволен', TRUE),
    (17, 'STAI_S', 'Я озабочен', FALSE),
    (18, 'STAI_S', 'Я слишком возбуждён и мне не по себе', FALSE),
    (19, 'STAI_S', 'Мне радостно', TRUE),
    (20, 'STAI_S', 'Мне приятно', TRUE),
    (21, 'STAI_T', 'Я испытываю удовольствие', TRUE),
    (22, 'STAI_T', 'Я очень быстро устаю', FALSE),
    (23, 'STAI_T', 'Я легко могу заплакать', FALSE),
    (24, 'STAI_T', 'Я хотел бы быть таким же счастливым, как и другие', FALSE),
    (25, 'STAI_T', 'Нередко я проигрываю из-за того, что недостаточно быстро принимаю решения', FALSE),
    (26, 'STAI_T', 'Обычно я чувствую себя бодрым', TRUE),
    (27, 'STAI_T', 'Я спокоен, хладнокровен и собран', TRUE),
    (28, 'STAI_T', 'Ожидаемые трудности обычно очень тревожат меня', FALSE),
    (29, 'STAI_T', 'Я слишком переживаю из-за пустяков', FALSE),
    (30, 'STAI_T', 'Я вполне счастлив', TRUE),
    (31, 'STAI_T', 'Я принимаю всё слишком близко к сердцу', FALSE),
    (32, 'STAI_T', 'Мне не хватает уверенности в себе', FALSE),
    (33, 'STAI_T', 'Обычно я чувствую себя в безопасности', TRUE),
    (34, 'STAI_T', 'Я стараюсь избегать критических ситуаций и трудностей', FALSE),
    (35, 'STAI_T', 'У меня бывает хандра', FALSE),
    (36, 'STAI_T', 'Я доволен', TRUE),
    (37, 'STAI_T', 'Всякие пустяки отвлекают и волнуют меня', FALSE),
    (38, 'STAI_T', 'Я так сильно переживаю свои разочарования, что потом долго не могу о них забыть', FALSE),
    (39, 'STAI_T', 'Я уравновешенный человек', TRUE),
    (40, 'STAI_T', 'Меня охватывает сильное беспокойство, когда я думаю о своих делах и заботах', FALSE)
) AS question_data(question_number, scale_code, question_text, reverse_scored)
    ON TRUE
WHERE tm.method_code = 'SPIELBERGER_STAI'
ON CONFLICT (method_id, question_number) DO UPDATE
SET scale_name = EXCLUDED.scale_name,
    question_text = EXCLUDED.question_text,
    min_value = EXCLUDED.min_value,
    max_value = EXCLUDED.max_value,
    reverse_scored = EXCLUDED.reverse_scored;

UPDATE test_methods
SET is_active = TRUE,
    instruction = 'Для каждого утверждения выберите один вариант: 1 — «Нет, это совсем не так», 2 — «Пожалуй, так», 3 — «Верно», 4 — «Совершенно верно». Полная методика включает ситуативную и личностную субшкалы; в точечном режиме можно пройти только ситуативную субшкалу.'
WHERE method_code = 'SPIELBERGER_STAI';
