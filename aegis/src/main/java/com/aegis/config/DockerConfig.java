package com.aegis.config;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.httpclient5.ApacheDockerHttpClient;
import com.github.dockerjava.transport.DockerHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.time.Duration;

/**
 * FIX C-03: Docker client configured explicitly with platform-aware host.
 * Production: use tcp://host:2376 with TLS certs for security.
 * Dev/local: unix socket is acceptable.
 *
 * Platform guide:
 *   Linux / Mac / RPi  → unix:///var/run/docker.sock
 *   Windows            → npipe:////./pipe/docker_engine
 *   Remote/Production  → tcp://host:2376 (TLS) — set DOCKER_HOST env var
 */
@Configuration
public class DockerConfig {

    private static final Logger log = LoggerFactory.getLogger(DockerConfig.class);

    @Value("${docker.host:unix:///var/run/docker.sock}")
    private String dockerHost;

    @Value("${docker.tls.verify:false}")
    private boolean tlsVerify;

    @Value("${docker.cert.path:}")
    private String certPath;

    @Bean
    public DockerClient dockerClient() {
        log.info("Connecting to Docker daemon at: {}", dockerHost);

        DefaultDockerClientConfig.Builder configBuilder =
            DefaultDockerClientConfig.createDefaultConfigBuilder()
                .withDockerHost(dockerHost)
                .withDockerTlsVerify(tlsVerify);

        if (tlsVerify && !certPath.isBlank()) {
            configBuilder.withDockerCertPath(certPath);
        }

        DockerClientConfig config = configBuilder.build();

        DockerHttpClient httpClient = new ApacheDockerHttpClient.Builder()
                .dockerHost(config.getDockerHost())
                .sslConfig(config.getSSLConfig())
                .maxConnections(20)
                .connectionTimeout(Duration.ofSeconds(10))
                .responseTimeout(Duration.ofSeconds(45))
                .build();

        DockerClient client = DockerClientImpl.getInstance(config, httpClient);

        try {
            client.pingCmd().exec();
            log.info("Docker daemon connection verified ✓ (TLS={})", tlsVerify);
        } catch (Exception e) {
            log.error("Cannot reach Docker daemon at {}. Error: {}", dockerHost, e.getMessage());
        }
        return client;
    }
}
