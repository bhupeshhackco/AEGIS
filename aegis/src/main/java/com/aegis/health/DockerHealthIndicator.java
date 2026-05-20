package com.aegis.health;

import com.github.dockerjava.api.DockerClient;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * FIX M-02: Custom Docker Health Indicator.
 *
 * Without this, /actuator/health returns UP even when the Docker daemon
 * is completely unreachable — giving false confidence to monitoring tools.
 *
 * With this: /actuator/health returns DOWN when Docker is unreachable,
 * allowing load balancers and monitoring to detect the true gateway state.
 */
@Component("dockerDaemon")
public class DockerHealthIndicator implements HealthIndicator {

    private final DockerClient dockerClient;

    public DockerHealthIndicator(DockerClient dockerClient) {
        this.dockerClient = dockerClient;
    }

    @Override
    public Health health() {
        try {
            dockerClient.pingCmd().exec();
            var info = dockerClient.infoCmd().exec();
            return Health.up()
                    .withDetail("containers_running", info.getContainersRunning())
                    .withDetail("containers_total", info.getContainers())
                    .withDetail("docker_version", info.getServerVersion())
                    .build();
        } catch (Exception e) {
            return Health.down()
                    .withDetail("error", "Cannot reach Docker daemon: " + e.getMessage())
                    .withDetail("action_required", "Ensure Docker Desktop is running and socket is accessible")
                    .build();
        }
    }
}
