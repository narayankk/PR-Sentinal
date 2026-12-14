package com.prsentinel.client.jira;

import com.prsentinel.dto.jira.JiraTicket;
import com.prsentinel.service.AcceptanceCriteriaExtractor;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.web.client.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** The Jira Cloud REST client against mocked HTTP responses (no Jira instance needed). */
class JiraRestClientTest {

    private static final String EMAIL = "demo-user@example.com";
    private static final String API_TOKEN = "test-api-token-not-real";
    private static final String ISSUE_URL =
            "http://jira.test/rest/api/3/issue/DEMO-1004?fields=summary%2Cdescription%2Cstatus%2Cissuetype";

    private final AcceptanceCriteriaExtractor extractor = new AcceptanceCriteriaExtractor();
    private MockRestServiceServer server;

    private JiraRestClient client(String acceptanceCriteriaField) {
        RestClient.Builder builder = JiraRestClient.configure(RestClient.builder(), "http://jira.test/", EMAIL, API_TOKEN, 5);
        server = MockRestServiceServer.bindTo(builder).build();
        return new JiraRestClient(builder.build(), "http://jira.test/", acceptanceCriteriaField);
    }

    @Test
    void readsTheIssueAndConvertsItsAdfDescriptionForTheCriteriaExtractor() throws IOException {
        JiraRestClient client = client("");
        String basicAuth = "Basic " + Base64.getEncoder().encodeToString(
                (EMAIL + ":" + API_TOKEN).getBytes(StandardCharsets.UTF_8));
        server.expect(requestTo(ISSUE_URL)).andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", basicAuth))
                .andRespond(withSuccess(fixture(), MediaType.APPLICATION_JSON));

        JiraTicket ticket = client.findTicket("DEMO-1004").orElseThrow();

        assertThat(ticket.key()).isEqualTo("DEMO-1004");
        assertThat(ticket.summary()).isEqualTo("Limit product discounts");
        assertThat(ticket.status()).isEqualTo("In Review");
        assertThat(ticket.issueType()).isEqualTo("Story");
        assertThat(ticket.description())
                .startsWith("As a catalog manager").contains("Reviewed by @demo-user-a")
                .contains("### Acceptance Criteria\n\n1. Discounts above 50 percent are rejected with a validation error.");

        AcceptanceCriteriaExtractor.Result criteria = extractor.extract(ticket.description());
        assertThat(criteria.criteria()).containsExactly(
                "Discounts above 50 percent are rejected with a validation error.",
                "Negative discounts are rejected.\n- Including -0.01.",
                "Discounted prices are rounded to two decimal places (half up).");
        assertThat(criteria.issues()).isEmpty();
        server.verify();
    }

    @Test
    void appendsAConfiguredAcceptanceCriteriaField() {
        JiraRestClient client = client("customfield_10035");
        server.expect(requestTo(ISSUE_URL + "%2Ccustomfield_10035"))
                .andRespond(withSuccess("""
                        {"key": "DEMO-7", "fields": {"summary": "Export", "status": {"name": "To Do"},
                          "issuetype": {"name": "Story"},
                          "description": {"type": "doc", "version": 1, "content": [
                            {"type": "paragraph", "content": [{"type": "text", "text": "Export products."}]}]},
                          "customfield_10035": {"type": "doc", "version": 1, "content": [
                            {"type": "bulletList", "content": [
                              {"type": "listItem", "content": [{"type": "paragraph", "content": [{"type": "text", "text": "CSV format."}]}]},
                              {"type": "listItem", "content": [{"type": "paragraph", "content": [{"type": "text", "text": "Header row."}]}]}]}]}}}
                        """, MediaType.APPLICATION_JSON));

        JiraTicket ticket = client.findTicket("DEMO-1004").orElseThrow();

        assertThat(extractor.extract(ticket.description()).criteria()).containsExactly("CSV format.", "Header row.");
    }

    @Test
    void anUnknownIssueIsEmpty() {
        JiraRestClient client = client("");
        server.expect(requestTo(ISSUE_URL)).andRespond(withStatus(HttpStatus.NOT_FOUND)
                .body("{\"errorMessages\":[\"Issue does not exist or you do not have permission to see it.\"]}")
                .contentType(MediaType.APPLICATION_JSON));

        assertThat(client.findTicket("DEMO-1004")).isEmpty();
        server.verify();
    }

    @Test
    void reportsAuthenticationFailuresWithoutRevealingCredentials() {
        JiraRestClient client = client("");
        server.expect(requestTo(ISSUE_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> client.findTicket("DEMO-1004"))
                .isInstanceOfSatisfying(JiraApiException.class, e -> {
                    assertThat(e.reason()).isEqualTo(JiraApiException.Reason.UNAUTHORIZED);
                    assertThat(e.getMessage()).contains("HTTP 401").doesNotContain(API_TOKEN).doesNotContain(EMAIL);
                });
    }

    @Test
    void reportsServerErrorsTimeoutsAndInvalidResponses() {
        JiraRestClient serverError = client("");
        server.expect(requestTo(ISSUE_URL)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> serverError.findTicket("DEMO-1004")).isInstanceOfSatisfying(JiraApiException.class,
                e -> assertThat(e.reason()).isEqualTo(JiraApiException.Reason.UNAVAILABLE));

        JiraRestClient timeout = client("");
        server.expect(requestTo(ISSUE_URL)).andRespond(withException(new HttpTimeoutException("request timed out")));
        assertThatThrownBy(() -> timeout.findTicket("DEMO-1004")).isInstanceOfSatisfying(JiraApiException.class, e -> {
            assertThat(e.reason()).isEqualTo(JiraApiException.Reason.UNREACHABLE);
            assertThat(e.getMessage()).contains("timed out");
        });

        JiraRestClient invalid = client("");
        server.expect(requestTo(ISSUE_URL)).andRespond(withSuccess("{\"key\": \"DEMO-1004\"}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> invalid.findTicket("DEMO-1004")).isInstanceOfSatisfying(JiraApiException.class,
                e -> assertThat(e.reason()).isEqualTo(JiraApiException.Reason.ERROR));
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
                .withUserConfiguration(JiraRestClient.class, MockJiraClient.class);

        runner.run(context -> assertThat(context).getBean(JiraClient.class).isInstanceOf(MockJiraClient.class));
        runner.withPropertyValues("pr-sentinel.jira.client=rest", "pr-sentinel.jira.base-url=https://jira.example.com")
                .run(context -> assertThat(context).hasSingleBean(JiraClient.class)
                        .getBean(JiraClient.class).isInstanceOf(JiraRestClient.class));
        runner.withPropertyValues("pr-sentinel.jira.client=rest")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .rootCause().hasMessageContaining("pr-sentinel.jira.base-url"));
    }

    static String fixture() throws IOException {
        return new ClassPathResource("jira/demo-1004-issue.json").getContentAsString(StandardCharsets.UTF_8);
    }
}
