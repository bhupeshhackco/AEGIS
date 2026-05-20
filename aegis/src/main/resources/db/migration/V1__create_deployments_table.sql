-- AEGIS Gateway — Flyway Migration V1
-- FIX C-02: Replaces Hibernate ddl-auto=update with versioned, auditable schema
-- Run automatically on startup via Flyway

CREATE TABLE IF NOT EXISTS deployments (
    id                              BIGSERIAL PRIMARY KEY,
    project_id                      VARCHAR(63)     NOT NULL,
    commit_hash                     VARCHAR(40)     NOT NULL,
    image_tag                       VARCHAR(256)    NOT NULL,
    container_id                    VARCHAR(128),
    previous_container_id           VARCHAR(128),
    status                          VARCHAR(20)     NOT NULL,
    triggered_by                    VARCHAR(100),
    probation_window_seconds        INTEGER,
    warmup_grace_period_seconds     INTEGER,
    failure_reason                  TEXT,
    cpu_at_rollback                 DOUBLE PRECISION,
    error_rate_at_rollback          DOUBLE PRECISION,
    consecutive_failures_at_rollback INTEGER,
    created_at                      TIMESTAMP       NOT NULL DEFAULT NOW(),
    updated_at                      TIMESTAMP,
    promoted_at                     TIMESTAMP,
    rolled_back_at                  TIMESTAMP,

    CONSTRAINT chk_status CHECK (status IN (
        'PENDING','DEPLOYING','PROBATION','LIVE','ROLLED_BACK','FAILED'
    )),
    CONSTRAINT chk_project_id CHECK (project_id ~ '^[a-z0-9][a-z0-9-]{1,62}$'),
    CONSTRAINT chk_commit_hash CHECK (commit_hash ~ '^[a-f0-9]{7,40}$')
);

COMMENT ON TABLE deployments IS 'AEGIS deployment audit log — every deployment attempt, immutable history';
COMMENT ON COLUMN deployments.consecutive_failures_at_rollback IS 'Number of consecutive poll failures that triggered rollback';
COMMENT ON COLUMN deployments.warmup_grace_period_seconds IS 'Seconds after container start during which metric breaches are ignored';
