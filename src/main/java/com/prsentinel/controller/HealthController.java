package com.prsentinel.controller;

import com.prsentinel.dto.HealthResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Simple application-level health check.
 *
 * <p>Note: Spring Boot Actuator also exposes {@code /actuator/health}, which is meant for
 * infrastructure (load balancers, Kubernetes probes). This endpoint is part of our own
 * versioned API and confirms that the web layer is up.
 */
@RestController
@RequestMapping("/api/v1")
public class HealthController {

    private static final String STATUS_UP = "UP";

    private final String applicationName;

    /**
     * The display name is read from {@code application.yml} (property {@code pr-sentinel.display-name}).
     * Constructor injection keeps the field final and makes the class easy to test.
     */
    public HealthController(@Value("${pr-sentinel.display-name}") String applicationName) {
        this.applicationName = applicationName;
    }

    @GetMapping("/health")
    public HealthResponse health() {
        return new HealthResponse(applicationName, STATUS_UP);
    }
}
