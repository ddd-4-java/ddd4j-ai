package io.ddd4j.ai.samples.router;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EndpointTest {
    @Test
    void rejectsCredentialUrlsAndInsecureRemoteServers() {
        assertThat(RouterApplication.endpoint("http://127.0.0.1:11434/v1")).endsWith("/v1");
        assertThatThrownBy(() -> RouterApplication.endpoint("http://example.org/v1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RouterApplication.endpoint("https://name@example.org/v1"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnknownProviderAndMissingOptInForRemoteCredentials() {
        RouterApplication app = new RouterApplication();
        MockEnvironment settings = new MockEnvironment()
                .withProperty("SECONDARY_PROVIDER", "typo")
                .withProperty("spring.ai.ollama.base-url", "http://localhost:11434")
                .withProperty("SECONDARY_MODEL", "mini");
        assertThatThrownBy(() -> app.detailed(null, settings)).isInstanceOf(IllegalArgumentException.class);
        settings.withProperty("SECONDARY_PROVIDER", "openai");
        assertThatThrownBy(() -> app.detailed(null, settings)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SECONDARY_BASE_URL");
    }
}
