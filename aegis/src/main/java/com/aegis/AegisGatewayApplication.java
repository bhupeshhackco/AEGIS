package com.aegis;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * AEGIS Self-Healing Gateway — Main Application
 *
 * FIX R-02: @EnableAsync added (was missing in original doc — silent bug)
 * FIX: @EnableScheduling added for Sprint 3 ScheduledExecutorService polls
 */
@SpringBootApplication
@EnableAsync
@EnableScheduling
public class AegisGatewayApplication {
    public static void main(String[] args) {
        SpringApplication.run(AegisGatewayApplication.class, args);
    }
}
