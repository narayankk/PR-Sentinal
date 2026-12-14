package com.prsentinel.controller;

import com.prsentinel.dto.review.PullRequestReviewRequest;
import com.prsentinel.dto.webhook.GitLabMergeRequestWebhook;
import com.prsentinel.service.PullRequestIngestionService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receives webhooks from source-control systems.
 *
 * <p>The controller only handles HTTP concerns: JSON binding and validation ({@code @Valid}).
 * All workflow logic lives in {@link PullRequestIngestionService}. Errors are converted to
 * JSON by {@link com.prsentinel.exception.GlobalExceptionHandler}.
 *
 * <p>Security note: there is no authentication yet. A real GitLab integration must verify
 * the {@code X-Gitlab-Token} header before this endpoint is exposed.
 */
@RestController
@RequestMapping("/api/v1/webhooks")
public class WebhookController {

    private final PullRequestIngestionService ingestionService;

    public WebhookController(PullRequestIngestionService ingestionService) {
        this.ingestionService = ingestionService;
    }

    @PostMapping("/gitlab")
    public PullRequestReviewRequest receiveGitLabWebhook(@Valid @RequestBody GitLabMergeRequestWebhook webhook) {
        return ingestionService.ingest(webhook);
    }
}
