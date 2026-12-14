package com.prsentinel.client;

import com.prsentinel.client.gitlab.GitLabClient;
import com.prsentinel.client.gitlab.MockGitLabClient;
import com.prsentinel.client.jira.JiraClient;
import com.prsentinel.client.jira.MockJiraClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies which GitLabClient / JiraClient implementation is active for a given configuration (A2).
 *
 * <p>{@link ApplicationContextRunner} starts a tiny Spring context containing only the two mock classes, so the
 * {@code @ConditionalOnProperty} rules are tested in isolation. Environment variables and system properties are
 * removed from that context, so a developer's local {@code PR_SENTINEL_*} settings cannot influence the result.
 */
class ClientSelectionTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> {
                var sources = context.getEnvironment().getPropertySources();
                sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
            })
            .withUserConfiguration(MockGitLabClient.class, MockJiraClient.class);

    @Test
    void mocksAreUsedWhenNothingIsConfigured() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(GitLabClient.class).getBean(GitLabClient.class).isInstanceOf(MockGitLabClient.class);
            assertThat(context).hasSingleBean(JiraClient.class).getBean(JiraClient.class).isInstanceOf(MockJiraClient.class);
        });
    }

    @Test
    void mocksAreUsedWhenExplicitlySelected() {
        runner.withPropertyValues("pr-sentinel.gitlab.client=mock", "pr-sentinel.jira.client=mock")
                .run(context -> {
                    assertThat(context).hasSingleBean(GitLabClient.class);
                    assertThat(context).hasSingleBean(JiraClient.class);
                });
    }

    @Test
    void mocksStepAsideWhenAnotherImplementationIsSelected() {
        // "rest" stands for a future real implementation; then only that bean may exist (no duplicate beans).
        runner.withPropertyValues("pr-sentinel.gitlab.client=rest", "pr-sentinel.jira.client=rest")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(GitLabClient.class);
                    assertThat(context).doesNotHaveBean(JiraClient.class);
                });
    }

    @Test
    void eachClientIsSelectedIndependently() {
        runner.withPropertyValues("pr-sentinel.gitlab.client=rest", "pr-sentinel.jira.client=mock")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(GitLabClient.class);
                    assertThat(context).hasSingleBean(JiraClient.class);
                });
    }
}
