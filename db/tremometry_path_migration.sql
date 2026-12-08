CREATE TABLE IF NOT EXISTS test_tremometry_path (
    path_point_id BIGSERIAL PRIMARY KEY,
    result_id BIGINT NOT NULL REFERENCES test_results(result_id) ON DELETE CASCADE,
    point_number INTEGER NOT NULL CHECK (point_number > 0),
    x_ratio NUMERIC(8, 6) NOT NULL CHECK (x_ratio BETWEEN 0 AND 1),
    y_ratio NUMERIC(8, 6) NOT NULL CHECK (y_ratio BETWEEN 0 AND 1),
    elapsed_ms BIGINT NOT NULL CHECK (elapsed_ms >= 0),
    outside_track BOOLEAN NOT NULL DEFAULT FALSE,
    UNIQUE (result_id, point_number)
);

CREATE INDEX IF NOT EXISTS idx_tremometry_path_result_order
    ON test_tremometry_path (result_id, point_number);

DROP TRIGGER IF EXISTS trg_protect_verified_tremometry_path ON test_tremometry_path;
CREATE TRIGGER trg_protect_verified_tremometry_path
BEFORE UPDATE OR DELETE ON test_tremometry_path
FOR EACH ROW EXECUTE FUNCTION fn_protect_verified_result_detail();
