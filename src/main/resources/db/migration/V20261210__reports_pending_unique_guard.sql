-- APPLY (MySQL 8+): pending-only uniqueness for reports.
-- Deployment requirement: run this script on each environment. Do NOT rely on
-- Hibernate ddl-auto / columnDefinition to create a STORED GENERATED column or
-- unique index. If Hibernate already added a plain VARCHAR pending_dup_guard,
-- this script FAILS until that column is dropped by an operator (no auto DROP).
-- Do not execute against live DB from this change set; apply in a planned window.
--
-- VERIFY after apply:
--   SELECT COLUMN_NAME, EXTRA, GENERATION_EXPRESSION
--     FROM information_schema.columns
--    WHERE table_schema = DATABASE() AND table_name = 'reports'
--      AND column_name = 'pending_dup_guard';
--   -- EXTRA must contain STORED GENERATED
--   SHOW INDEX FROM reports WHERE Key_name = 'uk_reports_pending_once';
--   SELECT pending_dup_guard, COUNT(*) c FROM reports
--    WHERE pending_dup_guard IS NOT NULL GROUP BY pending_dup_guard HAVING c > 1;
--   -- must return 0 rows
--
-- Idempotent: re-run is a no-op when generated column + unique already exist.

-- 1) Drop the defective unique(reporter, target, status) if present.
SET @drop_old := (
  SELECT IF(
    COUNT(*) > 0,
    'ALTER TABLE reports DROP INDEX uk_reports_reporter_target_status',
    'SELECT 1'
  )
  FROM information_schema.statistics
  WHERE table_schema = DATABASE()
    AND table_name = 'reports'
    AND index_name = 'uk_reports_reporter_target_status'
);
PREPARE stmt FROM @drop_old;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2) If pending_dup_guard exists but is NOT generated, fail (no auto DROP / rewrite).
SET @bad_plain := (
  SELECT COUNT(*)
  FROM information_schema.columns
  WHERE table_schema = DATABASE()
    AND table_name = 'reports'
    AND column_name = 'pending_dup_guard'
    AND EXTRA NOT LIKE '%GENERATED%'
);
SET @fail_plain := IF(
  @bad_plain > 0,
  'SIGNAL SQLSTATE ''45000'' SET MESSAGE_TEXT = ''pending_dup_guard exists as a normal column; drop it manually then re-run this migration (no auto-drop)''',
  'SELECT 1'
);
PREPARE stmt FROM @fail_plain;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3) Duplicate PENDING preflight: fail safely, do not delete rows.
SET @dup_pending := (
  SELECT COUNT(*) FROM (
    SELECT reporter_id, target_type, target_id
    FROM reports
    WHERE UPPER(status) = 'PENDING'
    GROUP BY reporter_id, target_type, target_id
    HAVING COUNT(*) > 1
  ) d
);
SET @fail_dup := IF(
  @dup_pending > 0,
  'SIGNAL SQLSTATE ''45000'' SET MESSAGE_TEXT = ''Duplicate PENDING reports exist; resolve duplicates manually then re-run (no auto-delete)''',
  'SELECT 1'
);
PREPARE stmt FROM @fail_dup;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 4) Generated guard: value only when PENDING; NULL otherwise (UNIQUE allows many NULLs).
SET @add_col := (
  SELECT IF(
    COUNT(*) = 0,
    'ALTER TABLE reports ADD COLUMN pending_dup_guard VARCHAR(120) GENERATED ALWAYS AS (CASE WHEN UPPER(status) = ''PENDING'' THEN CONCAT(reporter_id, '':'', target_type, '':'', target_id) ELSE NULL END) STORED',
    'SELECT 1'
  )
  FROM information_schema.columns
  WHERE table_schema = DATABASE()
    AND table_name = 'reports'
    AND column_name = 'pending_dup_guard'
);
PREPARE stmt FROM @add_col;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @add_uk := (
  SELECT IF(
    COUNT(*) = 0,
    'ALTER TABLE reports ADD UNIQUE KEY uk_reports_pending_once (pending_dup_guard)',
    'SELECT 1'
  )
  FROM information_schema.statistics
  WHERE table_schema = DATABASE()
    AND table_name = 'reports'
    AND index_name = 'uk_reports_pending_once'
);
PREPARE stmt FROM @add_uk;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ROLLBACK (manual):
-- ALTER TABLE reports DROP INDEX uk_reports_pending_once;
-- ALTER TABLE reports DROP COLUMN pending_dup_guard;
-- ALTER TABLE reports ADD UNIQUE KEY uk_reports_reporter_target_status (reporter_id, target_type, target_id, status);
