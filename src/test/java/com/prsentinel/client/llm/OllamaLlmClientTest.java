package com.prsentinel.client.llm;

import com.prsentinel.dto.llm.LlmRequest;
import com.prsentinel.dto.llm.LlmResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.web.client.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class OllamaLlmClientTest {

    private static final LlmRequest REQUEST = new LlmRequest("system text", "user text", Map.of("type", "object"));

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://ollama.test");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final OllamaLlmClient client = new OllamaLlmClient(builder.build(), "http://ollama.test", "demo-model", 8192);

    @Test
    void sendsAChatRequestWithTheResponseSchemaAndReadsTheAnswer() {
        server.expect(requestTo("http://ollama.test/api/chat"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.model").value("demo-model"))
                .andExpect(jsonPath("$.stream").value(false))
                .andExpect(jsonPath("$.messages[0].role").value("system"))
                .andExpect(jsonPath("$.messages[1].content").value("user text"))
                .andExpect(jsonPath("$.format.type").value("object"))
                .andExpect(jsonPath("$.options.temperature").value(0))
                .andExpect(jsonPath("$.options.num_ctx").value(8192))
                .andExpect(jsonPath("$.options.num_predict").value(OllamaLlmClient.DEFAULT_MAX_OUTPUT_TOKENS))
                .andRespond(withSuccess("""
                        {"model":"demo-model","message":{"role":"assistant","content":"{\\"summary\\":\\"ok\\"}"},
                         "prompt_eval_count":120,"eval_count":30}
                        """, MediaType.APPLICATION_JSON));

        LlmResponse response = client.generate(REQUEST);

        assertThat(response.content()).isEqualTo("{\"summary\":\"ok\"}");
        assertThat(response.promptTokens()).isEqualTo(120);
        assertThat(response.outputTokens()).isEqualTo(30);
        assertThat(client.description()).isEqualTo("ollama/demo-model");
        server.verify();
    }

    /** Regression: the bean could not be created (two constructors) because all other tests disable the provider. */
    @Test
    void isCreatedByDefaultAndStepsAsideWhenDisabled() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withInitializer(context -> {
                    var sources = context.getEnvironment().getPropertySources();
                    sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                    sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
                })
                .withConfiguration(AutoConfigurations.of(RestClientAutoConfiguration.class))
                .withUserConfiguration(OllamaLlmClient.class);

        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(LlmClient.class);
            assertThat(context.getBean(LlmClient.class).description()).isEqualTo("ollama/qwen2.5-coder:7b");
        });
        runner.withPropertyValues("pr-sentinel.review.provider=disabled")
                .run(context -> assertThat(context).doesNotHaveBean(LlmClient.class));
    }

    @Test
    void rejectsAnAnswerCutOffAtTheOutputLimit() {
        server.expect(requestTo("http://ollama.test/api/chat"))
                .andRespond(withSuccess("""
                        {"model":"demo-model","message":{"role":"assistant","content":"{\\"summary\\":\\"ok"},
                         "done_reason":"length"}
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.generate(REQUEST))
                .isInstanceOf(LlmException.class)
                .hasMessageContaining("cut off after 3072 tokens")
                .hasMessageContaining("max-output-tokens");
    }

    @Test
    void reportsATimeoutAsTooSlowAndAConnectionFailureAsUnreachable() {
        // Spring's JDK client reports an exceeded read timeout as HttpTimeoutException("Request cancelled")
        server.expect(requestTo("http://ollama.test/api/chat"))
                .andRespond(withException(new HttpTimeoutException("Request cancelled")));
        server.expect(requestTo("http://ollama.test/api/chat"))
                .andRespond(withException(new ConnectException("Connection refused")));

        assertThatThrownBy(() -> client.generate(REQUEST))
                .isInstanceOf(LlmException.class)
                .hasMessageStartingWith("Ollama did not finish the review within 600 seconds")
                .hasMessageContaining("timeout-seconds");
        assertThatThrownBy(() -> client.generate(REQUEST))
                .isInstanceOf(LlmException.class)
                .hasMessageStartingWith("Cannot reach Ollama at http://ollama.test");
    }

    @Test
    void explainsAMissingModel() {
        server.expect(requestTo("http://ollama.test/api/chat"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"model 'demo-model' not found\"}"));

        assertThatThrownBy(() -> client.generate(REQUEST))
                .isInstanceOf(LlmException.class)
                .hasMessageContaining("HTTP 404")
                .hasMessageContaining("ollama pull demo-model");
    }
}
