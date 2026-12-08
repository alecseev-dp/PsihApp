BEGIN;

CREATE TEMP TABLE repaired_test_results (
    result_id BIGINT PRIMARY KEY
) ON COMMIT DROP;

WITH scale_scores AS (
    SELECT sr.result_id,
           round(
               sum(sr.normalized_score * ms.score_weight)
                   / NULLIF(sum(ms.score_weight), 0),
               2)::NUMERIC(5, 2) AS normalized_score
    FROM test_scale_results sr
    JOIN test_method_scales ms ON ms.scale_id = sr.scale_id
    WHERE sr.is_valid
      AND sr.normalized_score IS NOT NULL
    GROUP BY sr.result_id
),
updated AS (
    UPDATE test_results tr
    SET normalized_score = scale_scores.normalized_score
    FROM scale_scores
    WHERE tr.result_id = scale_scores.result_id
      AND tr.normalized_score IS NULL
      AND EXISTS (
          SELECT 1
          FROM test_sessions s
          WHERE s.session_id = tr.session_id
            AND s.session_status IN ('completed', 'pending_verification')
      )
    RETURNING tr.result_id
)
INSERT INTO repaired_test_results (result_id)
SELECT result_id FROM updated;

WITH light_medians AS (
    SELECT tr.result_id,
           s.started_at,
           r.birth_year,
           r.gender,
           percentile_cont(0.5) WITHIN GROUP (ORDER BY td.measured_value)::NUMERIC(10, 3)
               AS median_ms
    FROM test_results tr
    JOIN test_methods tm ON tm.method_id = tr.method_id
    JOIN test_sessions s ON s.session_id = tr.session_id
    JOIN respondents r ON r.respondent_id = s.respondent_id
    JOIN test_trial_details td ON td.result_id = tr.result_id
    WHERE tm.method_code = 'LIGHT_SIGNAL'
      AND tr.raw_score IS NULL
      AND s.session_status IN ('completed', 'pending_verification')
      AND td.is_valid
      AND td.measured_value BETWEEN 120 AND 3000
    GROUP BY tr.result_id, s.started_at, r.birth_year, r.gender
    HAVING count(*) BETWEEN 5 AND 7
),
updated AS (
    UPDATE test_results tr
    SET raw_score = light_medians.median_ms,
        normalized_score = fn_normalize_score(
            tr.method_id,
            light_medians.median_ms,
            CASE WHEN light_medians.birth_year IS NULL THEN NULL
                 ELSE extract(year FROM light_medians.started_at)::INTEGER
                     - light_medians.birth_year END,
            CASE light_medians.gender
                WHEN 'female' THEN 'F'
                WHEN 'male' THEN 'M'
                WHEN 'other' THEN 'O'
                WHEN 'unspecified' THEN 'U'
                ELSE NULL
            END),
        is_valid = TRUE
    FROM light_medians
    WHERE tr.result_id = light_medians.result_id
    RETURNING tr.result_id
)
INSERT INTO repaired_test_results (result_id)
SELECT result_id FROM updated
ON CONFLICT DO NOTHING;

DO $$
DECLARE
    repaired RECORD;
BEGIN
    FOR repaired IN
        SELECT DISTINCT s.respondent_id, s.session_id, tr.method_id
        FROM repaired_test_results rtr
        JOIN test_results tr ON tr.result_id = rtr.result_id
        JOIN test_sessions s ON s.session_id = tr.session_id
    LOOP
        PERFORM fn_calc_baseline_delta(
            repaired.respondent_id, repaired.session_id, repaired.method_id);
    END LOOP;
END;
$$;

UPDATE test_sessions s
SET overall_index = fn_calc_integral_index(s.session_id),
    primary_validity = COALESCE((
        SELECT bool_and(
            tr.is_valid
            AND tr.raw_score IS NOT NULL
            AND COALESCE((
                SELECT bool_and(sr.is_valid AND sr.raw_score IS NOT NULL)
                FROM test_scale_results sr
                WHERE sr.result_id = tr.result_id
            ), TRUE))
        FROM test_results tr
        WHERE tr.session_id = s.session_id
    ), FALSE)
WHERE s.session_id IN (
    SELECT DISTINCT tr.session_id
    FROM repaired_test_results rtr
    JOIN test_results tr ON tr.result_id = rtr.result_id
)
  AND s.session_status IN ('completed', 'pending_verification');

COMMIT;
