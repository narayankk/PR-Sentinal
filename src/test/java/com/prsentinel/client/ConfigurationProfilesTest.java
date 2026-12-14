package com.prsentinel.client;

import com.prsentinel.client.gitlab.GitLabClient;
import com.prsentinel.client.gitlab.GitLabRestClient;
import com.prsentinel.client.gitlab.MockGitLabClient;
import com.prsentinel.client.source.CodeSourceProvider;
import com.prsentinel.client.source.GitLabCodeSourceProvider;
import com.prsentinel.client.source.MockCodeSourceProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.web.client.RestClientAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.core.env.StandardEnvironment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The property files as Spring Boot loads them: the real {@code application.yml} and, for the "local" profile, a copy
 * of the real {@code config/application-local.example.yml}. Environment variables and system properties are removed,
 * and only these two locations are read, so the developer's machine (including a private
 * {@code config/application-local.yml}) cannot influence the result. No network access: no bean calls GitLab or
 * Ollama during startup.
 */
class ConfigurationProfilesTest {

    private static final Path LOCAL_EXAMPLE = Path.of("config", "application-local.example.yml");

    @TempDir
    Path localConfigDir;

    @Test
    void theDefaultConfigurationUsesTheMocksAndTheDocumentedDefaults() {
        try (ConfigurableApplicationContext context = start(false)) {
            assertThat(context.getBean(GitLabClient.class)).isInstanceOf(MockGitLabClient.class);
            assertThat(context.getBean(CodeSourceProvider.class)).isInstanceOf(MockCodeSourceProvider.class);

            Environment env = context.getEnvironment();
            assertThat(Map.ofEntries(
                    property(env, "server.port"),
                    property(env, "pr-sentinel.display-name"),
                    property(env, "pr-sentinel.gitlab.client"),
                    property(env, "pr-sentinel.gitlab.base-url"),
                    property(env, "pr-sentinel.gitlab.token"),
                    property(env, "pr-sentinel.gitlab.timeout-seconds"),
                    property(env, "pr-sentinel.gitlab.max-source-files"),
                    property(env, "pr-sentinel.jira.client"),
                    property(env, "pr-sentinel.jira.project-keys"),
                    property(env, "pr-sentinel.code-source.provider"),
                    property(env, "pr-sentinel.review.provider"),
                    property(env, "pr-sentinel.review.max-source-chars"),
                    property(env, "pr-sentinel.review.max-diff-chars"),
                    property(env, "pr-sentinel.review.ollama.base-url"),
                    property(env, "pr-sentinel.review.ollama.model"),
                    property(env, "pr-sentinel.review.ollama.timeout-seconds"),
                    property(env, "pr-sentinel.review.ollama.context-window")))
                    .isEqualTo(Map.ofEntries(
                            Map.entry("server.port", "8080"),
                            Map.entry("pr-sentinel.display-name", "PR Sentinel"),
                            Map.entry("pr-sentinel.gitlab.client", "mock"),
                            Map.entry("pr-sentinel.gitlab.base-url", ""),
                            Map.entry("pr-sentinel.gitlab.token", ""),
                            Map.entry("pr-sentinel.gitlab.timeout-seconds", "30"),
                            Map.entry("pr-sentinel.gitlab.max-source-files", "500"),
                            Map.entry("pr-sentinel.jira.client", "mock"),
                            Map.entry("pr-sentinel.jira.project-keys", ""),
                            Map.entry("pr-sentinel.code-source.provider", "mock"),
                            Map.entry("pr-sentinel.review.provider", "ollama"),
                            Map.entry("pr-sentinel.review.max-source-chars", "40000"),
                            Map.entry("pr-sentinel.review.max-diff-chars", "30000"),
                            Map.entry("pr-sentinel.review.ollama.base-url", "http://localhost:11434"),
                            Map.entry("pr-sentinel.review.ollama.model", "qwen2.5-coder:7b"),
                            Map.entry("pr-sentinel.review.ollama.timeout-seconds", "600"),
                            Map.entry("pr-sentinel.review.ollama.context-window", "16384")));
        }
    }

    @Test
    void theLocalProfileOverridesOnlyWhatItSetsAndSelectsTheRealGitLabProviders() throws IOException {
        Files.copy(LOCAL_EXAMPLE, localConfigDir.resolve("application-local.yml"));

        try (ConfigurableApplicationContext context = start(true)) {
            assertThat(context.getBean(GitLabClient.class)).isInstanceOf(GitLabRestClient.class);
            assertThat(context.getBean(CodeSourceProvider.class)).isInstanceOf(GitLabCodeSourceProvider.class);

            Environment env = context.getEnvironment();
            assertThat(env.getProperty("pr-sentinel.gitlab.base-url")).isEqualTo("https://gitlab.com");
            assertThat(env.getProperty("pr-sentinel.gitlab.token")).isEmpty(); // the template holds no token
            // not set by the local file: still the defaults from application.yml
            assertThat(env.getProperty("pr-sentinel.gitlab.timeout-seconds")).isEqualTo("30");
            assertThat(env.getProperty("pr-sentinel.gitlab.max-source-files")).isEqualTo("500");
            assertThat(env.getProperty("pr-sentinel.jira.client")).isEqualTo("mock");
            assertThat(env.getProperty("pr-sentinel.review.provider")).isEqualTo("ollama");
        }
    }

    @Test
    void theLocalFileIsIgnoredWithoutTheLocalProfile() throws IOException {
        Files.copy(LOCAL_EXAMPLE, localConfigDir.resolve("application-local.yml"));

        try (ConfigurableApplicationContext context = start(false)) {
            assertThat(context.getBean(GitLabClient.class)).isInstanceOf(MockGitLabClient.class);
        }
    }

    @Test
    void realGitLabStillRequiresABaseUrl() {
        assertThatThrownBy(() -> start(false, "--pr-sentinel.gitlab.client=rest"))
                .rootCause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pr-sentinel.gitlab.base-url");
    }

    @Test
    void anUnknownProviderValueStillPreventsStartup() {
        assertThatThrownBy(() -> start(false, "--pr-sentinel.gitlab.client=unknown"))
                .hasMessageContaining(GitLabClient.class.getName());
        assertThatThrownBy(() -> start(false, "--pr-sentinel.code-source.provider=unknown"))
                .hasMessageContaining(CodeSourceProvider.class.getName());
    }

    // ------------------------------------------------------------------ helpers

    /** The provider beans and their selection rules, plus a bean that needs one of each (like the real services). */
    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration(RestClientAutoConfiguration.class)
    @Import({MockGitLabClient.class, GitLabRestClient.class, MockCodeSourceProvider.class, GitLabCodeSourceProvider.class})
    static class ProviderSelection {

        @Bean
        String providersInUse(GitLabClient gitLabClient, CodeSourceProvider codeSourceProvider) {
            return gitLabClient.getClass().getSimpleName() + " + " + codeSourceProvider.getClass().getSimpleName();
        }
    }

    private ConfigurableApplicationContext start(boolean localProfile, String... arguments) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);

        String locations = "--spring.config.location=classpath:/application.yml,optional:"
                + localConfigDir.toAbsolutePath().toUri();
        String[] args = new String[arguments.length + 1];
        args[0] = locations;
        System.arraycopy(arguments, 0, args, 1, arguments.length);

        SpringApplicationBuilder builder = new SpringApplicationBuilder(ProviderSelection.class)
                .environment(environment)
                .web(WebApplicationType.NONE)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false);
        if (localProfile) {
            builder.profiles("local");
        }
        return builder.run(args);
    }

    private static Map.Entry<String, String> property(Environment env, String name) {
        return Map.entry(name, String.valueOf(env.getProperty(name)));
    }
}
