package io.ddd4j.ai.samples.observation;

import io.agentscope.core.model.Model;
import io.ddd4j.ai.extension.agent.autoconfigure.AgentAutoConfiguration;
import io.ddd4j.ai.extension.agent.properties.AgentProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;

/** 每次观测请求单独创建受限的 ReActAgent，不创建全局 Harness。 */
@SpringBootApplication(proxyBeanMethods = false, exclude = AgentAutoConfiguration.class)
@EnableConfigurationProperties(AgentProperties.class)
public class ObservationApplication {

    ObservationApplication() {
    }

    /**
     * 启动观测应用。
     * @param args Spring Boot 启动参数
     */
    public static void main(String[] args) {
        SpringApplication.run(ObservationApplication.class, args);
    }

    @Bean
    @Lazy
    Model model(AgentProperties properties) {
        return new AgentAutoConfiguration().agentscopeModel(properties);
    }

    @Bean
    CallMetrics metrics(MeterRegistry meters, ObjectProvider<SdkTracerProvider> exporters) {
        SdkTracerProvider provider = exporters.getIfAvailable();
        Tracer tracer = Objects.isNull(provider) ? OpenTelemetry.noop().getTracer("sample") : provider.get("sample");
        return new CallMetrics(meters, tracer);
    }

    @Bean(destroyMethod = "close")
    @Profile("langfuse")
    SdkTracerProvider langfuse(Environment env) {
        URI endpoint = URI.create(env.getRequiredProperty("LANGFUSE_OTLP_ENDPOINT"));
        String user = env.getRequiredProperty("LANGFUSE_PUBLIC_KEY");
        String secret = env.getRequiredProperty("LANGFUSE_SECRET_KEY");
        if (!StringUtils.hasText(user) || !StringUtils.hasText(secret) || !trustedTransport(endpoint)) {
            throw new IllegalArgumentException("请检查 Langfuse 的 OTLP 地址和项目密钥");
        }
        String basic = HttpHeaders.encodeBasicAuth(user, secret, StandardCharsets.UTF_8);
        OtlpHttpSpanExporter exporter = OtlpHttpSpanExporter.builder().setEndpoint(endpoint.toString())
                .addHeader(HttpHeaders.AUTHORIZATION, "Basic " + basic).setTimeout(Duration.ofSeconds(5)).build();
        return SdkTracerProvider.builder()
                .setResource(Resource.builder().put("service.name", "ddd4j-ai-sample-observation").build())
                .addSpanProcessor(BatchSpanProcessor.builder(exporter).build()).build();
    }

    private static boolean trustedTransport(URI endpoint) {
        if (!StringUtils.hasText(endpoint.getHost()) || Objects.nonNull(endpoint.getUserInfo())
                || Objects.nonNull(endpoint.getQuery()) || Objects.nonNull(endpoint.getFragment())) {
            return false;
        }
        return "https".equals(endpoint.getScheme()) || ("http".equals(endpoint.getScheme())
                && Set.of("localhost", "127.0.0.1", "[::1]").contains(endpoint.getHost()));
    }
}
