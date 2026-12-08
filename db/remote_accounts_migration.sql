CREATE TABLE IF NOT EXISTS respondent_accounts (
    account_id BIGSERIAL PRIMARY KEY,
    respondent_id BIGINT NOT NULL UNIQUE REFERENCES respondents(respondent_id),
    login VARCHAR(64) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS remote_test_assignments (
    assignment_id BIGSERIAL PRIMARY KEY,
    respondent_id BIGINT NOT NULL REFERENCES respondents(respondent_id),
    specialist_id BIGINT NOT NULL REFERENCES staff_users(staff_id),
    assignment_status VARCHAR(16) NOT NULL DEFAULT 'assigned'
        CHECK (assignment_status IN ('assigned', 'in_progress', 'completed', 'cancelled')),
    session_id BIGINT UNIQUE REFERENCES test_sessions(session_id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ
);

CREATE TABLE IF NOT EXISTS remote_assignment_methods (
    assignment_id BIGINT NOT NULL REFERENCES remote_test_assignments(assignment_id) ON DELETE CASCADE,
    method_id INTEGER NOT NULL REFERENCES test_methods(method_id),
    PRIMARY KEY (assignment_id, method_id)
);

CREATE INDEX IF NOT EXISTS idx_remote_assignments_respondent_status
    ON remote_test_assignments (respondent_id, assignment_status, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_remote_assignments_specialist
    ON remote_test_assignments (specialist_id, assignment_status, created_at DESC);

CREATE OR REPLACE FUNCTION fn_audit_remote_changes()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    key_value TEXT;
BEGIN
    IF TG_TABLE_NAME = 'respondent_accounts' THEN
        key_value := CASE
            WHEN TG_OP = 'DELETE' THEN OLD.account_id::TEXT
            ELSE NEW.account_id::TEXT
        END;
    ELSIF TG_TABLE_NAME = 'remote_test_assignments' THEN
        key_value := CASE
            WHEN TG_OP = 'DELETE' THEN OLD.assignment_id::TEXT
            ELSE NEW.assignment_id::TEXT
        END;
    ELSIF TG_TABLE_NAME = 'remote_assignment_methods' THEN
        key_value := CASE
            WHEN TG_OP = 'DELETE' THEN OLD.assignment_id::TEXT || ':' || OLD.method_id::TEXT
            ELSE NEW.assignment_id::TEXT || ':' || NEW.method_id::TEXT
        END;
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

DROP TRIGGER IF EXISTS trg_audit_respondent_accounts ON respondent_accounts;
CREATE TRIGGER trg_audit_respondent_accounts
AFTER INSERT OR UPDATE OR DELETE ON respondent_accounts
FOR EACH ROW EXECUTE FUNCTION fn_audit_remote_changes();

DROP TRIGGER IF EXISTS trg_audit_remote_test_assignments ON remote_test_assignments;
CREATE TRIGGER trg_audit_remote_test_assignments
AFTER INSERT OR UPDATE OR DELETE ON remote_test_assignments
FOR EACH ROW EXECUTE FUNCTION fn_audit_remote_changes();

DROP TRIGGER IF EXISTS trg_audit_remote_assignment_methods ON remote_assignment_methods;
CREATE TRIGGER trg_audit_remote_assignment_methods
AFTER INSERT OR UPDATE OR DELETE ON remote_assignment_methods
FOR EACH ROW EXECUTE FUNCTION fn_audit_remote_changes();
