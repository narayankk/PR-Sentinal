package com.prsentinel.exception;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prsentinel.dto.webhook.GitLabMergeRequestWebhook;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Regression tests for B2: validation errors must use the JSON names the client sent. */
class JsonPropertyPathsTest {

    private final JsonPropertyPaths paths = new JsonPropertyPaths(new ObjectMapper());

    @Test
    void translatesNestedPathOfTheWebhookPayload() {
        assertThat(paths.toJsonPath(GitLabMergeRequestWebhook.class, "objectAttributes.sourceBranch"))
                .isEqualTo("object_attributes.source_branch");
        assertThat(paths.toJsonPath(GitLabMergeRequestWebhook.class, "objectAttributes"))
                .isEqualTo("object_attributes");
        assertThat(paths.toJsonPath(GitLabMergeRequestWebhook.class, "objectKind"))
                .isEqualTo("object_kind");
    }

    @Test
    void keepsNamesThatAreTheSameInJavaAndJson() {
        assertThat(paths.toJsonPath(GitLabMergeRequestWebhook.class, "project.id")).isEqualTo("project.id");
        assertThat(paths.toJsonPath(GitLabMergeRequestWebhook.class, "objectAttributes.iid"))
                .isEqualTo("object_attributes.iid");
    }

    @Test
    void translatesIndexedListElements() {
        assertThat(paths.toJsonPath(Order.class, "orderLines[2].productCode")).isEqualTo("order_lines[2].product_code");
    }

    @Test
    void fallsBackToJavaNamesForUnknownSegments() {
        assertThat(paths.toJsonPath(GitLabMergeRequestWebhook.class, "unknown.child")).isEqualTo("unknown.child");
        assertThat(paths.toJsonPath(null, "objectAttributes.sourceBranch")).isEqualTo("objectAttributes.sourceBranch");
    }

    record Order(@JsonProperty("order_lines") List<OrderLine> orderLines) {
    }

    record OrderLine(@JsonProperty("product_code") String productCode) {
    }
}
