package com.aegis.service;

import com.github.dockerjava.api.DockerClient;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * DockerExecutionService — container lifecycle management.
 *
 * FIX C-04: @CircuitBreaker wraps all Docker daemon calls.
 *           If Docker goes down, circuit opens → fallback fires → no cascading failure.
 *           Deployment is marked FAILED cleanly instead of hanging forever.
 *
 * Sprint 2: Replace stubs with real docker-java API calls.
 *           Full implementation guide in each method's TODO comments.
 */
@Service
public class DockerExecutionService {

    private static final Logger log = LoggerFactory.getLogger(DockerExecutionService.class);

    private final DockerClient dockerClient;

    @Value("${deployment.container.port:8080}")
    private int containerPort;

    @Value("${deployment.docker.network:aegis-net}")
    private String dockerNetwork;

    public DockerExecutionService(DockerClient dockerClient) {
        this.dockerClient = dockerClient;
    }

    // ── FIX C-04: Circuit breaker on spinUpContainer ───────────────────────

    @CircuitBreaker(name = "docker", fallbackMethod = "spinUpFallback")
    public String spinUpContainer(String imageTag) {
        log.info("[DOCKER] Spinning up container for image: {}", imageTag);

        // ── SPRINT 2 IMPLEMENTATION ──────────────────────────────────────────
        // Step 1: Pull image (if not cached)
        // dockerClient.pullImageCmd(imageTag)
        //     .exec(new PullImageResultCallback())
        //     .awaitCompletion(5, TimeUnit.MINUTES);
        //
        // Step 2: Create container
        // CreateContainerResponse container = dockerClient.createContainerCmd(imageTag)
        //     .withName(extractProjectName(imageTag) + "-new")   // for nginx routing
        //     .withExposedPorts(ExposedPort.tcp(containerPort))
        //     .withHostConfig(HostConfig.newHostConfig()
        //         .withNetworkMode(dockerNetwork)
        //         .withPortBindings(new Ports(
        //             ExposedPort.tcp(containerPort), Ports.Binding.empty())))
        //     .exec();
        //
        // Step 3: Start container
        // dockerClient.startContainerCmd(container.getId()).exec();
        //
        // Step 4: Return container ID
        // return container.getId();
        // ─────────────────────────────────────────────────────────────────────

        String stubId = "stub-" + imageTag.replaceAll("[^a-zA-Z0-9]", "-").substring(0, Math.min(imageTag.length(), 12));
        log.info("[DOCKER STUB] Container started: {}", stubId);
        return stubId;
    }

    /** FIX C-04: Circuit breaker fallback — Docker is unreachable */
    public String spinUpFallback(String imageTag, Exception e) {
        log.error("[DOCKER CIRCUIT OPEN] Cannot reach Docker daemon. imageTag={} error={}",
                imageTag, e.getMessage());
        throw new RuntimeException("Docker daemon unavailable: " + e.getMessage(), e);
    }

    // ── FIX C-04: Circuit breaker on killContainer ────────────────────────

    @CircuitBreaker(name = "docker", fallbackMethod = "killFallback")
    public void killContainer(String containerId) {
        log.warn("[DOCKER] Killing container: {}", containerId);

        // ── SPRINT 2 IMPLEMENTATION ──────────────────────────────────────────
        // dockerClient.stopContainerCmd(containerId).withTimeout(10).exec();
        // dockerClient.removeContainerCmd(containerId).withForce(true).exec();
        // ─────────────────────────────────────────────────────────────────────

        log.warn("[DOCKER STUB] Container killed: {}", containerId);
    }

    public void killFallback(String containerId, Exception e) {
        log.error("[DOCKER CIRCUIT OPEN] Cannot kill container {} — Docker unreachable: {}",
                containerId, e.getMessage());
        // Don't rethrow — rollback must proceed even if Docker kill fails
    }

    // ── FIX H-05: Traffic routing — container rename strategy ────────────

    @CircuitBreaker(name = "docker", fallbackMethod = "routeFallback")
    public void routeTrafficToStable(String previousContainerId) {
        log.info("[DOCKER] Routing traffic to stable container: {}", previousContainerId);

        // ── SPRINT 2 IMPLEMENTATION (container rename strategy) ──────────────
        // On rollback: rename new container from "-new" to "-failed-{timestamp}"
        //              rename previous stable back to "-stable"
        //              Nginx upstream uses container name — no config reload needed
        //
        // dockerClient.renameContainerCmd(previousContainerId)
        //     .withName(projectId + "-stable")
        //     .exec();
        // ─────────────────────────────────────────────────────────────────────

        log.info("[DOCKER STUB] Traffic routed to: {}", previousContainerId);
    }

    public void routeFallback(String containerId, Exception e) {
        log.error("[DOCKER CIRCUIT OPEN] Cannot route traffic — Docker unreachable. " +
                  "Manual intervention required for container: {}", containerId);
    }

    public boolean isContainerRunning(String containerId) {
        if (containerId == null || containerId.startsWith("stub")) return false;
        try {
            var info = dockerClient.inspectContainerCmd(containerId).exec();
            return Boolean.TRUE.equals(info.getState().getRunning());
        } catch (Exception e) {
            log.warn("[DOCKER] Cannot inspect container {}: {}", containerId, e.getMessage());
            return false;
        }
    }
}
