-- BigQuery Standard SQL. Requires Crashlytics AND Firebase sessions exports.
-- Not executed/verified against a live export yet. No data means no measured rate.
-- Session-based team KPI, NOT Google Play's daily-active-user ANR rate.
-- Re-run after late uploads; recent/never-reopened crashed apps can be under-reported.
DECLARE start_at TIMESTAMP DEFAULT TIMESTAMP_SUB(CURRENT_TIMESTAMP(), INTERVAL 8 DAY);
DECLARE end_at TIMESTAMP DEFAULT TIMESTAMP_SUB(CURRENT_TIMESTAMP(), INTERVAL 1 DAY);
WITH sessions AS (
  SELECT DISTINCT session_id, application.build_version AS build,
    DATE(event_timestamp, 'Asia/Seoul') AS session_day
  FROM `notouch-team-17.firebase_sessions.dev_gazedot_ANDROID`
  WHERE event_timestamp >= start_at AND event_timestamp < end_at
    AND event_type = 'SESSION_START' AND crashlytics_data_collection_enabled
    AND SAFE_CAST(SPLIT(operating_system.display_version, '.')[SAFE_OFFSET(0)] AS INT64) >= 11
), anrs AS (
  SELECT DISTINCT firebase_session_id
  FROM `notouch-team-17.firebase_crashlytics.dev_gazedot_ANDROID`
  WHERE error_type = 'ANR' AND event_timestamp >= start_at
    AND event_timestamp < CURRENT_TIMESTAMP()
)
SELECT session_day, build, COUNT(DISTINCT s.session_id) AS eligible_sessions,
  COUNT(DISTINCT a.firebase_session_id) AS sessions_with_anr,
  SAFE_DIVIDE(COUNT(DISTINCT a.firebase_session_id), COUNT(DISTINCT s.session_id)) AS anr_rate,
  SAFE_DIVIDE(COUNT(DISTINCT a.firebase_session_id), COUNT(DISTINCT s.session_id)) < 0.01 AS observed_target_met
FROM sessions s LEFT JOIN anrs a ON s.session_id = a.firebase_session_id
GROUP BY session_day, build ORDER BY session_day, build;
