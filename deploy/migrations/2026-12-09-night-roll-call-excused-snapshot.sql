-- Additive migration: snapshot approved day-leave excused state on night roll call settlement
-- so later leave cancellations or post-cutoff day leaves cannot rewrite settled night roll calls.
ALTER TABLE teaching_night_roll_call_members
    ADD COLUMN excused_snapshot TINYINT(1) NULL DEFAULT NULL;
