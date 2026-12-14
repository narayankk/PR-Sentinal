package com.prsentinel.client.source;

import com.prsentinel.client.gitlab.GitLabApi;
import com.prsentinel.dto.source.SourceFile;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Loading Java sources from the GitLab repository API, against mocked HTTP responses. */
class GitLabCodeSourceProviderTest {

    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    private static final String PROJECT = "http://gitlab.test/api/v4/projects/7/repository";

    private final RestClient.Builder builder = GitLabApi.configure(RestClient.builder(), "http://gitlab.test", "t", 5);
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final GitLabApi api = new GitLabApi(builder.build(), "http://gitlab.test");

    @Test
    void loadsTheJavaFilesAtTheCommitAndCachesThem() {
        HttpHeaders nextPage = new HttpHeaders();
        nextPage.add("X-Next-Page", "2");
        server.expect(requestTo(PROJECT + "/tree?ref=" + SHA + "&recursive=true&per_page=100&page=1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        [{"id": "1", "name": "src", "type": "tree", "path": "src", "mode": "040000"},
                         {"id": "2", "name": "B.java", "type": "blob", "path": "src/main/java/a/B.java", "mode": "100644"},
                         {"id": "3", "name": "README.md", "type": "blob", "path": "README.md", "mode": "100644"}]
                        """, MediaType.APPLICATION_JSON).headers(nextPage));
        server.expect(requestTo(PROJECT + "/tree?ref=" + SHA + "&recursive=true&per_page=100&page=2"))
                .andRespond(withSuccess("""
                        [{"id": "4", "name": "A.java", "type": "blob", "path": "src/main/java/a/A.java", "mode": "100644"}]
                        """, MediaType.APPLICATION_JSON));
        // paths are fully encoded (slashes as %2F), files are read at the commit
        server.expect(requestTo(PROJECT + "/files/src%2Fmain%2Fjava%2Fa%2FA.java/raw?ref=" + SHA))
                .andRespond(withSuccess("package a;\nclass A {}\n", MediaType.TEXT_PLAIN));
        server.expect(requestTo(PROJECT + "/files/src%2Fmain%2Fjava%2Fa%2FB.java/raw?ref=" + SHA))
                .andRespond(withSuccess("package a;\nclass B {}\n", MediaType.TEXT_PLAIN));
        GitLabCodeSourceProvider provider = new GitLabCodeSourceProvider(api, 500);

        List<SourceFile> files = provider.findJavaSources(7, SHA);
        List<SourceFile> again = provider.findJavaSources(7, SHA); // no further requests: cached by commit

        assertThat(files).extracting(SourceFile::path).containsExactly("src/main/java/a/A.java", "src/main/java/a/B.java");
        assertThat(files.get(0).content()).isEqualTo("package a;\nclass A {}\n");
        assertThat(again).isSameAs(files);
        server.verify();
    }

    @Test
    void anUnknownProjectOrRefHasNoSources() {
        server.expect(requestTo(PROJECT + "/tree?ref=missing-branch&recursive=true&per_page=100&page=1"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(new GitLabCodeSourceProvider(api, 500).findJavaSources(7, "missing-branch")).isEmpty();
        server.verify();
    }

    @Test
    void refusesRepositoriesAboveTheFileLimitBeforeDownloadingFiles() {
        server.expect(requestTo(PROJECT + "/tree?ref=main&recursive=true&per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"type": "blob", "path": "A.java"}, {"type": "blob", "path": "B.java"}]
                        """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> new GitLabCodeSourceProvider(api, 1).findJavaSources(7, "main"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("2 Java files").hasMessageContaining("max-source-files");
        server.verify();
    }
}
