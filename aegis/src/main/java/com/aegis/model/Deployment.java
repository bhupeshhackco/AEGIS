package com.aegis.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

/**
 * Permanent audit record for every deployment attempt.
 *
 * FIX R-03: Added Lombok @Data + @Builder (original doc had no getters/setters)
 * FIX C-02: Schema now managed by Flyway V1 migration — not Hibernate ddl-auto
 * NEW: Added triggeredBy, probationWindowSeconds, warmupGracePeriodSeconds
 *      for per-deployment configurable probation (Enterprise requirement #9)
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "deployments", indexes = {
    // FIX M-03: DB indexes — prevents full table scan on every probation poll
    @Index(name = "idx_project_status", columnList = "project_id, status"),
    @Index(name = "idx_project_created", columnList = "project_id, created_at")
})
public class Deployment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "project_id", nullable = false)
    private String projectId;

    @Column(name = "commit_hash", nullable = false)
    private String commitHash;

    @Column(name = "image_tag", nullable = false)
    private String imageTag;

    /** Docker container ID — null until DEPLOYING state */
    @Column(name = "container_id")
    private String containerId;

    /** Previous stable container ID — rollback target */
    @Column(name = "previous_container_id")
    private String previousContainerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DeploymentStatus status;

    /** Who/what triggered this deployment (e.g. "github-actions", "manual") */
    @Column(name = "triggered_by")
    private String triggeredBy;

    /**
     * FIX Enterprise Req #9: Per-deployment probation window.
     * Passed in webhook payload — overrides global config if set.
     * Null = use global probation.poll.count setting.
     */
    @Column(name = "probation_window_seconds")
    private Integer probationWindowSeconds;

    /**
     * FIX S-02: Warmup grace period — polls during this window are ignored.
     * Prevents false rollbacks from container startup CPU spikes.
     * Default: 60 seconds (first 6 polls skipped).
     */
    @Column(name = "warmup_grace_period_seconds")
    private Integer warmupGracePeriodSeconds;

    /** Human-readable rollback/failure reason for audit trail */
    @Column(name = "failure_reason", columnDefinition = "TEXT")
    private String failureReason;

    /** CPU % reading that triggered the rollback — for post-incident analysis */
    @Column(name = "cpu_at_rollback")
    private Double cpuAtRollback;

    /** HTTP error rate % reading that triggered rollback */
    @Column(name = "error_rate_at_rollback")
    private Double errorRateAtRollback;

    /** How many consecutive bad polls fired before tripwire triggered */
    @Column(name = "consecutive_failures_at_rollback")
    private Integer consecutiveFailuresAtRollback;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "promoted_at")
    private LocalDateTime promotedAt;

    @Column(name = "rolled_back_at")
    private LocalDateTime rolledBackAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
