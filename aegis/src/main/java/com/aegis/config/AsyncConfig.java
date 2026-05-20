package com.aegis.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

@Configuration
public class AsyncConfig {

    /** Deployment lifecycle executor — @Async("deploymentExecutor") */
    @Bean(name = "deploymentExecutor")
    public Executor deploymentExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(10);
        executor.setQueueCapacity(50);
        executor.setThreadNamePrefix("deploy-worker-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(60);
        executor.initialize();
        return executor;
    }

    /**
     * FIX C-01: ScheduledExecutorService for probation polling.
     * Replaces Thread.sleep() — threads are released between polls,
     * no thread starvation possible even with 10 concurrent deployments.
     */
    @Bean(name = "probationScheduler")
    public ScheduledExecutorService probationScheduler() {
        return Executors.newScheduledThreadPool(8,
            r -> {
                Thread t = new Thread(r, "probation-poller-" + System.nanoTime());
                t.setDaemon(true);
                return t;
            });
    }
}
