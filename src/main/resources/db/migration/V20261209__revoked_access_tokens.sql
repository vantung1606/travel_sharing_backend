-- APPLY (MySQL):
--   SOURCE this file against wayfare_db, or run the statements below.
-- ROLLBACK:
--   DROP TABLE IF EXISTS revoked_access_tokens;
--   ALTER TABLE users DROP COLUMN token_invalid_before;

CREATE TABLE IF NOT EXISTS revoked_access_tokens (
  id BIGINT NOT NULL AUTO_INCREMENT,
  token_hash VARCHAR(64) NOT NULL,
  user_id BIGINT NOT NULL,
  expires_at DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY idx_revoked_token_hash (token_hash),
  KEY idx_revoked_token_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- MySQL 8.0.34 does not support ADD COLUMN IF NOT EXISTS.
SET @add_cutoff := (
  SELECT IF(
    COUNT(*) = 0,
    'ALTER TABLE users ADD COLUMN token_invalid_before DATETIME(6) NULL',
    'SELECT 1'
  )
  FROM information_schema.columns
  WHERE table_schema = DATABASE()
    AND table_name = 'users'
    AND column_name = 'token_invalid_before'
);
PREPARE stmt FROM @add_cutoff;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
