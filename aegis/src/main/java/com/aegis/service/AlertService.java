package com.aegis.service;

import com.aegis.model.Deployment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.Map;

/**
 * AlertService — multi-channel failure notifications.
 *
 * FIX M-04: WebClient (non-blocking) replaces deprecated RestTemplate.
 *           Slack alert is now fully async — doesn't block the deploy thread.
 *
 * Channels:
 *   1. Slack Incoming Webhook (primary — Sprint 1 complete)
 *   2. PagerDuty Events API (Enterprise Req #7 — Sprint 4 TODO)
 *   3. Email via JavaMailSender (Sprint 4 TODO)
 */
@Service
public class AlertService {

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);

    // FIX M-04: Non-blocking WebClient
    private final WebClient webClient = WebClient.builder().build();

    @Value("${alert.slack.webhook-url:}")
    private String slackWebhookUrl;

    @Value("${alert.pagerduty.routing-key:}")
    private String pagerdutyRoutingKey;

    @Value("${alert.enabled:true}")
    private boolean alertsEnabled;

    // ── Rollback Alert ────────────────────────────────────────────────────────

    public void sendRollbackAlert(Deployment d, String reason) {
        if (!alertsEnabled) return;

        String msg = String.format(
            ":rotating_light: *AUTO-ROLLBACK — AEGIS*\n" +
            "• *Project:* `%s`\n• *Commit:* `%s`\n• *Image:* `%s`\n" +
            "• *Reason:* %s\n• *CPU at rollback:* %.1f%%\n" +
            "• *Error rate:* %.2f%%\n• *Consecutive failures:* %d\n" +
            "• *Reverted to:* `%s`",
            d.getProjectId(), d.getCommitHash(), d.getImageTag(), reason,
            d.getCpuAtRollback() != null ? d.getCpuAtRollback() : 0.0,
            d.getErrorRateAtRollback() != null ? d.getErrorRateAtRollback() : 0.0,
            d.getConsecutiveFailuresAtRollback() != null ? d.getConsecutiveFailuresAtRollback() : 0,
            d.getPreviousContainerId() != null ? d.getPreviousContainerId() : "none"
        );

        sendSlack(msg);
        sendPagerDuty(d, reason, "trigger");
        log.warn("[ALERT] Rollback alert sent for: {}", d.getProjectId());
    }

    // ── Failure Alert ─────────────────────────────────────────────────────────

    public void sendFailureAlert(Deployment d, String reason) {
        if (!alertsEnabled) return;

        String msg = String.format(
            ":x: *DEPLOYMENT FAILED — AEGIS*\n" +
            "• *Project:* `%s`\n• *Commit:* `%s`\n• *Reason:* %s",
            d.getProjectId(), d.getCommitHash(), reason
        );

        sendSlack(msg);
        sendPagerDuty(d, reason, "trigger");
    }

    // ── Success Alert ─────────────────────────────────────────────────────────

    public void sendSuccessAlert(Deployment d) {
        if (!alertsEnabled) return;

        String msg = String.format(
            ":white_check_mark: *DEPLOYMENT LIVE — AEGIS*\n" +
            "• *Project:* `%s`\n• *Commit:* `%s`\n• *Image:* `%s`\n" +
            "Passed full probation window.",
            d.getProjectId(), d.getCommitHash(), d.getImageTag()
        );

        sendSlack(msg);
    }

    // ── FIX M-04: Non-blocking Slack via WebClient ────────────────────────────

    private void sendSlack(String text) {
        if (slackWebhookUrl == null || slackWebhookUrl.isBlank()) {
            log.info("[ALERT] No Slack URL configured. Message:\n{}", text);
            return;
        }
        webClient.post()
                .uri(slackWebhookUrl)
                .bodyValue(Map.of("text", text))
                .retrieve()
                .bodyToMono(String.class)
                .doOnError(e -> log.error("[ALERT] Slack send failed: {}", e.getMessage()))
                .subscribe(); // Non-blocking — fire and forget
    }

    // ── Enterprise Req #7: PagerDuty (Sprint 4 stub) ─────────────────────────

    private void sendPagerDuty(Deployment d, String reason, String eventAction) {
        if (pagerdutyRoutingKey == null || pagerdutyRoutingKey.isBlank()) return;

        // ── SPRINT 4 IMPLEMENTATION ──────────────────────────────────────────
        // POST https://events.pagerduty.com/v2/enqueue
        // {
        //   "routing_key": pagerdutyRoutingKey,
        //   "event_action": eventAction,  // "trigger" or "resolve"
        //   "payload": {
        //     "summary": "AEGIS rollback: " + d.getProjectId(),
        //     "severity": "critical",
        //     "source": "aegis-gateway",
        //     "custom_details": { "commit": d.getCommitHash(), "reason": reason }
        //   }
        // }
        // ─────────────────────────────────────────────────────────────────────
        log.info("[ALERT STUB] PagerDuty alert would fire for: {}", d.getProjectId());
    }
}
