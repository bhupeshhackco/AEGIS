package com.aegis.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * TelemetryService — metrics collection from running containers.
 *
 * FIX H-03: @Profile("stub") — stubs ONLY activate in stub/test profiles.
 *           In prod profile, Spring will require the real implementation.
 *           This prevents the dangerous situation where stubs silently
 *           make ALL deployments pass probation in production.
 *
 * Sprint 3: Replace with real Docker Stats API + Actuator metrics.
 *
 * IMPORTANT: This class is active ONLY when Spring profile includes "stub".
 * For production, create TelemetryServiceImpl with @Profile("!stub").
 */
@Service
@Profile("stub")
public class TelemetryService {

    private static final Logger log = LoggerFactory.getLogger(TelemetryService.class);
    private final WebClient webClient;

    // FIX M-04: WebClient replaces deprecated RestTemplate
    public TelemetryService() {
        this.webClient = WebClient.builder().build();
    }

    /**
     * Returns CPU usage % for the given container.
     *
     * STUB: returns realistic 15–35% so probation passes during development.
     *
     * SPRINT 3 IMPLEMENTATION:
     * dockerClient.statsCmd(containerId).exec(new ResultCallback.Adapter<Statistics>() {
     *   public void onNext(Statistics stats) {
     *     long cpuDelta = stats.getCpuStats().getCpuUsage().getTotalUsage()
     *                   - stats.getPreCpuStats().getCpuUsage().getTotalUsage();
     *     long sysDelta = stats.getCpuStats().getSystemCpuUsage()
     *                   - stats.getPreCpuStats().getSystemCpuUsage();
     *     double cpuPercent = (cpuDelta * 1.0 / sysDelta)
     *                       * stats.getCpuStats().getOnlineCpus() * 100.0;
     *   }
     * });
     */
    public double getContainerCpu(String containerId) {
        double stub = 15.0 + (Math.random() * 20.0);
        log.debug("[TELEMETRY STUB] CPU for {}: {}%", containerId, String.format("%.1f", stub));
        return stub;
    }

    /**
     * Returns HTTP 5xx error rate % from Spring Actuator metrics.
     *
     * STUB: returns realistic 0–2% so probation passes.
     *
     * SPRINT 3 IMPLEMENTATION:
     * GET http://{containerHost}:{port}/actuator/metrics/http.server.requests?tag=status:5xx
     * errorRate = (5xx_count / total_count) * 100
     */
    public double getHttpErrorRate(String containerId) {
        double stub = Math.random() * 2.0;
        log.debug("[TELEMETRY STUB] Error rate for {}: {}%", containerId, String.format("%.2f", stub));
        return stub;
    }

    /**
     * Checks Spring Actuator /health endpoint of a deployed container.
     * FIX M-04: Uses WebClient (non-blocking) instead of RestTemplate.
     */
    public boolean isActuatorHealthy(String containerHost, int port) {
        try {
            var response = webClient.get()
                    .uri("http://" + containerHost + ":" + port + "/actuator/health")
                    .retrieve()
                    .bodyToMono(java.util.Map.class)
                    .block(java.time.Duration.ofSeconds(5));
            return response != null && "UP".equals(response.get("status"));
        } catch (Exception e) {
            log.warn("[TELEMETRY] Actuator check failed for {}:{} — {}", containerHost, port, e.getMessage());
            return false;
        }
    }
}
