-- Proposed PostgreSQL baseline for a new database.
-- Reconcile names and existing objects with the DBeaver export before applying to an existing database.

CREATE TABLE roles (
    role_id SMALLSERIAL PRIMARY KEY,
    code VARCHAR(32) NOT NULL UNIQUE,
    title VARCHAR(64) NOT NULL
);

INSERT INTO roles (code, title) VALUES
    ('ADMIN', 'Администратор'),
    ('SPECIALIST', 'Специалист')
ON CONFLICT (code) DO NOTHING;

CREATE TABLE staff_users (
    staff_id BIGSERIAL PRIMARY KEY,
    login VARCHAR(64) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    full_name VARCHAR(128) NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE staff_user_roles (
    staff_id BIGINT NOT NULL REFERENCES staff_users(staff_id),
    role_id SMALLINT NOT NULL REFERENCES roles(role_id),
    PRIMARY KEY (staff_id, role_id)
);

CREATE TABLE respondents (
    respondent_id BIGSERIAL PRIMARY KEY,
    pseudonym VARCHAR(64) NOT NULL UNIQUE,
    birth_year SMALLINT CHECK (birth_year BETWEEN 1900 AND 2100),
    gender VARCHAR(16) CHECK (gender IN ('female', 'male', 'other', 'unspecified')),
    consent_signed BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE test_methods (
    method_id SERIAL PRIMARY KEY,
    method_code VARCHAR(32) NOT NULL UNIQUE,
    title VARCHAR(128) NOT NULL,
    method_type VARCHAR(24) NOT NULL,
    instruction TEXT,
    is_active BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE test_questions (
    question_id BIGSERIAL PRIMARY KEY,
    method_id INTEGER NOT NULL REFERENCES test_methods(method_id),
    question_number SMALLINT NOT NULL,
    scale_name VARCHAR(64),
    question_text TEXT NOT NULL,
    min_value SMALLINT NOT NULL,
    max_value SMALLINT NOT NULL,
    reverse_scored BOOLEAN NOT NULL DEFAULT FALSE,
    UNIQUE (method_id, question_number),
    CHECK (min_value <= max_value)
);

CREATE TABLE test_sessions (
    session_id BIGSERIAL PRIMARY KEY,
    respondent_id BIGINT NOT NULL REFERENCES respondents(respondent_id),
    specialist_id BIGINT NOT NULL REFERENCES staff_users(staff_id),
    test_mode VARCHAR(16) NOT NULL DEFAULT 'in_person'
        CHECK (test_mode IN ('in_person', 'remote', 'lab')),
    session_status VARCHAR(16) NOT NULL DEFAULT 'in_progress',
    started_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at TIMESTAMPTZ,
    overall_index NUMERIC(5, 2),
    CHECK (session_status IN ('in_progress', 'completed', 'cancelled')),
    CHECK (finished_at IS NULL OR finished_at >= started_at),
    CHECK (overall_index IS NULL OR overall_index BETWEEN 0 AND 100)
);

CREATE TABLE test_results (
    result_id BIGSERIAL PRIMARY KEY,
    session_id BIGINT NOT NULL REFERENCES test_sessions(session_id),
    method_id INTEGER NOT NULL REFERENCES test_methods(method_id),
    raw_score NUMERIC(10, 3),
    normalized_score NUMERIC(5, 2),
    baseline_delta NUMERIC(6, 2),
    is_valid BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (session_id, method_id),
    CHECK (normalized_score IS NULL OR normalized_score BETWEEN 0 AND 100)
);

CREATE TABLE test_answers (
    answer_id BIGSERIAL PRIMARY KEY,
    result_id BIGINT NOT NULL REFERENCES test_results(result_id) ON DELETE CASCADE,
    question_id BIGINT NOT NULL REFERENCES test_questions(question_id),
    answer_value SMALLINT NOT NULL,
    UNIQUE (result_id, question_id)
);

CREATE TABLE test_trial_details (
    trial_id BIGSERIAL PRIMARY KEY,
    result_id BIGINT NOT NULL REFERENCES test_results(result_id) ON DELETE CASCADE,
    step_number SMALLINT NOT NULL,
    measured_value NUMERIC(10, 3) NOT NULL,
    reaction_type VARCHAR(24),
    is_outlier BOOLEAN NOT NULL DEFAULT FALSE,
    UNIQUE (result_id, step_number)
);

CREATE TABLE test_tremometry_path (
    path_point_id BIGSERIAL PRIMARY KEY,
    result_id BIGINT NOT NULL REFERENCES test_results(result_id) ON DELETE CASCADE,
    point_number INTEGER NOT NULL CHECK (point_number > 0),
    x_ratio NUMERIC(8, 6) NOT NULL CHECK (x_ratio BETWEEN 0 AND 1),
    y_ratio NUMERIC(8, 6) NOT NULL CHECK (y_ratio BETWEEN 0 AND 1),
    elapsed_ms BIGINT NOT NULL CHECK (elapsed_ms >= 0),
    outside_track BOOLEAN NOT NULL DEFAULT FALSE,
    UNIQUE (result_id, point_number)
);

CREATE TABLE reference_ranges (
    range_id SERIAL PRIMARY KEY,
    method_id INTEGER NOT NULL REFERENCES test_methods(method_id),
    description VARCHAR(255) NOT NULL,
    raw_min NUMERIC(10, 3),
    raw_max NUMERIC(10, 3),
    normalized_min NUMERIC(5, 2),
    normalized_max NUMERIC(5, 2),
    reverse_direction BOOLEAN NOT NULL DEFAULT FALSE,
    CHECK (raw_min IS NULL OR raw_max IS NULL OR raw_min <= raw_max),
    CHECK (normalized_min IS NULL OR normalized_min BETWEEN 0 AND 100),
    CHECK (normalized_max IS NULL OR normalized_max BETWEEN 0 AND 100),
    CHECK (normalized_min IS NULL OR normalized_max IS NULL OR normalized_min <= normalized_max)
);

CREATE TABLE context_attributes (
    attr_id BIGSERIAL PRIMARY KEY,
    respondent_id BIGINT NOT NULL REFERENCES respondents(respondent_id),
    session_id BIGINT REFERENCES test_sessions(session_id),
    attr_key VARCHAR(64) NOT NULL,
    attr_value VARCHAR(255) NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_sessions_respondent_started
    ON test_sessions (respondent_id, started_at DESC);
CREATE INDEX idx_results_session ON test_results (session_id);
CREATE INDEX idx_tremometry_path_result_order
    ON test_tremometry_path (result_id, point_number);
CREATE INDEX idx_questions_method_order ON test_questions (method_id, question_number);
CREATE INDEX idx_reference_ranges_lookup
    ON reference_ranges (method_id, raw_min, raw_max);

CREATE VIEW v_active_method_questions AS
SELECT
    tm.method_id,
    tm.method_code,
    tm.title AS method_title,
    tm.instruction,
    q.question_id,
    q.question_number,
    q.scale_name,
    q.question_text,
    q.min_value,
    q.max_value,
    q.reverse_scored
FROM test_methods tm
JOIN test_questions q ON q.method_id = tm.method_id
WHERE tm.is_active;

CREATE FUNCTION fn_normalize_score(p_method_id INTEGER, p_raw_score NUMERIC)
RETURNS NUMERIC(5, 2)
LANGUAGE plpgsql
STABLE
AS $$
DECLARE
    score_range reference_ranges%ROWTYPE;
    fraction NUMERIC;
BEGIN
    IF p_raw_score IS NULL THEN
        RETURN NULL;
    END IF;

    SELECT *
    INTO score_range
    FROM reference_ranges
    WHERE method_id = p_method_id
      AND raw_min IS NOT NULL
      AND raw_max IS NOT NULL
      AND normalized_min IS NOT NULL
      AND normalized_max IS NOT NULL
      AND p_raw_score BETWEEN raw_min AND raw_max
    ORDER BY (raw_max - raw_min), range_id
    LIMIT 1;

    IF NOT FOUND THEN
        RETURN NULL;
    END IF;

    IF score_range.raw_max = score_range.raw_min THEN
        RETURN score_range.normalized_min;
    END IF;

    fraction := (p_raw_score - score_range.raw_min)
            / (score_range.raw_max - score_range.raw_min);
    IF score_range.reverse_direction THEN
        fraction := 1 - fraction;
    END IF;

    RETURN round(
            score_range.normalized_min
            + (score_range.normalized_max - score_range.normalized_min) * fraction,
            2);
END;
$$;

CREATE FUNCTION fn_calculate_baseline_delta(p_result_id BIGINT)
RETURNS NUMERIC(6, 2)
LANGUAGE plpgsql
AS $$
DECLARE
    score_delta NUMERIC(6, 2);
BEGIN
    SELECT round(current_result.normalized_score - previous_result.normalized_score, 2)
    INTO score_delta
    FROM test_results current_result
    JOIN test_sessions current_session ON current_session.session_id = current_result.session_id
    JOIN LATERAL (
        SELECT prior_result.normalized_score
        FROM test_results prior_result
        JOIN test_sessions prior_session ON prior_session.session_id = prior_result.session_id
        WHERE prior_result.method_id = current_result.method_id
          AND prior_session.respondent_id = current_session.respondent_id
          AND prior_session.session_status = 'completed'
          AND (
              prior_session.started_at < current_session.started_at
              OR (
                  prior_session.started_at = current_session.started_at
                  AND prior_session.session_id < current_session.session_id
              )
          )
          AND prior_result.normalized_score IS NOT NULL
        ORDER BY prior_session.started_at DESC, prior_session.session_id DESC,
                 prior_result.result_id DESC
        LIMIT 1
    ) previous_result ON TRUE
    WHERE current_result.result_id = p_result_id
      AND current_result.normalized_score IS NOT NULL;

    IF NOT FOUND THEN
        RETURN NULL;
    END IF;

    UPDATE test_results
    SET baseline_delta = score_delta
    WHERE result_id = p_result_id;

    RETURN score_delta;
END;
$$;

CREATE FUNCTION fn_finalize_test_session(p_session_id BIGINT)
RETURNS NUMERIC(5, 2)
LANGUAGE plpgsql
AS $$
DECLARE
    result_index NUMERIC(5, 2);
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM test_results WHERE session_id = p_session_id
    ) THEN
        RAISE EXCEPTION 'Cannot complete a session without results';
    END IF;

    SELECT round(avg(normalized_score), 2)
    INTO result_index
    FROM test_results
    WHERE session_id = p_session_id
      AND is_valid
      AND normalized_score IS NOT NULL;

    UPDATE test_sessions
    SET overall_index = result_index,
        session_status = 'completed'
    WHERE session_id = p_session_id
      AND session_status = 'in_progress';

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Session % is missing or is not in progress', p_session_id;
    END IF;

    RETURN result_index;
END;
$$;

CREATE FUNCTION fn_validate_answer_method()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    result_method_id INTEGER;
    question_method_id INTEGER;
BEGIN
    SELECT method_id INTO result_method_id
    FROM test_results
    WHERE result_id = NEW.result_id;

    SELECT method_id INTO question_method_id
    FROM test_questions
    WHERE question_id = NEW.question_id;

    IF result_method_id IS DISTINCT FROM question_method_id THEN
        RAISE EXCEPTION 'Question % does not belong to result method', NEW.question_id;
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM test_questions
        WHERE question_id = NEW.question_id
          AND NEW.answer_value BETWEEN min_value AND max_value
    ) THEN
        RAISE EXCEPTION 'Answer value is outside the question scale';
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_validate_answer_method
BEFORE INSERT OR UPDATE ON test_answers
FOR EACH ROW EXECUTE FUNCTION fn_validate_answer_method();

CREATE FUNCTION fn_set_session_finished_at()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.session_status = 'completed' AND NEW.finished_at IS NULL THEN
        NEW.finished_at := CURRENT_TIMESTAMP;
    ELSIF NEW.session_status <> 'completed' THEN
        NEW.finished_at := NULL;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_set_session_finished_at
BEFORE INSERT OR UPDATE OF session_status, finished_at ON test_sessions
FOR EACH ROW EXECUTE FUNCTION fn_set_session_finished_at();
