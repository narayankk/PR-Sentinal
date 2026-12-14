package com.prsentinel.exception;

/** Thrown when a webhook has an event type or action PR Sentinel does not handle. Mapped to HTTP 422. */
public class UnsupportedWebhookEventException extends RuntimeException {

    public UnsupportedWebhookEventException(String message) {
        super(message);
    }
}
