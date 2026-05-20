package com.aegis.model;

/**
 * AEGIS Deployment State Machine — 6 states, clean transitions.
 *
 * PENDING      → Webhook received, not yet started
 * DEPLOYING    → Container spinning up via Docker
 * PROBATION    → Live but actively monitored (configurable window)
 * LIVE         → Passed probation — promoted to stable
 * ROLLED_BACK  → Tripwire fired — killed and reverted
 * FAILED       → Unrecoverable error (image not found, Docker down, etc.)
 */
public enum DeploymentStatus {
    PENDING,
    DEPLOYING,
    PROBATION,
    LIVE,
    ROLLED_BACK,
    FAILED
}
