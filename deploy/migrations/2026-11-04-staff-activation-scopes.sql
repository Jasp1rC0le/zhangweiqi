-- Apply only with the approved pending-account creation. Does not activate any account.
-- Prerequisite: 2026-11-04-teacher-activation.sql (apply this file after it).
-- Existing teacher activation stays off until a separately chosen secure delivery is available.
ALTER TABLE teaching_pending_teacher_accounts ADD COLUMN teaching_role VARCHAR(16) NOT NULL DEFAULT 'TEACHER';
ALTER TABLE teaching_pending_teacher_accounts ADD COLUMN class_scope_json TEXT NULL;
ALTER TABLE teaching_pending_teacher_accounts ADD CONSTRAINT uq_pending_staff_profile UNIQUE(school_id,teacher_candidate_id);
