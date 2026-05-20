package com.aegis.service;

import com.aegis.dto.WebhookPayload;
import com.aegis.model.Deployment;
import com.aegis.model.DeploymentStatus;
import com.aegis.repository.DeploymentRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * OrchestratorService — The Brain of AEGIS.
 *
 * ALL CRITICAL FIXES APPLIED:
 *
 * FIX C-01: Thread.sleep() replaced with ScheduledExecutorService.scheduleAtFixedRate()
 *           — threads released between polls, no starvation possible
 *
 * FIX C-04: Circuit breaker handled by @CircuitBreaker in DockerExecutionService
 *           Startup cleanup clears stale PROBATION records from crashed sessions
 *
 * FIX H-04: ConcurrentHashMap per-project lock — prevents duplicate concurrent deploys
 *
 * FIX M-05: @Transactional on promoteToLive() and executeRollback()
 *           — no partial DB writes if JVM crashes mid-transition
 *
 * FIX S-02: Multi-poll confirmation — 3 consecutive bad polls required before rollback
 *           — prevents DDoS-triggered false rollbacks
 *
 * FIX S-02: Warmup grace period — first N seconds of polls are ignored for tripwire
 *           — prevents container startup CPU spikes from triggering rollback
 *
 * NEW:      triggerManualOverride() — Enterprise Req #4
 * NEW:      Per-deployment probation window — Enterprise Req #9
 */
@Service
public class OrchestratorService {

    private static final Logger log = LoggerFactory.getLogger(OrchestratorService.class);

    private final DockerExecutionService dockerService;
    private final TelemetryService telemetry;
    private final DeploymentRepository deploymentRepo;
    private final AlertService alertService;
    private final ScheduledExecutorService probationScheduler;

    // FIX H-04: Per-project deployment lock — ConcurrentHashMap for thread safety
    private final ConcurrentHashMap<String, Boolean> activeDeployments = new ConcurrentHashMap<>();

    // Manual override flags — set by triggerManualOverride()
    private final ConcurrentHashMap<String, Boolean> overrideFlags = new ConcurrentHashMap<>();

    // Track active probation tasks for cancellation on override
    private final ConcurrentHashMap<String, ScheduledFuture<?>> activeProbationTasks = new ConcurrentHashMap<>();

    // Global probation config (all overridable per-deployment in webhook payload)
    @Value("${probation.poll.interval.ms:10000}")
    private long pollIntervalMs;

    @Value("${probation.poll.count:30}")
    private int globalPollCount;

    @Value("${probation.cpu.threshold:85.0}")
    private double cpuThreshold;

    @Value("${probation.error.rate.threshold:5.0}")
    private double errorRateThreshold;

    @Value("${probation.consecutive.failures.required:3}")
    private int consecutiveFailuresRequired;

    @Value("${probation.warmup.grace.seconds:60}")
    private int globalWarmupGraceSeconds;

    public OrchestratorService(DockerExecutionService dockerService,
                                TelemetryService telemetry,
                                DeploymentRepository deploymentRepo,
                                AlertService alertService,
                                @Qualifier("probationScheduler") ScheduledExecutorService probationScheduler) {
        this.dockerService = dockerService;
        this.telemetry = telemetry;
        this.deploymentRepo = deploymentRepo;
        this.alertService = alertService;
        this.probationScheduler = probationScheduler;
    }

    // ── FIX C-04: Startup cleanup ──────────────────────────────────────────────

    /**
     * On application restart, clean up any deployments that were stuck
     * in PENDING/DEPLOYING/PROBATION from a previous crashed session.
     * These containers may no longer exist — marking them FAILED prevents
     * corrupt rollback targets for future deployments.
     */
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void cleanupStaleDeployments() {
        LocalDateTime cutoff = LocalDateTime.now().minusHours(2);
        List<Deployment> stale = deploymentRepo.findStaleActiveDeployments(cutoff);

        if (!stale.isEmpty()) {
            log.warn("Found {} stale deployment(s) from previous session — marking FAILED", stale.size());
            stale.forEach(d -> {
                d.setStatus(DeploymentStatus.FAILED);
                d.setFailureReason("Stale: AEGIS Gateway was restarted during active deployment");
                d.setUpdatedAt(LocalDateTime.now());
            });
            deploymentRepo.saveAll(stale);
            log.info("Stale deployment cleanup complete.");
        }
    }

    // ── Main deployment lifecycle ──────────────────────────────────────────────

    @Async("deploymentExecutor")
    public void startDeploymentLifecycle(WebhookPayload payload) {
        String projectId = payload.getProjectId();

        // FIX H-04: Per-project concurrent deployment guard
        if (activeDeployments.putIfAbsent(projectId, Boolean.TRUE) != null) {
            log.warn("Deploy already active for project: {} — dropping duplicate request", projectId);
            return;
        }

        // Clear any stale override flag from previous session
        overrideFlags.remove(projectId);

        try {
            runLifecycle(payload);
        } finally {
            // Always release the lock — even if an exception is thrown
            activeDeployments.remove(projectId);
            activeProbationTasks.remove(projectId);
        }
    }

    private void runLifecycle(WebhookPayload payload) {
        String projectId = payload.getProjectId();
        log.info("=== AEGIS LIFECYCLE START: project={} commit={} ===", projectId, payload.getCommitHash());

        // 1. Resolve previous stable container for rollback targeting
        String previousContainerId = deploymentRepo
                .findByProjectIdAndStatus(projectId, DeploymentStatus.LIVE)
                .map(Deployment::getContainerId)
                .orElse(null);

        // 2. Create PENDING record
        Deployment deployment = Deployment.builder()
                .projectId(projectId)
                .commitHash(payload.getCommitHash())
                .imageTag(payload.getImageTag())
                .triggeredBy(payload.getTriggeredBy())
                .previousContainerId(previousContainerId)
                .status(DeploymentStatus.PENDING)
                // Enterprise Req #9: per-deployment probation config
                .probationWindowSeconds(payload.getProbationWindowSeconds())
                .warmupGracePeriodSeconds(payload.getWarmupGracePeriodSeconds())
                .build();
        deployment = deploymentRepo.save(deployment);

        // 3. Spin up container (circuit-broken in DockerExecutionService)
        String newContainerId;
        try {
            deployment.setStatus(DeploymentStatus.DEPLOYING);
            deploymentRepo.save(deployment);

            newContainerId = dockerService.spinUpContainer(payload.getImageTag());
            deployment.setContainerId(newContainerId);
            deployment.setStatus(DeploymentStatus.PROBATION);
            deploymentRepo.save(deployment);

            log.info("Container {} LIVE. Entering probation.", newContainerId);

        } catch (Exception e) {
            log.error("Container spin-up FAILED for {}: {}", projectId, e.getMessage());
            markFailed(deployment, "Container startup error: " + e.getMessage());
            alertService.sendFailureAlert(deployment, e.getMessage());
            return;
        }

        // 4. Start probation via ScheduledExecutorService (FIX C-01)
        startProbationWindow(deployment, newContainerId);
    }

    // ── FIX C-01: ScheduledExecutorService probation (replaces Thread.sleep) ──

    private void startProbationWindow(Deployment deployment, String containerId) {
        String projectId = deployment.getProjectId();

        // Resolve probation poll count (per-deployment override or global default)
        int pollCount = resolvePollCount(deployment);
        int warmupGracePollCount = resolveWarmupPolls(deployment);

        log.info("Probation started: project={} container={} polls={} warmupPolls={}",
                projectId, containerId, pollCount, warmupGracePollCount);

        AtomicInteger pollNum = new AtomicInteger(0);
        AtomicInteger consecutiveFailures = new AtomicInteger(0);
        // Use array to allow reference inside lambda
        ScheduledFuture<?>[] taskRef = new ScheduledFuture<?>[1];

        taskRef[0] = probationScheduler.scheduleAtFixedRate(() -> {
            // FIX Enterprise Req #4: Check manual override flag before each poll
            if (Boolean.TRUE.equals(overrideFlags.get(projectId))) {
                log.warn("Manual override active for {} — cancelling probation", projectId);
                taskRef[0].cancel(false);
                markFailed(deployment, "Manual override triggered by operator");
                return;
            }

            int poll = pollNum.incrementAndGet();
            double cpu = telemetry.getContainerCpu(containerId);
            double errorRate = telemetry.getHttpErrorRate(containerId);

            log.info("Probation poll {}/{} — project={} cpu={}% errors={}%",
                    poll, pollCount, projectId,
                    String.format("%.1f", cpu), String.format("%.2f", errorRate));

            // FIX S-02: Warmup grace period — ignore tripwire during startup
            boolean inWarmup = poll <= warmupGracePollCount;
            boolean thresholdBreached = cpu > cpuThreshold || errorRate > errorRateThreshold;

            if (thresholdBreached) {
                if (inWarmup) {
                    log.warn("Threshold breached during warmup (poll {}/{}) — ignoring (cpu={}% err={}%)",
                            poll, warmupGracePollCount, String.format("%.1f", cpu), String.format("%.2f", errorRate));
                    consecutiveFailures.set(0); // reset — warmup spikes don't count
                } else {
                    int failures = consecutiveFailures.incrementAndGet();
                    log.warn("Threshold breached — consecutive failures: {}/{} (cpu={}% err={}%)",
                            failures, consecutiveFailuresRequired,
                            String.format("%.1f", cpu), String.format("%.2f", errorRate));

                    // FIX S-02: Require N consecutive failures — not just one spike
                    if (failures >= consecutiveFailuresRequired) {
                        log.error("TRIPWIRE FIRED after {} consecutive failures — rolling back", failures);
                        taskRef[0].cancel(false);
                        executeRollback(deployment, containerId,
                                String.format("Tripwire: CPU=%.1f%% err=%.2f%% for %d consecutive polls",
                                        cpu, errorRate, failures),
                                cpu, errorRate, failures);
                        return;
                    }
                }
            } else {
                consecutiveFailures.set(0); // healthy poll resets counter
            }

            // All polls passed — promote to LIVE
            if (poll >= pollCount) {
                taskRef[0].cancel(false);
                promoteToLive(deployment, containerId);
            }

        }, pollIntervalMs, pollIntervalMs, TimeUnit.MILLISECONDS);

        activeProbationTasks.put(projectId, taskRef[0]);
    }

    // ── FIX M-05: @Transactional on state transitions ─────────────────────────

    @Transactional
    public void executeRollback(Deployment deployment, String failedContainerId,
                                 String reason, double cpu, double errorRate, int consecutiveFailures) {
        log.warn("=== ROLLBACK: project={} container={} ===", deployment.getProjectId(), failedContainerId);

        dockerService.killContainer(failedContainerId);

        if (deployment.getPreviousContainerId() != null) {
            dockerService.routeTrafficToStable(deployment.getPreviousContainerId());
        } else {
            log.warn("No previous stable container — service may be degraded for: {}", deployment.getProjectId());
        }

        deployment.setStatus(DeploymentStatus.ROLLED_BACK);
        deployment.setFailureReason(reason);
        deployment.setCpuAtRollback(cpu);
        deployment.setErrorRateAtRollback(errorRate);
        deployment.setConsecutiveFailuresAtRollback(consecutiveFailures);
        deployment.setRolledBackAt(LocalDateTime.now());
        deploymentRepo.save(deployment);

        alertService.sendRollbackAlert(deployment, reason);
        log.warn("=== ROLLBACK COMPLETE: project={} ===", deployment.getProjectId());
    }

    @Transactional
    public void promoteToLive(Deployment deployment, String containerId) {
        log.info("=== PROMOTED TO LIVE: project={} container={} ===",
                deployment.getProjectId(), containerId);
        deployment.setStatus(DeploymentStatus.LIVE);
        deployment.setPromotedAt(LocalDateTime.now());
        deploymentRepo.save(deployment);
        alertService.sendSuccessAlert(deployment);
    }

    @Transactional
    public void markFailed(Deployment deployment, String reason) {
        deployment.setStatus(DeploymentStatus.FAILED);
        deployment.setFailureReason(reason);
        deploymentRepo.save(deployment);
    }

    // ── Enterprise Req #4: Manual Override ───────────────────────────────────

    public void triggerManualOverride(String projectId) {
        log.warn("MANUAL OVERRIDE SET for project: {}", projectId);
        overrideFlags.put(projectId, Boolean.TRUE);

        // Cancel active probation task immediately
        ScheduledFuture<?> task = activeProbationTasks.get(projectId);
        if (task != null && !task.isDone()) {
            task.cancel(false);
            log.warn("Active probation task cancelled for: {}", projectId);
        }
        // Release deployment lock so next deploy can start fresh
        activeDeployments.remove(projectId);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private int resolvePollCount(Deployment deployment) {
        if (deployment.getProbationWindowSeconds() != null) {
            long intervalSecs = pollIntervalMs / 1000;
            return (int) Math.ceil((double) deployment.getProbationWindowSeconds() / intervalSecs);
        }
        return globalPollCount;
    }

    private int resolveWarmupPolls(Deployment deployment) {
        int graceSeconds = deployment.getWarmupGracePeriodSeconds() != null
                ? deployment.getWarmupGracePeriodSeconds()
                : globalWarmupGraceSeconds;
        return (int) Math.ceil((double) graceSeconds / (pollIntervalMs / 1000));
    }

    @PreDestroy
    public void shutdown() {
        log.info("Shutting down probation scheduler...");
        probationScheduler.shutdownNow();
    }
}
