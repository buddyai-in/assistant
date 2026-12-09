-- Audit module schema V2 (CP-P1-27): records issued under each data key, for the 2^31-record rollover (ADR-007 section 2).
-- Keep logically identical to ../postgresql/V2__subject_key_record_count.sql.

ALTER TABLE subject_keys ADD COLUMN record_count BIGINT NOT NULL DEFAULT 0;
