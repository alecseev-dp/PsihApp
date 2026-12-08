-- Additive PostgreSQL objects for depersonalized analytics and remote verification.
-- Apply after schema.sql and before seed_methods.sql.

ALTER TABLE respondents
    ADD COLUMN IF NOT EXISTS public_code UUID DEFAULT gen_random_uuid();
UPDATE respondents SET public_code = gen_random_uuid() WHERE public_code IS NULL;
ALTER TABLE respondents ALTER COLUMN public_code SET NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uq_respondents_public_code ON respondents (public_code);

ALTER TABLE test_methods
    ADD COLUMN IF NOT EXISTS score_weight NUMERIC(8, 4) NOT NULL DEFAULT 1;
ALTER TABLE test_methods
    ADD CONSTRAINT test_methods_score_weight_positive CHECK (score_weight > 0);

ALTER TABLE test_sessions
    ADD COLUMN IF NOT EXISTS session_type VARCHAR(16) NOT NULL DEFAULT 'EXPRESS',
    ADD COLUMN IF NOT EXISTS primary_validity BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN IF NOT EXISTS conclusion TEXT,
    ADD COLUMN IF NOT EXISTS verified_by BIGINT REFERENCES staff_users(staff_id),
    ADD COLUMN IF NOT EXISTS verified_at TIMESTAMPTZ;
DROP TRIGGER IF EXISTS trg_set_session_finished_at ON test_sessions;
ALTER TABLE test_sessions ALTER COLUMN session_status TYPE VARCHAR(24);
ALTER TABLE test_sessions DROP CONSTRAINT IF EXISTS test_sessions_session_status_check;
ALTER TABLE test_sessions
    ADD CONSTRAINT test_sessions_session_status_check
        CHECK (session_status IN (
            'in_progress', 'completed', 'pending_verification',
            'verified', 'rejected', 'cancelled'));
ALTER TABLE test_sessions
    ADD CONSTRAINT test_sessions_type_check
        CHECK (session_type IN ('EXPRESS', 'COMPLEX'));
CREATE OR REPLACE VIEW v_session_results AS
SELECT
    s.session_id,
    s.respondent_id,
    r.pseudonym,
    s.specialist_id,
    u.full_name AS specialist_name,
    s.session_status,
    s.started_at,
    s.finished_at,
    s.overall_index,
    tr.result_id,
    tr.method_id,
    tm.method_code,
    tm.title AS method_title,
    tr.raw_score,
    tr.normalized_score,
    tr.baseline_delta,
    tr.is_valid
FROM test_sessions s
JOIN respondents r ON r.respondent_id = s.respondent_id
JOIN staff_users u ON u.staff_id = s.specialist_id
LEFT JOIN test_results tr ON tr.session_id = s.session_id
LEFT JOIN test_methods tm ON tm.method_id = tr.method_id;

ALTER TABLE reference_ranges
    ADD COLUMN IF NOT EXISTS age_min SMALLINT,
    ADD COLUMN IF NOT EXISTS age_max SMALLINT,
    ADD COLUMN IF NOT EXISTS gender CHAR(1),
    ADD COLUMN IF NOT EXISTS scale_id BIGINT;
ALTER TABLE reference_ranges
    ADD CONSTRAINT reference_ranges_age_check
        CHECK ((age_min IS NULL AND age_max IS NULL)
            OR (age_min IS NOT NULL AND age_max IS NOT NULL AND age_min <= age_max));
ALTER TABLE reference_ranges
    ADD CONSTRAINT reference_ranges_gender_check
        CHECK (gender IS NULL OR gender IN ('F', 'M', 'O', 'U'));

CREATE TABLE IF NOT EXISTS test_method_scales (
    scale_id BIGSERIAL PRIMARY KEY,
    method_id INTEGER NOT NULL REFERENCES test_methods(method_id),
    scale_code VARCHAR(32) NOT NULL,
    scale_title VARCHAR(128) NOT NULL,
    score_min NUMERIC(10, 3),
    score_max NUMERIC(10, 3),
    score_weight NUMERIC(8, 4) NOT NULL DEFAULT 1,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    UNIQUE (method_id, scale_code),
    CHECK (score_weight > 0),
    CHECK ((score_min IS NULL AND score_max IS NULL)
        OR (score_min IS NOT NULL AND score_max IS NOT NULL AND score_min <= score_max))
);
ALTER TABLE reference_ranges
    ADD CONSTRAINT reference_ranges_scale_id_fk
        FOREIGN KEY (scale_id) REFERENCES test_method_scales(scale_id);

CREATE TABLE IF NOT EXISTS test_scale_results (
    result_id BIGINT NOT NULL REFERENCES test_results(result_id) ON DELETE CASCADE,
    scale_id BIGINT NOT NULL REFERENCES test_method_scales(scale_id),
    raw_score NUMERIC(10, 3) NOT NULL,
    normalized_score NUMERIC(5, 2),
    baseline_delta NUMERIC(6, 2),
    is_valid BOOLEAN NOT NULL DEFAULT TRUE,
    PRIMARY KEY (result_id, scale_id),
    CHECK (normalized_score IS NULL OR normalized_score BETWEEN 0 AND 100)
);

CREATE TABLE IF NOT EXISTS test_scale_interpretations (
    interpretation_id BIGSERIAL PRIMARY KEY,
    scale_id BIGINT NOT NULL REFERENCES test_method_scales(scale_id),
    raw_min NUMERIC(10, 3) NOT NULL,
    raw_max NUMERIC(10, 3) NOT NULL,
    interpretation TEXT NOT NULL,
    CHECK (raw_min <= raw_max)
);

CREATE TABLE IF NOT EXISTS test_method_interpretations (
    interpretation_id BIGSERIAL PRIMARY KEY,
    method_id INTEGER NOT NULL REFERENCES test_methods(method_id),
    raw_min NUMERIC(10, 3) NOT NULL,
    raw_max NUMERIC(10, 3) NOT NULL,
    interpretation TEXT NOT NULL,
    CHECK (raw_min <= raw_max),
    UNIQUE (method_id, raw_min, raw_max)
);

CREATE OR REPLACE FUNCTION fn_validate_question_scale()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF NULLIF(btrim(NEW.scale_name), '') IS NOT NULL
       AND NOT EXISTS (
           SELECT 1
           FROM test_method_scales ms
           WHERE ms.method_id = NEW.method_id
             AND ms.scale_code = btrim(NEW.scale_name)
       ) THEN
        RAISE EXCEPTION 'Scale % is not configured for method %',
            NEW.scale_name, NEW.method_id;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_validate_question_scale ON test_questions;
CREATE TRIGGER trg_validate_question_scale
BEFORE INSERT OR UPDATE OF method_id, scale_name ON test_questions
FOR EACH ROW EXECUTE FUNCTION fn_validate_question_scale();

CREATE OR REPLACE FUNCTION fn_validate_reference_scale()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.scale_id IS NOT NULL AND NOT EXISTS (
        SELECT 1
        FROM test_method_scales ms
        WHERE ms.scale_id = NEW.scale_id AND ms.method_id = NEW.method_id
    ) THEN
        RAISE EXCEPTION 'Scale % does not belong to method %',
            NEW.scale_id, NEW.method_id;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_validate_reference_scale ON reference_ranges;
CREATE TRIGGER trg_validate_reference_scale
BEFORE INSERT OR UPDATE OF method_id, scale_id ON reference_ranges
FOR EACH ROW EXECUTE FUNCTION fn_validate_reference_scale();

CREATE OR REPLACE FUNCTION fn_validate_scale_result()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    result_method_id INTEGER;
    score_scale test_method_scales%ROWTYPE;
BEGIN
    SELECT method_id INTO result_method_id
    FROM test_results
    WHERE result_id = NEW.result_id;

    SELECT * INTO score_scale
    FROM test_method_scales
    WHERE scale_id = NEW.scale_id;

    IF NOT FOUND OR score_scale.method_id IS DISTINCT FROM result_method_id THEN
        RAISE EXCEPTION 'Scale % does not belong to result method', NEW.scale_id;
    END IF;
    IF score_scale.score_min IS NOT NULL
       AND NEW.raw_score NOT BETWEEN score_scale.score_min AND score_scale.score_max THEN
        RAISE EXCEPTION 'Score for scale % is outside the configured range', score_scale.scale_code;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_validate_scale_result ON test_scale_results;
CREATE TRIGGER trg_validate_scale_result
BEFORE INSERT OR UPDATE ON test_scale_results
FOR EACH ROW EXECUTE FUNCTION fn_validate_scale_result();

ALTER TABLE test_trial_details
    ADD COLUMN IF NOT EXISTS is_valid BOOLEAN NOT NULL DEFAULT TRUE;

CREATE TABLE IF NOT EXISTS audit_log (
    audit_id BIGSERIAL PRIMARY KEY,
    db_user TEXT NOT NULL,
    app_user_id BIGINT,
    table_name TEXT NOT NULL,
    operation TEXT NOT NULL CHECK (operation IN ('INSERT', 'UPDATE', 'DELETE')),
    record_key TEXT NOT NULL,
    changed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_audit_log_record_changed
    ON audit_log (table_name, record_key, changed_at DESC);

CREATE OR REPLACE FUNCTION fn_normalize_score(
    p_method_id INTEGER,
    p_raw_score NUMERIC,
    p_age INTEGER,
    p_gender CHAR(1))
RETURNS NUMERIC(5, 2)
LANGUAGE sql
STABLE
AS $$
    SELECT round(LEAST(
        selected.normalized_max,
        GREATEST(
            selected.normalized_min,
            CASE
                WHEN selected.raw_min = selected.raw_max THEN selected.normalized_min
                ELSE selected.normalized_min
                    + (selected.normalized_max - selected.normalized_min)
                    * CASE WHEN selected.reverse_direction THEN
                        1 - (p_raw_score - selected.raw_min)
                            / (selected.raw_max - selected.raw_min)
                      ELSE (p_raw_score - selected.raw_min)
                            / (selected.raw_max - selected.raw_min)
                      END
            END)), 2)
    FROM (
        SELECT rr.raw_min, rr.raw_max, rr.normalized_min, rr.normalized_max,
               rr.reverse_direction
        FROM reference_ranges rr
        WHERE rr.method_id = p_method_id
          AND rr.scale_id IS NULL
          AND p_raw_score IS NOT NULL
          AND rr.raw_min IS NOT NULL AND rr.raw_max IS NOT NULL
          AND rr.normalized_min IS NOT NULL AND rr.normalized_max IS NOT NULL
          AND (rr.age_min IS NULL OR p_age BETWEEN rr.age_min AND rr.age_max)
          AND (rr.gender IS NULL OR rr.gender = upper(p_gender))
        ORDER BY
            (rr.age_min IS NOT NULL) DESC,
            (rr.gender IS NOT NULL) DESC,
            COALESCE(rr.age_max - rr.age_min, 32767),
            rr.range_id
        LIMIT 1
    ) selected
$$;

CREATE OR REPLACE FUNCTION fn_normalize_score(p_method_id INTEGER, p_raw_score NUMERIC)
RETURNS NUMERIC(5, 2)
LANGUAGE sql
STABLE
AS $$
    SELECT fn_normalize_score(p_method_id, p_raw_score, NULL, NULL::CHAR(1))
$$;

CREATE OR REPLACE FUNCTION fn_normalize_scale_score(
    p_scale_id BIGINT,
    p_raw_score NUMERIC,
    p_age INTEGER,
    p_gender CHAR(1))
RETURNS NUMERIC(5, 2)
LANGUAGE sql
STABLE
AS $$
    SELECT round(LEAST(
        selected.normalized_max,
        GREATEST(
            selected.normalized_min,
            CASE
                WHEN selected.raw_min = selected.raw_max THEN selected.normalized_min
                ELSE selected.normalized_min
                    + (selected.normalized_max - selected.normalized_min)
                    * CASE WHEN selected.reverse_direction THEN
                        1 - (p_raw_score - selected.raw_min)
                            / (selected.raw_max - selected.raw_min)
                      ELSE (p_raw_score - selected.raw_min)
                            / (selected.raw_max - selected.raw_min)
                      END
            END)), 2)
    FROM (
        SELECT rr.raw_min, rr.raw_max, rr.normalized_min, rr.normalized_max,
               rr.reverse_direction
        FROM reference_ranges rr
        WHERE rr.scale_id = p_scale_id
          AND p_raw_score IS NOT NULL
          AND rr.raw_min IS NOT NULL AND rr.raw_max IS NOT NULL
          AND rr.normalized_min IS NOT NULL AND rr.normalized_max IS NOT NULL
          AND (rr.age_min IS NULL OR p_age BETWEEN rr.age_min AND rr.age_max)
          AND (rr.gender IS NULL OR rr.gender = upper(p_gender))
        ORDER BY
            (rr.age_min IS NOT NULL) DESC,
            (rr.gender IS NOT NULL) DESC,
            COALESCE(rr.age_max - rr.age_min, 32767),
            rr.range_id
        LIMIT 1
    ) selected
$$;

DROP FUNCTION IF EXISTS fn_questionnaire_scales(BIGINT);
CREATE FUNCTION fn_questionnaire_scales(p_result_id BIGINT)
RETURNS TABLE (
    scale_code VARCHAR(32),
    scale_title VARCHAR(128),
    raw_score NUMERIC(10, 3),
    average_score NUMERIC(10, 3),
    normalized_score NUMERIC(5, 2),
    baseline_delta NUMERIC(6, 2),
    validity_status TEXT,
    interpretation TEXT)
LANGUAGE sql
STABLE
AS $$
    SELECT ms.scale_code,
           ms.scale_title,
           sr.raw_score,
           round(sr.raw_score / NULLIF((
               SELECT count(*)
               FROM test_questions q
               JOIN test_results tr ON tr.method_id = q.method_id
               WHERE tr.result_id = p_result_id
                 AND COALESCE(NULLIF(btrim(q.scale_name), ''), 'TOTAL') = ms.scale_code
           ), 0), 2),
           sr.normalized_score,
           sr.baseline_delta,
           CASE WHEN sr.is_valid THEN 'VALID' ELSE 'INVALID' END,
           COALESCE(
               interpretation.interpretation,
               CASE WHEN sr.is_valid
                    THEN 'Интерпретация для этой шкалы не настроена'
                    ELSE 'Результат шкалы помечен как невалидный'
               END)
    FROM test_scale_results sr
    JOIN test_method_scales ms ON ms.scale_id = sr.scale_id
    LEFT JOIN LATERAL (
        SELECT si.interpretation
        FROM test_scale_interpretations si
        WHERE si.scale_id = sr.scale_id
          AND sr.raw_score BETWEEN si.raw_min AND si.raw_max
        ORDER BY (si.raw_max - si.raw_min), si.interpretation_id
        LIMIT 1
    ) interpretation ON TRUE
    WHERE sr.result_id = p_result_id
    ORDER BY ms.scale_code
$$;

CREATE OR REPLACE FUNCTION fn_calc_questionnaire_scale_baseline_delta(
    p_respondent_id BIGINT,
    p_session_id BIGINT,
    p_scale_id BIGINT)
RETURNS NUMERIC(6, 2)
LANGUAGE plpgsql
AS $$
DECLARE
    current_score NUMERIC(5, 2);
    previous_average NUMERIC;
    score_delta NUMERIC(6, 2);
BEGIN
    SELECT sr.normalized_score
    INTO current_score
    FROM test_scale_results sr
    JOIN test_results tr ON tr.result_id = sr.result_id
    JOIN test_sessions s ON s.session_id = tr.session_id
    WHERE tr.session_id = p_session_id
      AND sr.scale_id = p_scale_id
      AND s.respondent_id = p_respondent_id
      AND sr.is_valid;

    IF NOT FOUND OR current_score IS NULL THEN
        RETURN NULL;
    END IF;

    SELECT avg(prior_scale.normalized_score)
    INTO previous_average
    FROM test_scale_results prior_scale
    JOIN test_results prior_result ON prior_result.result_id = prior_scale.result_id
    JOIN test_sessions prior_session ON prior_session.session_id = prior_result.session_id
    JOIN test_sessions current_session ON current_session.session_id = p_session_id
    WHERE prior_session.respondent_id = p_respondent_id
      AND current_session.respondent_id = p_respondent_id
      AND prior_scale.scale_id = p_scale_id
      AND prior_scale.is_valid
      AND prior_scale.normalized_score IS NOT NULL
      AND prior_session.primary_validity
      AND prior_session.session_status IN ('completed', 'verified')
      AND (prior_session.started_at, prior_session.session_id)
          < (current_session.started_at, current_session.session_id);

    IF previous_average IS NULL THEN
        RETURN NULL;
    END IF;

    score_delta := round(current_score - previous_average, 2);
    UPDATE test_scale_results sr
    SET baseline_delta = score_delta
    FROM test_results tr
    WHERE sr.result_id = tr.result_id
      AND tr.session_id = p_session_id
      AND sr.scale_id = p_scale_id;
    RETURN score_delta;
END;
$$;

CREATE OR REPLACE FUNCTION fn_calc_integral_index(p_session_id BIGINT)
RETURNS NUMERIC(5, 2)
LANGUAGE plpgsql
STABLE
AS $$
DECLARE
    result_index NUMERIC(5, 2);
BEGIN
    WITH score_values AS (
        SELECT tr.normalized_score AS score, tm.score_weight AS weight
        FROM test_results tr
        JOIN test_methods tm ON tm.method_id = tr.method_id
        WHERE tr.session_id = p_session_id
          AND tr.is_valid
          AND tr.normalized_score IS NOT NULL
          AND NOT EXISTS (
              SELECT 1 FROM test_scale_results sr WHERE sr.result_id = tr.result_id)
        UNION ALL
        SELECT sr.normalized_score, ms.score_weight
        FROM test_scale_results sr
        JOIN test_results tr ON tr.result_id = sr.result_id
        JOIN test_method_scales ms ON ms.scale_id = sr.scale_id
        WHERE tr.session_id = p_session_id
          AND tr.is_valid
          AND sr.is_valid
          AND sr.normalized_score IS NOT NULL
    )
    SELECT round(sum(score * weight) / NULLIF(sum(weight), 0), 2)
    INTO result_index
    FROM score_values;

    RETURN result_index;
END;
$$;

CREATE OR REPLACE FUNCTION fn_calc_baseline_delta(
    p_respondent_id BIGINT,
    p_session_id BIGINT,
    p_method_id INTEGER)
RETURNS NUMERIC(6, 2)
LANGUAGE plpgsql
AS $$
DECLARE
    current_score NUMERIC(5, 2);
    previous_average NUMERIC;
    score_delta NUMERIC(6, 2);
BEGIN
    SELECT tr.normalized_score
    INTO current_score
    FROM test_results tr
    JOIN test_sessions s ON s.session_id = tr.session_id
    WHERE tr.session_id = p_session_id
      AND tr.method_id = p_method_id
      AND s.respondent_id = p_respondent_id
      AND tr.is_valid;

    IF NOT FOUND OR current_score IS NULL THEN
        RETURN NULL;
    END IF;

    SELECT avg(prior_result.normalized_score)
    INTO previous_average
    FROM test_results prior_result
    JOIN test_sessions prior_session ON prior_session.session_id = prior_result.session_id
    JOIN test_sessions current_session ON current_session.session_id = p_session_id
    WHERE prior_session.respondent_id = p_respondent_id
      AND current_session.respondent_id = p_respondent_id
      AND prior_result.method_id = p_method_id
      AND prior_result.is_valid
      AND prior_result.normalized_score IS NOT NULL
      AND prior_session.primary_validity
      AND prior_session.session_status IN ('completed', 'verified')
      AND (prior_session.started_at, prior_session.session_id)
          < (current_session.started_at, current_session.session_id);

    IF previous_average IS NULL THEN
        RETURN NULL;
    END IF;

    score_delta := round(current_score - previous_average, 2);
    UPDATE test_results
    SET baseline_delta = score_delta
    WHERE session_id = p_session_id AND method_id = p_method_id;
    RETURN score_delta;
END;
$$;

CREATE OR REPLACE FUNCTION fn_session_details(p_session_id BIGINT)
RETURNS TABLE (
    method_code VARCHAR(32),
    method_title VARCHAR(128),
    raw_score NUMERIC(10, 3),
    normalized_score NUMERIC(5, 2),
    baseline_delta NUMERIC(6, 2),
    validity_status TEXT,
    interpretation TEXT)
LANGUAGE sql
STABLE
AS $$
    SELECT tm.method_code,
           tm.title,
           tr.raw_score,
           tr.normalized_score,
           tr.baseline_delta,
           CASE WHEN tr.is_valid THEN 'VALID' ELSE 'INVALID' END,
           CASE
               WHEN NOT tr.is_valid THEN 'Результат помечен как невалидный'
               WHEN tr.normalized_score IS NULL THEN 'Нормативный диапазон не настроен'
               ELSE COALESCE(
                  interpretation.interpretation,
                   'Расчётное значение; пороговая интерпретация не настроена')
           END
    FROM test_results tr
    JOIN test_methods tm ON tm.method_id = tr.method_id
    LEFT JOIN LATERAL (
        SELECT mi.interpretation
        FROM test_method_interpretations mi
        WHERE mi.method_id = tr.method_id
          AND tr.raw_score BETWEEN mi.raw_min AND mi.raw_max
        ORDER BY (mi.raw_max - mi.raw_min), mi.interpretation_id
        LIMIT 1
    ) interpretation ON TRUE
    WHERE tr.session_id = p_session_id
    ORDER BY tm.title
$$;

CREATE OR REPLACE FUNCTION fn_user_dynamics_report(
    p_respondent_id BIGINT,
    p_only_verified BOOLEAN DEFAULT TRUE)
RETURNS TABLE (
    session_id BIGINT,
    started_at TIMESTAMPTZ,
    session_mode VARCHAR(16),
    integral_index NUMERIC(5, 2),
    baseline_delta NUMERIC(6, 2),
    session_rank BIGINT,
    dense_rank BIGINT)
LANGUAGE plpgsql
STABLE
AS $$
BEGIN
    RETURN QUERY
    WITH eligible AS (
        SELECT s.session_id, s.started_at, s.test_mode, s.overall_index,
               s.overall_index - avg(s.overall_index) OVER (
                   PARTITION BY s.respondent_id
                   ORDER BY s.started_at, s.session_id
                   ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING) AS delta
        FROM test_sessions s
        WHERE s.respondent_id = p_respondent_id
          AND s.primary_validity
          AND s.overall_index IS NOT NULL
          AND (
              (p_only_verified AND s.session_status IN ('completed', 'verified'))
              OR (NOT p_only_verified
                  AND s.session_status IN ('completed', 'verified', 'pending_verification'))
          )
    )
    SELECT e.session_id,
           e.started_at,
           e.test_mode,
           e.overall_index,
           round(e.delta, 2)::NUMERIC(6, 2),
           rank() OVER (ORDER BY e.overall_index DESC),
           dense_rank() OVER (ORDER BY e.overall_index DESC)
    FROM eligible e
    ORDER BY e.started_at, e.session_id;
END;
$$;

CREATE OR REPLACE FUNCTION fn_user_dynamics_report(
    p_respondent_code TEXT,
    p_only_verified BOOLEAN DEFAULT TRUE)
RETURNS TABLE (
    session_id BIGINT,
    started_at TIMESTAMPTZ,
    session_mode VARCHAR(16),
    integral_index NUMERIC(5, 2),
    baseline_delta NUMERIC(6, 2),
    session_rank BIGINT,
    dense_rank BIGINT)
LANGUAGE sql
STABLE
AS $$
    SELECT report.session_id,
           report.started_at,
           report.session_mode,
           report.integral_index,
           report.baseline_delta,
           report.session_rank,
           report.dense_rank
    FROM respondents r
    CROSS JOIN LATERAL fn_user_dynamics_report(r.respondent_id, p_only_verified) report
    WHERE r.public_code::TEXT = p_respondent_code
$$;

CREATE OR REPLACE PROCEDURE sp_finalize_session(p_session_id BIGINT)
LANGUAGE plpgsql
AS $$
DECLARE
    session_mode VARCHAR(16);
    session_kind VARCHAR(16);
    result_count INTEGER;
    result_index NUMERIC(5, 2);
    all_results_valid BOOLEAN;
    final_status VARCHAR(24);
BEGIN
    SELECT s.test_mode, s.session_type
    INTO session_mode, session_kind
    FROM test_sessions s
    WHERE s.session_id = p_session_id AND s.session_status = 'in_progress'
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Session % is missing or is not in progress', p_session_id;
    END IF;

    IF EXISTS (
        SELECT 1
        FROM test_results tr
        JOIN test_methods tm ON tm.method_id = tr.method_id
        WHERE tr.session_id = p_session_id
          AND tm.method_code IN ('SAN', 'SPIELBERGER_STAI')
          AND (
              (
                  tm.method_code = 'SAN'
                  AND (
                      (SELECT count(*)
                       FROM test_method_scales ms
                       WHERE ms.method_id = tr.method_id AND ms.is_active) <> 3
                      OR (SELECT count(*)
                          FROM test_scale_results sr
                          WHERE sr.result_id = tr.result_id) <> 3
                      OR EXISTS (
                          SELECT 1
                          FROM test_method_scales ms
                          WHERE ms.method_id = tr.method_id
                            AND ms.is_active
                            AND (SELECT count(*)
                                 FROM test_questions q
                                 WHERE q.method_id = tr.method_id
                                   AND q.scale_name = ms.scale_code) <> 10)
                      OR (SELECT count(*)
                          FROM test_answers ta
                          WHERE ta.result_id = tr.result_id) <> 30
                      OR EXISTS (
                          SELECT 1
                          FROM test_questions q
                          WHERE q.method_id = tr.method_id
                            AND NOT EXISTS (
                                SELECT 1
                                FROM test_answers ta
                                WHERE ta.result_id = tr.result_id
                                  AND ta.question_id = q.question_id))
                  )
              )
              OR (
                  tm.method_code = 'SPIELBERGER_STAI'
                  AND (
                      (session_kind = 'COMPLEX'
                       AND (SELECT count(*)
                            FROM test_scale_results sr
                            WHERE sr.result_id = tr.result_id) <> 2)
                      OR (session_kind = 'EXPRESS'
                          AND (SELECT count(*)
                               FROM test_scale_results sr
                               WHERE sr.result_id = tr.result_id) NOT BETWEEN 1 AND 2)
                      OR (SELECT count(*)
                          FROM test_method_scales ms
                          WHERE ms.method_id = tr.method_id
                            AND ms.is_active) <> 2
                      OR EXISTS (
                          SELECT 1
                          FROM test_scale_results sr
                          JOIN test_method_scales ms ON ms.scale_id = sr.scale_id
                          WHERE sr.result_id = tr.result_id
                            AND (
                                ms.method_id <> tr.method_id
                                OR (SELECT count(*)
                                    FROM test_questions q
                                    WHERE q.method_id = tr.method_id
                                      AND q.scale_name = ms.scale_code) <> 20
                                OR (SELECT count(*)
                                    FROM test_answers ta
                                    JOIN test_questions q ON q.question_id = ta.question_id
                                    WHERE ta.result_id = tr.result_id
                                      AND q.scale_name = ms.scale_code) <> 20
                            ))
                      OR (SELECT count(*)
                          FROM test_answers ta
                          WHERE ta.result_id = tr.result_id)
                         <> COALESCE((
                             SELECT sum((
                                 SELECT count(*)
                                 FROM test_questions q
                                 WHERE q.method_id = tr.method_id
                                   AND q.scale_name = ms.scale_code))
                             FROM test_scale_results sr
                             JOIN test_method_scales ms ON ms.scale_id = sr.scale_id
                             WHERE sr.result_id = tr.result_id
                         ), 0)
                  )
              )
          )
    ) THEN
        RAISE EXCEPTION 'Questionnaire session results require complete answers for each selected scale';
    END IF;

    SELECT count(*)::INTEGER,
           COALESCE(bool_and(
               tr.is_valid
               AND tr.raw_score IS NOT NULL
               AND COALESCE((
                   SELECT bool_and(sr.is_valid AND sr.raw_score IS NOT NULL)
                   FROM test_scale_results sr
                   WHERE sr.result_id = tr.result_id
               ), TRUE)
           ), FALSE)
    INTO result_count, all_results_valid
    FROM test_results tr
    WHERE tr.session_id = p_session_id;

    IF session_kind = 'COMPLEX' AND result_count <> 5 THEN
        RAISE EXCEPTION 'A COMPLEX session requires results from exactly 5 methods; found %',
            result_count;
    ELSIF session_kind = 'EXPRESS' AND result_count NOT BETWEEN 1 AND 2 THEN
        RAISE EXCEPTION 'An EXPRESS session requires results from 1 or 2 methods; found %',
            result_count;
    END IF;

    result_index := fn_calc_integral_index(p_session_id);
    final_status := CASE WHEN session_mode = 'remote'
        THEN 'pending_verification' ELSE 'completed' END;

    UPDATE test_sessions
    SET overall_index = result_index,
        primary_validity = all_results_valid,
        session_status = final_status,
        finished_at = CURRENT_TIMESTAMP
    WHERE session_id = p_session_id;
END;
$$;

CREATE OR REPLACE PROCEDURE sp_verify_remote_session(
    p_session_id BIGINT,
    p_specialist_id BIGINT,
    p_is_valid BOOLEAN,
    p_conclusion TEXT)
LANGUAGE plpgsql
AS $$
DECLARE
    session_status_value VARCHAR(24);
BEGIN
    IF p_conclusion IS NULL OR btrim(p_conclusion) = '' THEN
        RAISE EXCEPTION 'A verification conclusion is required';
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM staff_users su
        JOIN staff_user_roles sur ON sur.staff_id = su.staff_id
        JOIN roles r ON r.role_id = sur.role_id
        WHERE su.staff_id = p_specialist_id
          AND su.is_active
          AND r.code = 'SPECIALIST'
    ) THEN
        RAISE EXCEPTION 'Active specialist account % was not found', p_specialist_id;
    END IF;

    SELECT s.session_status
    INTO session_status_value
    FROM test_sessions s
    WHERE s.session_id = p_session_id
      AND s.test_mode = 'remote'
      AND s.session_status = 'pending_verification'
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Remote session % is not awaiting verification', p_session_id;
    END IF;

    UPDATE test_sessions
    SET session_status = CASE WHEN p_is_valid THEN 'verified' ELSE 'rejected' END,
        primary_validity = p_is_valid AND primary_validity,
        verified_by = p_specialist_id,
        verified_at = CURRENT_TIMESTAMP,
        conclusion = btrim(p_conclusion)
    WHERE session_id = p_session_id;
END;
$$;

CREATE OR REPLACE FUNCTION fn_check_consent_before_session()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM respondents r
        WHERE r.respondent_id = NEW.respondent_id
          AND r.consent_signed
    ) THEN
        RAISE EXCEPTION 'A current signed consent is required before creating a session';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_check_consent_before_session ON test_sessions;
CREATE TRIGGER trg_check_consent_before_session
BEFORE INSERT ON test_sessions
FOR EACH ROW EXECUTE FUNCTION fn_check_consent_before_session();

CREATE OR REPLACE FUNCTION fn_validate_trial_quality()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    method_code_value VARCHAR(32);
BEGIN
    SELECT tm.method_code
    INTO method_code_value
    FROM test_results tr
    JOIN test_methods tm ON tm.method_id = tr.method_id
    WHERE tr.result_id = NEW.result_id;

    IF NEW.measured_value < 0 OR NEW.is_outlier
       OR NEW.reaction_type = 'timeout' THEN
        NEW.is_valid := FALSE;
    END IF;

    IF method_code_value = 'LIGHT_SIGNAL' AND NEW.measured_value < 100 THEN
        NEW.is_valid := FALSE;
    END IF;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_validate_trial_quality ON test_trial_details;
CREATE TRIGGER trg_validate_trial_quality
BEFORE INSERT OR UPDATE ON test_trial_details
FOR EACH ROW EXECUTE FUNCTION fn_validate_trial_quality();

CREATE OR REPLACE FUNCTION fn_sync_result_trial_validity()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    changed_result_id BIGINT;
BEGIN
    changed_result_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.result_id ELSE NEW.result_id END;
    UPDATE test_results tr
    SET is_valid = CASE
        WHEN tr.raw_score IS NULL THEN FALSE
        WHEN EXISTS (
            SELECT 1 FROM test_trial_details any_trial
            WHERE any_trial.result_id = changed_result_id
        ) THEN EXISTS (
            SELECT 1 FROM test_trial_details valid_trial
            WHERE valid_trial.result_id = changed_result_id AND valid_trial.is_valid
        )
        ELSE TRUE
    END
    WHERE tr.result_id = changed_result_id;
    RETURN NULL;
END;
$$;

DROP TRIGGER IF EXISTS trg_sync_result_trial_validity ON test_trial_details;
CREATE TRIGGER trg_sync_result_trial_validity
AFTER INSERT OR UPDATE OR DELETE ON test_trial_details
FOR EACH ROW EXECUTE FUNCTION fn_sync_result_trial_validity();

CREATE OR REPLACE FUNCTION fn_protect_verified_results()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    target_session_id BIGINT;
BEGIN
    target_session_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.session_id ELSE NEW.session_id END;
    IF EXISTS (
        SELECT 1
        FROM test_sessions s
        WHERE s.session_id = target_session_id
          AND s.session_status = 'verified'
    ) THEN
        RAISE EXCEPTION 'Results of verified session % are immutable', target_session_id;
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_protect_verified_results ON test_results;
CREATE TRIGGER trg_protect_verified_results
BEFORE UPDATE OR DELETE ON test_results
FOR EACH ROW EXECUTE FUNCTION fn_protect_verified_results();

CREATE OR REPLACE FUNCTION fn_protect_verified_session()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF OLD.session_status = 'verified' THEN
        RAISE EXCEPTION 'Verified session % is immutable', OLD.session_id;
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_protect_verified_session ON test_sessions;
CREATE TRIGGER trg_protect_verified_session
BEFORE UPDATE OR DELETE ON test_sessions
FOR EACH ROW EXECUTE FUNCTION fn_protect_verified_session();

CREATE OR REPLACE FUNCTION fn_protect_verified_result_detail()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    old_result_id BIGINT;
BEGIN
    old_result_id := OLD.result_id;
    IF EXISTS (
        SELECT 1
        FROM test_results tr
        JOIN test_sessions s ON s.session_id = tr.session_id
        WHERE tr.result_id = old_result_id AND s.session_status = 'verified'
    ) OR (
        TG_OP = 'UPDATE' AND EXISTS (
            SELECT 1
            FROM test_results tr
            JOIN test_sessions s ON s.session_id = tr.session_id
            WHERE tr.result_id = NEW.result_id AND s.session_status = 'verified'
        )
    ) THEN
        RAISE EXCEPTION 'Details of verified result % are immutable', old_result_id;
    END IF;

    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_protect_verified_answers ON test_answers;
CREATE TRIGGER trg_protect_verified_answers
BEFORE UPDATE OR DELETE ON test_answers
FOR EACH ROW EXECUTE FUNCTION fn_protect_verified_result_detail();
DROP TRIGGER IF EXISTS trg_protect_verified_trials ON test_trial_details;
CREATE TRIGGER trg_protect_verified_trials
BEFORE UPDATE OR DELETE ON test_trial_details
FOR EACH ROW EXECUTE FUNCTION fn_protect_verified_result_detail();
DROP TRIGGER IF EXISTS trg_protect_verified_scale_results ON test_scale_results;
CREATE TRIGGER trg_protect_verified_scale_results
BEFORE UPDATE OR DELETE ON test_scale_results
FOR EACH ROW EXECUTE FUNCTION fn_protect_verified_result_detail();
DROP TRIGGER IF EXISTS trg_protect_verified_tremometry_path ON test_tremometry_path;
CREATE TRIGGER trg_protect_verified_tremometry_path
BEFORE UPDATE OR DELETE ON test_tremometry_path
FOR EACH ROW EXECUTE FUNCTION fn_protect_verified_result_detail();

CREATE OR REPLACE FUNCTION fn_audit_log_changes()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    key_value TEXT;
BEGIN
    IF TG_TABLE_NAME = 'test_results' THEN
        key_value := CASE WHEN TG_OP = 'DELETE' THEN OLD.result_id::TEXT ELSE NEW.result_id::TEXT END;
    ELSIF TG_TABLE_NAME = 'test_sessions' THEN
        key_value := CASE WHEN TG_OP = 'DELETE' THEN OLD.session_id::TEXT ELSE NEW.session_id::TEXT END;
    ELSIF TG_TABLE_NAME = 'staff_users' THEN
        key_value := CASE WHEN TG_OP = 'DELETE' THEN OLD.staff_id::TEXT ELSE NEW.staff_id::TEXT END;
    ELSIF TG_TABLE_NAME = 'respondents' THEN
        key_value := CASE WHEN TG_OP = 'DELETE' THEN OLD.respondent_id::TEXT ELSE NEW.respondent_id::TEXT END;
    ELSIF TG_TABLE_NAME = 'test_answers' THEN
        key_value := CASE WHEN TG_OP = 'DELETE' THEN OLD.answer_id::TEXT ELSE NEW.answer_id::TEXT END;
    ELSIF TG_TABLE_NAME = 'test_trial_details' THEN
        key_value := CASE WHEN TG_OP = 'DELETE' THEN OLD.trial_id::TEXT ELSE NEW.trial_id::TEXT END;
    ELSIF TG_TABLE_NAME = 'test_scale_results' THEN
        key_value := CASE
            WHEN TG_OP = 'DELETE' THEN OLD.result_id::TEXT || ':' || OLD.scale_id::TEXT
            ELSE NEW.result_id::TEXT || ':' || NEW.scale_id::TEXT
        END;
    ELSIF TG_TABLE_NAME = 'context_attributes' THEN
        key_value := CASE WHEN TG_OP = 'DELETE' THEN OLD.attr_id::TEXT ELSE NEW.attr_id::TEXT END;
    ELSE
        RAISE EXCEPTION 'Audit trigger is not configured for table %', TG_TABLE_NAME;
    END IF;

    INSERT INTO audit_log (db_user, app_user_id, table_name, operation, record_key)
    VALUES (
        current_user,
        NULLIF(current_setting('app.user_id', TRUE), '')::BIGINT,
        TG_TABLE_NAME,
        TG_OP,
        key_value);
    RETURN NULL;
END;
$$;

DROP TRIGGER IF EXISTS trg_audit_log_test_results ON test_results;
CREATE TRIGGER trg_audit_log_test_results
AFTER INSERT OR UPDATE OR DELETE ON test_results
FOR EACH ROW EXECUTE FUNCTION fn_audit_log_changes();
DROP TRIGGER IF EXISTS trg_audit_log_test_sessions ON test_sessions;
CREATE TRIGGER trg_audit_log_test_sessions
AFTER INSERT OR UPDATE OR DELETE ON test_sessions
FOR EACH ROW EXECUTE FUNCTION fn_audit_log_changes();
DROP TRIGGER IF EXISTS trg_audit_log_staff_users ON staff_users;
CREATE TRIGGER trg_audit_log_staff_users
AFTER INSERT OR UPDATE OR DELETE ON staff_users
FOR EACH ROW EXECUTE FUNCTION fn_audit_log_changes();
DROP TRIGGER IF EXISTS trg_audit_log_respondents ON respondents;
CREATE TRIGGER trg_audit_log_respondents
AFTER INSERT OR UPDATE OR DELETE ON respondents
FOR EACH ROW EXECUTE FUNCTION fn_audit_log_changes();
DROP TRIGGER IF EXISTS trg_audit_log_test_answers ON test_answers;
CREATE TRIGGER trg_audit_log_test_answers
AFTER INSERT OR UPDATE OR DELETE ON test_answers
FOR EACH ROW EXECUTE FUNCTION fn_audit_log_changes();
DROP TRIGGER IF EXISTS trg_audit_log_trials ON test_trial_details;
CREATE TRIGGER trg_audit_log_trials
AFTER INSERT OR UPDATE OR DELETE ON test_trial_details
FOR EACH ROW EXECUTE FUNCTION fn_audit_log_changes();
DROP TRIGGER IF EXISTS trg_audit_log_scale_results ON test_scale_results;
CREATE TRIGGER trg_audit_log_scale_results
AFTER INSERT OR UPDATE OR DELETE ON test_scale_results
FOR EACH ROW EXECUTE FUNCTION fn_audit_log_changes();
DROP TRIGGER IF EXISTS trg_audit_log_context_attributes ON context_attributes;
CREATE TRIGGER trg_audit_log_context_attributes
AFTER INSERT OR UPDATE OR DELETE ON context_attributes
FOR EACH ROW EXECUTE FUNCTION fn_audit_log_changes();

CREATE OR REPLACE FUNCTION fn_set_session_finished_at()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.session_status IN ('completed', 'pending_verification', 'verified', 'rejected')
       AND NEW.finished_at IS NULL THEN
        NEW.finished_at := CURRENT_TIMESTAMP;
    ELSIF NEW.session_status IN ('in_progress', 'cancelled') THEN
        NEW.finished_at := NULL;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_set_session_finished_at
BEFORE INSERT OR UPDATE OF session_status, finished_at ON test_sessions
FOR EACH ROW EXECUTE FUNCTION fn_set_session_finished_at();

CREATE OR REPLACE VIEW v_respondents_depersonalized AS
SELECT
    r.public_code::TEXT AS respondent_code,
    r.gender,
    CASE
        WHEN r.birth_year IS NULL THEN 'unknown'
        WHEN extract(year FROM CURRENT_DATE)::INTEGER - r.birth_year < 18 THEN 'under_18'
        WHEN extract(year FROM CURRENT_DATE)::INTEGER - r.birth_year < 30 THEN '18_29'
        WHEN extract(year FROM CURRENT_DATE)::INTEGER - r.birth_year < 45 THEN '30_44'
        WHEN extract(year FROM CURRENT_DATE)::INTEGER - r.birth_year < 60 THEN '45_59'
        ELSE '60_plus'
    END AS age_group,
    r.consent_signed
FROM respondents r;

CREATE OR REPLACE VIEW v_remote_sessions_pending AS
SELECT
    s.session_id,
    r.public_code::TEXT AS respondent_code,
    d.age_group,
    r.gender,
    s.started_at,
    s.finished_at,
    s.specialist_id,
    u.full_name AS specialist_name,
    COALESCE(context.context_factors, '') AS context_factors,
    s.primary_validity
FROM test_sessions s
JOIN respondents r ON r.respondent_id = s.respondent_id
JOIN v_respondents_depersonalized d ON d.respondent_code = r.public_code::TEXT
JOIN staff_users u ON u.staff_id = s.specialist_id
LEFT JOIN LATERAL (
    SELECT string_agg(ca.attr_key || '=' || ca.attr_value, '; ' ORDER BY ca.attr_key) AS context_factors
    FROM context_attributes ca
    WHERE ca.session_id = s.session_id
) context ON TRUE
WHERE s.test_mode = 'remote'
  AND s.session_status = 'pending_verification';

CREATE OR REPLACE VIEW v_session_protocols_full AS
SELECT
    s.session_id,
    r.public_code::TEXT AS respondent_code,
    u.full_name AS specialist_name,
    CASE s.test_mode
        WHEN 'remote' THEN 'REMOTE'
        WHEN 'lab' THEN 'LAB'
        ELSE 'IN_PERSON'
    END AS session_mode,
    s.session_type,
    s.session_status,
    s.started_at,
    s.finished_at,
    s.primary_validity,
    COALESCE(context.context_factors, '') AS context_factors,
    s.overall_index AS integral_index,
    tm.method_id,
    tm.method_code,
    tm.title AS method_title,
    tr.raw_score,
    tr.normalized_score,
    tr.baseline_delta,
    tr.is_valid AS method_validity,
    s.conclusion
FROM test_sessions s
JOIN respondents r ON r.respondent_id = s.respondent_id
JOIN staff_users u ON u.staff_id = s.specialist_id
LEFT JOIN test_results tr ON tr.session_id = s.session_id
LEFT JOIN test_methods tm ON tm.method_id = tr.method_id
LEFT JOIN LATERAL (
    SELECT string_agg(ca.attr_key || '=' || ca.attr_value, '; ' ORDER BY ca.attr_key) AS context_factors
    FROM context_attributes ca
    WHERE ca.session_id = s.session_id
) context ON TRUE;

CREATE MATERIALIZED VIEW IF NOT EXISTS mv_user_dynamics_summary AS
WITH eligible AS (
    SELECT s.session_id,
           s.respondent_id,
           r.public_code::TEXT AS respondent_code,
           CASE
               WHEN r.birth_year IS NULL THEN 'unknown'
               WHEN extract(year FROM s.started_at)::INTEGER - r.birth_year < 18 THEN 'under_18'
               WHEN extract(year FROM s.started_at)::INTEGER - r.birth_year < 30 THEN '18_29'
               WHEN extract(year FROM s.started_at)::INTEGER - r.birth_year < 45 THEN '30_44'
               WHEN extract(year FROM s.started_at)::INTEGER - r.birth_year < 60 THEN '45_59'
               ELSE '60_plus'
           END AS age_group,
           s.started_at,
           s.test_mode AS session_mode,
           s.overall_index AS integral_index,
           avg(s.overall_index) OVER (
               PARTITION BY s.respondent_id
               ORDER BY s.started_at, s.session_id
               ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING) AS prior_individual_norm
    FROM test_sessions s
    JOIN respondents r ON r.respondent_id = s.respondent_id
    WHERE s.session_type = 'COMPLEX'
      AND s.session_status IN ('completed', 'verified')
      AND s.primary_validity
      AND s.overall_index IS NOT NULL
)
SELECT session_id,
       respondent_id,
       respondent_code,
       age_group,
       started_at,
       session_mode,
       integral_index,
       prior_individual_norm::NUMERIC(5, 2) AS individual_norm,
       round(integral_index - prior_individual_norm, 2)::NUMERIC(6, 2) AS trend_delta
FROM eligible;
CREATE UNIQUE INDEX IF NOT EXISTS uq_mv_user_dynamics_summary_session
    ON mv_user_dynamics_summary (session_id);

CREATE MATERIALIZED VIEW IF NOT EXISTS mv_method_norm_stats AS
WITH score_rows AS (
    SELECT tr.method_id,
           tm.method_code,
           tm.title AS method_title,
           ''::VARCHAR(32) AS scale_code,
           ''::VARCHAR(128) AS scale_title,
           tr.normalized_score AS score,
           s.respondent_id,
           r.birth_year,
           s.started_at
    FROM test_results tr
    JOIN test_sessions s ON s.session_id = tr.session_id
    JOIN respondents r ON r.respondent_id = s.respondent_id
    JOIN test_methods tm ON tm.method_id = tr.method_id
    WHERE tr.is_valid
      AND tr.normalized_score IS NOT NULL
      AND NOT EXISTS (
          SELECT 1 FROM test_scale_results sr WHERE sr.result_id = tr.result_id)
      AND s.primary_validity
      AND s.session_status IN ('completed', 'verified')
    UNION ALL
    SELECT tr.method_id,
           tm.method_code,
           tm.title,
           ms.scale_code,
           ms.scale_title,
           sr.normalized_score,
           s.respondent_id,
           r.birth_year,
           s.started_at
    FROM test_scale_results sr
    JOIN test_results tr ON tr.result_id = sr.result_id
    JOIN test_sessions s ON s.session_id = tr.session_id
    JOIN respondents r ON r.respondent_id = s.respondent_id
    JOIN test_methods tm ON tm.method_id = tr.method_id
    JOIN test_method_scales ms ON ms.scale_id = sr.scale_id
    WHERE tr.is_valid
      AND sr.is_valid
      AND sr.normalized_score IS NOT NULL
      AND s.primary_validity
      AND s.session_status IN ('completed', 'verified')
),
eligible AS (
    SELECT score_rows.*,
           CASE
               WHEN birth_year IS NULL THEN 'unknown'
               WHEN extract(year FROM started_at)::INTEGER - birth_year < 18 THEN 'under_18'
               WHEN extract(year FROM started_at)::INTEGER - birth_year < 30 THEN '18_29'
               WHEN extract(year FROM started_at)::INTEGER - birth_year < 45 THEN '30_44'
               WHEN extract(year FROM started_at)::INTEGER - birth_year < 60 THEN '45_59'
               ELSE '60_plus'
           END AS age_group
    FROM score_rows
)
SELECT method_id,
       method_code,
       CASE WHEN scale_code = '' THEN method_title
            ELSE method_title || ' — ' || scale_title
       END AS method_title,
       scale_code,
       age_group,
       count(*)::BIGINT AS sample_count,
       round(avg(score), 2)::NUMERIC(5, 2) AS mean_score,
       round((percentile_cont(0.5) WITHIN GROUP (ORDER BY score))::NUMERIC, 2)
           ::NUMERIC(5, 2) AS median_score,
       round((percentile_cont(0.1) WITHIN GROUP (ORDER BY score))::NUMERIC, 2)
           ::NUMERIC(5, 2) AS p10,
       round((percentile_cont(0.9) WITHIN GROUP (ORDER BY score))::NUMERIC, 2)
           ::NUMERIC(5, 2) AS p90
FROM eligible
GROUP BY method_id, method_code, method_title, scale_code, scale_title, age_group;
CREATE UNIQUE INDEX IF NOT EXISTS uq_mv_method_norm_stats_group
    ON mv_method_norm_stats (method_id, scale_code, age_group);

CREATE INDEX IF NOT EXISTS idx_reference_ranges_demographic
    ON reference_ranges (method_id, age_min, age_max, gender);
CREATE INDEX IF NOT EXISTS idx_sessions_pending_verification
    ON test_sessions (finished_at DESC)
    WHERE test_mode = 'remote' AND session_status = 'pending_verification';
