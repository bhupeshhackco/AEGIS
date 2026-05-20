-- AEGIS Gateway — Flyway Migration V2
-- FIX M-03: Performance indexes — prevents full table scan on every probation poll

-- Primary query pattern: find LIVE deployment by project for rollback targeting
CREATE INDEX IF NOT EXISTS idx_project_status
    ON deployments(project_id, status);

-- Secondary query pattern: deployment history sorted by time
CREATE INDEX IF NOT EXISTS idx_project_created
    ON deployments(project_id, created_at DESC);

-- Tertiary: find container by Docker container ID (used during Docker events)
CREATE INDEX IF NOT EXISTS idx_container_id
    ON deployments(container_id) WHERE container_id IS NOT NULL;

-- Stale cleanup query: find old active deployments on restart
CREATE INDEX IF NOT EXISTS idx_status_created
    ON deployments(status, created_at) WHERE status IN ('PENDING','DEPLOYING','PROBATION');
