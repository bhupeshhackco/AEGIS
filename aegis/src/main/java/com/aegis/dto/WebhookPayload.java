package com.aegis.dto;

import jakarta.validation.constraints.*;
import lombok.Data;

/**
 * Incoming webhook payload DTO.
 *
 * FIX M-01: Strict @Pattern validation on imageTag and projectId
 *           — rejects malformed inputs before they reach the DB
 * NEW Enterprise Req #9: probationWindowSeconds + warmupGracePeriodSeconds
 *           — per-deployment configurable (overrides global config)
 */
@Data
public class WebhookPayload {

    /**
     * Logical project name — lowercase alphanumeric + hyphens only.
     * FIX M-01: Strict allowlist regex — no SQL injection surface.
     */
    @NotBlank(message = "projectId is required")
    @Pattern(
        regexp = "^[a-z0-9][a-z0-9-]{1,62}$",
        message = "projectId must be lowercase alphanumeric with hyphens (max 63 chars)"
    )
    private String projectId;

    /** Git commit SHA — hex only */
    @NotBlank(message = "commitHash is required")
    @Pattern(
        regexp = "^[a-f0-9]{7,40}$",
        message = "commitHash must be a valid git SHA (7-40 hex chars)"
    )
    private String commitHash;

    /**
     * Docker image tag — strict format: name:tag
     * FIX M-01: Prevents arbitrary string injection into Docker pull commands.
     */
    @NotBlank(message = "imageTag is required")
    @Pattern(
        regexp = "^[a-z0-9._/-]+:[a-zA-Z0-9._-]{1,128}$",
        message = "imageTag must be in format 'name:tag' with valid characters"
    )
    private String imageTag;

    /** Who/what triggered this (CI system, manual, etc.) */
    @Size(max = 100)
    private String triggeredBy;

    /**
     * Enterprise Req #9: Override probation window for this specific deployment.
     * Example: hotfix = 120s, major release = 900s
     * Null = use global probation.poll.count × probation.poll.interval.ms
     */
    @Min(value = 60, message = "Probation window must be at least 60 seconds")
    @Max(value = 3600, message = "Probation window cannot exceed 1 hour")
    private Integer probationWindowSeconds;

    /**
     * Override warmup grace period for this deployment.
     * During warmup, metric breaches are logged but do NOT fire the tripwire.
     * Null = use global default (60 seconds)
     */
    @Min(value = 0)
    @Max(value = 300)
    private Integer warmupGracePeriodSeconds;
}
