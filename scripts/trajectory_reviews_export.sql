-- Export the admin review labels for offline analysis / a future retraining run.
--
-- Usage:
--   docker exec -i delivery_postgres psql -U admin -d delivery_db < scripts/trajectory_reviews_export.sql
--
-- One row per reviewed delivery. decision = CONFIRMED is the positive label,
-- DISMISSED the negative one; ESCALATED is pending and must be excluded from
-- training (label is null). The snapshot columns record what the admin saw at
-- review time; the Redis score trail itself expires after six hours.

select
  delivery_id,
  decision,
  case decision
    when 'CONFIRMED' then 1
    when 'DISMISSED' then 0
    else null
  end as label,
  note,
  reviewed_by,
  reviewed_at,
  flagged,
  flagged_fixes,
  total_fixes,
  peak_score,
  threshold
from trajectory_reviews
order by reviewed_at desc;
