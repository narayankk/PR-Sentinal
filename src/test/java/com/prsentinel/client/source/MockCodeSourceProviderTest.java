package com.prsentinel.client.source;

import com.prsentinel.client.gitlab.MockGitLabClient;
import com.prsentinel.dto.source.SourceFile;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class MockCodeSourceProviderTest {

    @Test
    void providesTheSyntheticRepositoryOfTheMockProject() {
        MockCodeSourceProvider provider = new MockCodeSourceProvider();

        assertThat(provider.findJavaSources(MockGitLabClient.PROJECT_ID, "any-branch"))
                .extracting(SourceFile::path)
                .containsExactly(
                        "src/main/java/com/example/catalog/category/CategoryService.java",
                        "src/main/java/com/example/catalog/product/InMemoryProductRepository.java",
                        "src/main/java/com/example/catalog/product/Product.java",
                        "src/main/java/com/example/catalog/product/ProductReportService.java",
                        "src/main/java/com/example/catalog/product/ProductRepository.java",
                        "src/main/java/com/example/catalog/product/ProductService.java",
                        "src/main/java/com/example/catalog/web/ProductController.java",
                        "src/test/java/com/example/catalog/product/ProductServiceTest.java");
        assertThat(provider.findJavaSources(MockGitLabClient.PROJECT_ID, "main").get(0).content())
                .startsWith("package com.example.catalog.category;");
    }

    @Test
    void returnsNothingForOtherProjects() {
        assertThat(new MockCodeSourceProvider().findJavaSources(999, "main")).isEmpty();
    }

    @Test
    void isSelectedByDefaultAndStepsAsideForAnotherProvider() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withInitializer(context -> {
                    // independent of the developer's environment variables
                    var sources = context.getEnvironment().getPropertySources();
                    sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                    sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
                })
                .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration.class))
                .withUserConfiguration(MockCodeSourceProvider.class);

        runner.run(context -> assertThat(context).hasSingleBean(CodeSourceProvider.class));
        runner.withPropertyValues("pr-sentinel.code-source.provider=mock")
                .run(context -> assertThat(context).hasSingleBean(MockCodeSourceProvider.class));
        runner.withPropertyValues("pr-sentinel.code-source.provider=gitlab")
                .run(context -> assertThat(context).doesNotHaveBean(CodeSourceProvider.class));
    }
}
