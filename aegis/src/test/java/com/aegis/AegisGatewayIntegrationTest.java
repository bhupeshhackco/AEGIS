package com.aegis;

import com.aegis.model.DeploymentStatus;
import com.aegis.repository.DeploymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AegisGatewayIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private DeploymentRepository deploymentRepo;

    @BeforeEach
    void cleanDb() { deploymentRepo.deleteAll(); }

    // ── Health ────────────────────────────────────────────────────────────────

    @Test
    void healthEndpointReturns200() throws Exception {
        mockMvc.perform(get("/api/v1/webhook/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AEGIS Gateway is operational"));
    }

    // ── Authentication ────────────────────────────────────────────────────────

    @Test
    void deployRejectsRequestWithNoCredentials() throws Exception {
        mockMvc.perform(post("/api/v1/webhook/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validPayload()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void deployRejectsWrongApiKey() throws Exception {
        mockMvc.perform(post("/api/v1/webhook/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-KEY", "wrong-key")
                        .content(validPayload()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void deployAcceptsValidApiKey() throws Exception {
        mockMvc.perform(post("/api/v1/webhook/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-KEY", "test-key")
                        .content(validPayload()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.project").value("payment-service"));
    }

    // ── FIX M-01: Input Validation ────────────────────────────────────────────

    @Test
    void deployRejectsInvalidProjectId() throws Exception {
        String badPayload = """
            {"projectId":"INVALID PROJECT!","commitHash":"abc123f","imageTag":"svc:abc123f"}
            """;
        mockMvc.perform(post("/api/v1/webhook/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-KEY", "test-key")
                        .content(badPayload))
                .andExpect(status().isBadRequest());
    }

    @Test
    void deployRejectsInvalidImageTag() throws Exception {
        String badPayload = """
            {"projectId":"payment-service","commitHash":"abc123f","imageTag":"no-tag-here"}
            """;
        mockMvc.perform(post("/api/v1/webhook/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-KEY", "test-key")
                        .content(badPayload))
                .andExpect(status().isBadRequest());
    }

    @Test
    void deployRejectsInvalidCommitHash() throws Exception {
        String badPayload = """
            {"projectId":"payment-service","commitHash":"INVALID!","imageTag":"svc:abc123f"}
            """;
        mockMvc.perform(post("/api/v1/webhook/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-KEY", "test-key")
                        .content(badPayload))
                .andExpect(status().isBadRequest());
    }

    // ── FIX H-02: Rate Limiting ───────────────────────────────────────────────

    @Test
    void deployRateLimitsSecondRequestForSameProject() throws Exception {
        // First request — should pass
        mockMvc.perform(post("/api/v1/webhook/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-KEY", "test-key")
                        .content(validPayload()))
                .andExpect(status().isAccepted());

        // Second request immediately — should be rate limited
        mockMvc.perform(post("/api/v1/webhook/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-KEY", "test-key")
                        .content(validPayload()))
                .andExpect(status().isTooManyRequests());
    }

    // ── Enterprise Req #4: Manual Override ───────────────────────────────────

    @Test
    void overrideEndpointExists() throws Exception {
        mockMvc.perform(post("/api/v1/webhook/override/payment-service")
                        .header("X-API-KEY", "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.project").value("payment-service"));
    }

    // ── Enterprise Req #11: Deployment History ────────────────────────────────

    @Test
    void historyEndpointReturnsEmptyForNewProject() throws Exception {
        mockMvc.perform(get("/api/v1/webhook/history/payment-service")
                        .header("X-API-KEY", "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.project").value("payment-service"))
                .andExpect(jsonPath("$.deployments").isArray());
    }

    // ── Per-deployment probation override (Enterprise Req #9) ─────────────────

    @Test
    void deployAcceptsCustomProbationWindow() throws Exception {
        String payload = """
            {
              "projectId": "payment-service",
              "commitHash": "abc123f",
              "imageTag": "payment-service:abc123f",
              "probationWindowSeconds": 120,
              "warmupGracePeriodSeconds": 30
            }
            """;
        mockMvc.perform(post("/api/v1/webhook/deploy")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-API-KEY", "test-key")
                        .content(payload))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.probationWindowSeconds").value(120));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private String validPayload() {
        return """
            {
              "projectId": "payment-service",
              "commitHash": "abc123f",
              "imageTag": "payment-service:abc123f",
              "triggeredBy": "test-suite"
            }
            """;
    }
}
