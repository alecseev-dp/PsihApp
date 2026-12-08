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
