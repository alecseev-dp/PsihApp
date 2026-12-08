BEGIN;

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

COMMIT;
