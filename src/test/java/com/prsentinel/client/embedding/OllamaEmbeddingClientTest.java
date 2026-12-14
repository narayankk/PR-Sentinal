package com.prsentinel.client.embedding;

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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class OllamaEmbeddingClientTest {

    private static final String URL = "http://ollama.test/api/embed";

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://ollama.test");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    private OllamaEmbeddingClient client(int batchSize) {
        return new OllamaEmbeddingClient(builder.build(), new OllamaEmbeddingClient.Settings("http://ollama.test",
                "demo-embed", 120, batchSize, 4096, "search_document:", "search_query:"));
    }

    @Test
    void embedsDocumentsWithTheDocumentPrefixAndNormalisesTheVectors() {
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.model").value("demo-embed"))
                .andExpect(jsonPath("$.input[0]").value("search_document: class A {}"))
                .andExpect(jsonPath("$.input[1]").value("search_document: class B {}"))
                .andExpect(jsonPath("$.truncate").value(true))
                .andExpect(jsonPath("$.options.num_ctx").value(4096))
                .andRespond(withSuccess("""
                        {"model":"demo-embed","embeddings":[[3.0,4.0],[0.0,2.0]]}
                        """, MediaType.APPLICATION_JSON));

        List<float[]> vectors = client(32).embedDocuments(List.of("class A {}", "class B {}"));

        assertThat(vectors).hasSize(2);
        assertThat(vectors.get(0)[0]).isCloseTo(0.6f, within(1e-6f));
        assertThat(vectors.get(0)[1]).isCloseTo(0.8f, within(1e-6f));
        assertThat(vectors.get(1)).containsExactly(0.0f, 1.0f);
        server.verify();
    }

    @Test
    void embedsAQueryWithTheQueryPrefix() {
        server.expect(requestTo(URL))
                .andExpect(jsonPath("$.input[0]").value("search_query: sorted alphabetically"))
                .andRespond(withSuccess("{\"embeddings\":[[1.0,0.0]]}", MediaType.APPLICATION_JSON));

        assertThat(client(32).embedQuery("sorted alphabetically")).containsExactly(1.0f, 0.0f);
        assertThat(client(32).description()).isEqualTo("ollama/demo-embed");
    }

    @Test
    void sendsLargeInputsInBatchesAndKeepsTheOrder() {
        server.expect(requestTo(URL))
                .andExpect(jsonPath("$.input.length()").value(2))
                .andExpect(jsonPath("$.input[0]").value("search_document: a"))
                .andRespond(withSuccess("{\"embeddings\":[[1,0,0],[0,1,0]]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL))
                .andExpect(jsonPath("$.input.length()").value(1))
                .andExpect(jsonPath("$.input[0]").value("search_document: c"))
                .andRespond(withSuccess("{\"embeddings\":[[0,0,1]]}", MediaType.APPLICATION_JSON));

        List<float[]> vectors = client(2).embedDocuments(List.of("a", "b", "c"));

        assertThat(vectors).extracting(v -> v[0], v -> v[1], v -> v[2])
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(1f, 0f, 0f),
                        org.assertj.core.groups.Tuple.tuple(0f, 1f, 0f),
                        org.assertj.core.groups.Tuple.tuple(0f, 0f, 1f));
        server.verify();
    }

    @Test
    void sendsNoRequestForAnEmptyList() {
        assertThat(client(32).embedDocuments(List.of())).isEmpty();
        server.verify();
    }

    @Test
    void usesNoPrefixWhenNoneIsConfigured() {
        OllamaEmbeddingClient plain = new OllamaEmbeddingClient(builder.build(),
                new OllamaEmbeddingClient.Settings("http://ollama.test", "demo-embed", 120, 32, 4096, "", " "));
        server.expect(requestTo(URL))
                .andExpect(jsonPath("$.input[0]").value("text"))
                .andRespond(withSuccess("{\"embeddings\":[[1.0]]}", MediaType.APPLICATION_JSON));

        plain.embedQuery("text");
        server.verify();
    }

    @Test
    void rejectsAnswersThatDoNotMatchTheInput() {
        OllamaEmbeddingClient client = client(32);
        server.expect(requestTo(URL))
                .andRespond(withSuccess("{\"embeddings\":[[1.0,0.0]]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL))
                .andRespond(withSuccess("{\"embeddings\":[[1.0,0.0],[1.0]]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL))
                .andRespond(withSuccess("{\"embeddings\":[[0.0,0.0]]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL))
                .andRespond(withSuccess("{\"model\":\"demo-embed\"}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.embedDocuments(List.of("a", "b")))
                .isInstanceOf(EmbeddingException.class).hasMessage("Ollama returned 1 embeddings for 2 texts.");
        assertThatThrownBy(() -> client.embedDocuments(List.of("a", "b")))
                .isInstanceOf(EmbeddingException.class).hasMessageContaining("different dimensions (2 and 1)");
        assertThatThrownBy(() -> client.embedQuery("a"))
                .isInstanceOf(EmbeddingException.class).hasMessageContaining("all-zero");
        assertThatThrownBy(() -> client.embedQuery("a"))
                .isInstanceOf(EmbeddingException.class).hasMessageContaining("no embeddings");
    }

    @Test
    void reportsTimeoutsConnectionFailuresAndAMissingModel() {
        OllamaEmbeddingClient client = client(32);
        server.expect(requestTo(URL)).andRespond(withException(new HttpTimeoutException("Request cancelled")));
        server.expect(requestTo(URL)).andRespond(withException(new ConnectException("Connection refused")));
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.NOT_FOUND)
                .contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"model 'demo-embed' not found\"}"));

        assertThatThrownBy(() -> client.embedQuery("a"))
                .isInstanceOf(EmbeddingException.class)
                .hasMessageStartingWith("Ollama did not return embeddings for 1 texts within 120 seconds");
        assertThatThrownBy(() -> client.embedQuery("a"))
                .isInstanceOf(EmbeddingException.class)
                .hasMessageStartingWith("Cannot reach Ollama at http://ollama.test for embeddings");
        assertThatThrownBy(() -> client.embedQuery("a"))
                .isInstanceOf(EmbeddingException.class)
                .hasMessageContaining("HTTP 404")
                .hasMessageContaining("ollama pull demo-embed");
    }

    @Test
    void isCreatedWithNomicDefaultsAndStepsAsideWhenDisabled() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withInitializer(context -> {
                    var sources = context.getEnvironment().getPropertySources();
                    sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                    sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
                })
                .withConfiguration(AutoConfigurations.of(RestClientAutoConfiguration.class))
                .withUserConfiguration(OllamaEmbeddingClient.class);

        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(EmbeddingClient.class);
            OllamaEmbeddingClient bean = context.getBean(OllamaEmbeddingClient.class);
            assertThat(bean.settings()).isEqualTo(OllamaEmbeddingClient.Settings.nomic("http://localhost:11434"));
        });
        runner.withPropertyValues("pr-sentinel.retrieval.embedding.provider=disabled")
                .run(context -> assertThat(context).doesNotHaveBean(EmbeddingClient.class));
    }
}
