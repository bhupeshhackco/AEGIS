package com.aegis.controller;

import com.aegis.dto.WebhookPayload;
import com.aegis.model.Deployment;
import com.aegis.model.DeploymentStatus;
import com.aegis.repository.DeploymentRepository;
import com.aegis.security.HmacSignatureVerifier;
import com.aegis.service.OrchestratorService;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AEGIS Webhook Controller — fully hardened ingress.
 *
 * FIX R-01: LoggerFactory.LoggerFactory typo corrected
 * FIX H-01: HMAC-SHA256 verification via HmacSignatureVerifier
 * FIX H-02: Bucket4j rate limiting — 1 deploy/min per project
 * FIX M-01: @Valid @Pattern validation on all DTO fields
 * NEW:      Manual override endpoint (Enterprise Req #4)
 * NEW:      Deployment history endpoint (Enterprise Req #11)
 */
@RestController
@RequestMapping("/api/v1/webhook")
public class WebhookController {

    // FIX R-01: was LoggerFactory.LoggerFactory.getLogger() in original doc
    private static final Logger log = LoggerFactory.getLogger(WebhookController.class);

    private final OrchestratorService orchestrator;
    private final HmacSignatureVerifier hmacVerifier;
    private final DeploymentRepository deploymentRepo;

    // FIX H-02: Per-project rate limit buckets
    private final ConcurrentHashMap<String, Bucket> rateLimitBuckets = new ConcurrentHashMap<>();

    public WebhookController(OrchestratorService orchestrator,
                             HmacSignatureVerifier hmacVerifier,
                             DeploymentRepository deploymentRepo) {
        this.orchestrator = orchestrator;
        this.hmacVerifier = hmacVerifier;
        this.deploymentRepo = deploymentRepo;
    }

    // ── Deploy ────────────────────────────────────────────────────────────────

    @PostMapping("/deploy")
    public ResponseEntity<?> triggerDeployment(
            @Valid @RequestBody WebhookPayload payload,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String hmacSignature,
            @RequestHeader(value = "X-API-KEY", required = false) String apiKey,
            @RequestBody(required = false) byte[] rawBody) {

        // FIX H-01: HMAC-SHA256 verification (falls back to API key)
        byte[] body = rawBody != null ? rawBody : new byte[0];
        if (!hmacVerifier.verify(body, hmacSignature, apiKey)) {
            log.warn("Rejected unauthenticated deploy request for project: {}", payload.getProjectId());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Authentication failed"));
        }

        // FIX H-02: Rate limiting — 1 deployment per minute per project
        Bucket bucket = rateLimitBuckets.computeIfAbsent(
            payload.getProjectId(),
            k -> Bucket.builder()
                    .addLimit(Bandwidth.simple(1, Duration.ofMinutes(1)))
                    .build()
        );
        if (!bucket.tryConsume(1)) {
            log.warn("Rate limit exceeded for project: {}", payload.getProjectId());
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("error", "Rate limit: 1 deployment per minute per project"));
        }

        log.info("Deploy trigger accepted: project={} commit={} image={}",
                payload.getProjectId(), payload.getCommitHash(), payload.getImageTag());

        orchestrator.startDeploymentLifecycle(payload);

        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of(
                "message", "Deployment queued. Probation window started.",
                "project", payload.getProjectId(),
                "commit",  payload.getCommitHash(),
                "probationWindowSeconds", payload.getProbationWindowSeconds() != null
                        ? payload.getProbationWindowSeconds() : "global-default"
        ));
    }

    // ── Manual Override (Enterprise Req #4) ──────────────────────────────────

    /**
     * POST /api/v1/webhook/override/{projectId}
     *
     * Immediately stops all AEGIS automation for a project.
     * Sets any PROBATION deployment to FAILED and fires alert.
     * Engineers use this when they want manual control.
     *
     * Enterprise Req #4: Non-negotiable — must exist before enterprise contracts.
     */
    @PostMapping("/override/{projectId}")
    public ResponseEntity<?> manualOverride(
            @PathVariable String projectId,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String hmacSignature,
            @RequestHeader(value = "X-API-KEY", required = false) String apiKey) {

        if (!hmacVerifier.verify(new byte[0], hmacSignature, apiKey)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Authentication failed"));
        }

        log.warn("MANUAL OVERRIDE triggered for project: {}", projectId);
        orchestrator.triggerManualOverride(projectId);

        return ResponseEntity.ok(Map.of(
                "message", "Manual override activated. All AEGIS automation stopped for: " + projectId,
                "project", projectId,
                "timestamp", LocalDateTime.now().toString()
        ));
    }

    // ── History + Audit (Enterprise Req #11) ─────────────────────────────────

    @GetMapping("/history/{projectId}")
    public ResponseEntity<?> deploymentHistory(
            @PathVariable String projectId,
            @RequestHeader(value = "X-API-KEY", required = false) String apiKey,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String hmacSig) {

        if (!hmacVerifier.verify(new byte[0], hmacSig, apiKey)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Authentication failed"));
        }

        List<Deployment> history = deploymentRepo
                .findByProjectIdOrderByCreatedAtDesc(projectId);
        return ResponseEntity.ok(Map.of("project", projectId, "deployments", history));
    }

    // ── Health (public) ───────────────────────────────────────────────────────

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> health() {
        return ResponseEntity.ok(Map.of("status", "AEGIS Gateway is operational"));
    }
}
