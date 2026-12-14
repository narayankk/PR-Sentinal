package com.prsentinel.dto;

/**
 * JSON body returned by {@code GET /api/v1/health}.
 *
 * <p>A Java record is an immutable data carrier; Jackson serialises its
 * components as JSON fields: {@code {"application": "...", "status": "..."}}.
 *
 * @param application human-readable application name
 * @param status      "UP" when the application is able to serve requests
 */
public record HealthResponse(String application, String status) {
}
