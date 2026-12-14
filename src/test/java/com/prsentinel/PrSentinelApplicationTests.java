package com.prsentinel;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Full integration test: boots the whole application on a random port and calls it over real HTTP.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"pr-sentinel.display-name=PR Sentinel", "pr-sentinel.gitlab.client=mock", "pr-sentinel.jira.client=mock",
                "pr-sentinel.code-source.provider=mock", "pr-sentinel.review.provider=disabled"})
class PrSentinelApplicationTests {

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void apiHealthEndpointIsUp() {
        ResponseEntity<String> response = restTemplate.getForEntity("/api/v1/health", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"application\":\"PR Sentinel\"", "\"status\":\"UP\"");
    }

    @Test
    void actuatorHealthEndpointIsUp() {
        ResponseEntity<String> response = restTemplate.getForEntity("/actuator/health", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }
}
