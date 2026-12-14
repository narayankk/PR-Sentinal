package com.prsentinel.client.gitlab;

import com.prsentinel.dto.pullrequest.FileChange;
import com.prsentinel.dto.pullrequest.FileChangeType;
import com.prsentinel.dto.pullrequest.MergeRequest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.web.client.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** The real GitLab client against mocked HTTP responses (no GitLab instance needed). */
class GitLabRestClientTest {

    private static final String TOKEN = "test-token-not-real";
    private static final String API = "http://gitlab.test/api/v4/projects/7/merge_requests/3";
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    private static final String MERGE_REQUEST_JSON = """
            {"id": 9003, "iid": 3, "project_id": 7, "title": "DEMO-1 Add export", "description": "Adds the export",
             "source_branch": "feature/DEMO-1-export", "target_branch": "main", "state": "opened",
             "author": {"id": 5, "username": "demo-user-a"}, "sha": "%s",
             "diff_refs": {"base_sha": "aaa", "head_sha": "%s", "start_sha": "aaa"}}
            """.formatted(SHA, SHA);

    private RestClient.Builder builder = GitLabApi.configure(RestClient.builder(), "http://gitlab.test/", TOKEN, 5);
    private MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private GitLabRestClient client = new GitLabRestClient(new GitLabApi(builder.build(), "http://gitlab.test/"));

    @Test
    void readsTheMergeRequestAndAllPagesOfItsDiffsWithTheToken() {
        server.expect(requestTo(API)).andExpect(method(HttpMethod.GET)).andExpect(header("PRIVATE-TOKEN", TOKEN))
                .andRespond(withSuccess(MERGE_REQUEST_JSON, MediaType.APPLICATION_JSON));
        HttpHeaders nextPage = new HttpHeaders();
        nextPage.add("X-Next-Page", "2");
        server.expect(requestTo(API + "/diffs?per_page=100&page=1")).andExpect(header("PRIVATE-TOKEN", TOKEN))
                .andRespond(withSuccess("""
                        [{"old_path": "src/main/java/a/Export.java", "new_path": "src/main/java/a/Export.java",
                          "new_file": true, "renamed_file": false, "deleted_file": false,
                          "diff": "@@ -0,0 +1,2 @@\\n+package a;\\n+class Export {}\\n"},
                         {"old_path": "src/main/java/a/Old.java", "new_path": "src/main/java/a/Old.java",
                          "new_file": false, "renamed_file": false, "deleted_file": true,
                          "diff": "@@ -1 +0,0 @@\\n-class Old {}\\n"}]
                        """, MediaType.APPLICATION_JSON).headers(nextPage));
        server.expect(requestTo(API + "/diffs?per_page=100&page=2"))
                .andRespond(withSuccess("""
                        [{"old_path": "src/main/java/a/Name.java", "new_path": "src/main/java/a/NewName.java",
                          "new_file": false, "renamed_file": true, "deleted_file": false, "diff": "",
                          "too_large": false, "collapsed": false, "generated_file": false}]
                        """, MediaType.APPLICATION_JSON));

        MergeRequest mr = client.findMergeRequest(7, 3).orElseThrow();

        assertThat(mr.id()).isEqualTo(9003);
        assertThat(mr.iid()).isEqualTo(3);
        assertThat(mr.projectId()).isEqualTo(7);
        assertThat(mr.title()).isEqualTo("DEMO-1 Add export");
        assertThat(mr.sourceBranch()).isEqualTo("feature/DEMO-1-export");
        assertThat(mr.targetBranch()).isEqualTo("main");
        assertThat(mr.author()).isEqualTo("demo-user-a");
        assertThat(mr.headSha()).isEqualTo(SHA);
        assertThat(mr.sourceRef()).isEqualTo(SHA);
        assertThat(mr.changes()).extracting(FileChange::changeType)
                .containsExactly(FileChangeType.ADDED, FileChangeType.DELETED, FileChangeType.MODIFIED);
        assertThat(mr.changes().get(0).diff()).startsWith("@@ -0,0 +1,2 @@");
        assertThat(mr.changes().get(2).oldPath()).isEqualTo("src/main/java/a/Name.java");
        assertThat(mr.changes().get(2).newPath()).isEqualTo("src/main/java/a/NewName.java");
        server.verify();
    }

    @Test
    void anUnknownMergeRequestIsEmpty() {
        server.expect(requestTo(API)).andRespond(withStatus(HttpStatus.NOT_FOUND)
                .body("{\"message\":\"404 Not found\"}").contentType(MediaType.APPLICATION_JSON));

        Optional<MergeRequest> result = client.findMergeRequest(7, 3);

        assertThat(result).isEmpty();
        server.verify();
    }

    @Test
    void translatesAuthenticationAndPermissionErrorsWithoutRevealingTheToken() {
        server.expect(requestTo(API)).andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("{\"message\":\"401 Unauthorized\"}"));

        assertThatThrownBy(() -> client.findMergeRequest(7, 3))
                .isInstanceOfSatisfying(GitLabApiException.class, e -> {
                    assertThat(e.reason()).isEqualTo(GitLabApiException.Reason.UNAUTHORIZED);
                    assertThat(e.getMessage()).contains("HTTP 401").doesNotContain(TOKEN);
                });

        resetServer();
        server.expect(requestTo(API)).andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> client.findMergeRequest(7, 3))
                .isInstanceOfSatisfying(GitLabApiException.class, e -> {
                    assertThat(e.reason()).isEqualTo(GitLabApiException.Reason.FORBIDDEN);
                    assertThat(e.getMessage()).contains("read_api").doesNotContain(TOKEN);
                });
    }

    @Test
    void reportsRateLimitsWithTheirRetryTime() {
        HttpHeaders retry = new HttpHeaders();
        retry.add("Retry-After", "30");
        server.expect(requestTo(API)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).headers(retry));

        assertThatThrownBy(() -> client.findMergeRequest(7, 3))
                .isInstanceOfSatisfying(GitLabApiException.class, e -> {
                    assertThat(e.reason()).isEqualTo(GitLabApiException.Reason.RATE_LIMITED);
                    assertThat(e.retryAfterSeconds()).isEqualTo(30);
                });
    }

    @Test
    void reportsServerErrorsAndConnectionFailures() {
        server.expect(requestTo(API)).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        assertThatThrownBy(() -> client.findMergeRequest(7, 3))
                .isInstanceOfSatisfying(GitLabApiException.class,
                        e -> assertThat(e.reason()).isEqualTo(GitLabApiException.Reason.UNAVAILABLE));

        resetServer();
        server.expect(requestTo(API)).andRespond(withException(new IOException("Connection refused")));
        assertThatThrownBy(() -> client.findMergeRequest(7, 3))
                .isInstanceOfSatisfying(GitLabApiException.class, e -> {
                    assertThat(e.reason()).isEqualTo(GitLabApiException.Reason.UNREACHABLE);
                    assertThat(e.getMessage()).contains("http://gitlab.test");
                });
    }

    @Test
    void sendsNoTokenHeaderWhenNoTokenIsConfigured() {
        builder = GitLabApi.configure(RestClient.builder(), "http://gitlab.test", "", 5);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new GitLabRestClient(new GitLabApi(builder.build(), "http://gitlab.test"));
        server.expect(requestTo(API)).andExpect(headerDoesNotExist("PRIVATE-TOKEN"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(client.findMergeRequest(7, 3)).isEmpty();
        server.verify();
    }

    @Test
    void isSelectedWithClientRestAndRequiresABaseUrl() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withInitializer(context -> {
                    var sources = context.getEnvironment().getPropertySources();
                    sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                    sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
                })
                .withConfiguration(AutoConfigurations.of(RestClientAutoConfiguration.class))
                .withUserConfiguration(GitLabRestClient.class, MockGitLabClient.class);

        runner.withPropertyValues("pr-sentinel.gitlab.client=rest", "pr-sentinel.gitlab.base-url=https://gitlab.example.com")
                .run(context -> assertThat(context).hasSingleBean(GitLabClient.class)
                        .getBean(GitLabClient.class).isInstanceOf(GitLabRestClient.class));
        runner.run(context -> assertThat(context).getBean(GitLabClient.class).isInstanceOf(MockGitLabClient.class));
        runner.withPropertyValues("pr-sentinel.gitlab.client=rest")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .rootCause().hasMessageContaining("pr-sentinel.gitlab.base-url"));
    }

    private void resetServer() {
        builder = GitLabApi.configure(RestClient.builder(), "http://gitlab.test/", TOKEN, 5);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new GitLabRestClient(new GitLabApi(builder.build(), "http://gitlab.test/"));
    }
}
