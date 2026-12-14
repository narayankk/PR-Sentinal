package com.prsentinel.dto.webhook;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * Simplified GitLab "Merge Request Hook" payload: only the fields PR Sentinel needs.
 *
 * <p>Field names follow GitLab's real webhook JSON ({@code object_kind}, {@code object_attributes}, ...)
 * so that a real GitLab webhook can be sent to this endpoint later without changes.
 * Unknown JSON fields are ignored (Spring Boot's default Jackson setting).
 *
 * <p>This DTO describes the <em>incoming webhook</em> only. Data fetched from the GitLab API
 * lives in {@code dto.pullrequest} and is deliberately a separate type.
 */
public record GitLabMergeRequestWebhook(

        /** Event type. GitLab sends "merge_request" for merge request events. */
        @JsonProperty("object_kind")
        @NotBlank
        String objectKind,

        @NotNull
        @Valid
        Project project,

        @JsonProperty("object_attributes")
        @NotNull
        @Valid
        MergeRequestAttributes objectAttributes) {

    public record Project(
            @NotNull @Positive Long id,
            @NotBlank String name) {
    }

    public record MergeRequestAttributes(
            /** Global merge request id (optional). */
            @Positive Long id,

            /** Project-scoped merge request number, e.g. !42. Used to fetch the MR. */
            @NotNull @Positive Long iid,

            @NotBlank String title,

            String description,

            @JsonProperty("source_branch") @NotBlank String sourceBranch,

            @JsonProperty("target_branch") @NotBlank String targetBranch,

            /** GitLab action, e.g. "open", "update", "close", "merge". */
            @NotBlank String action) {
    }
}
