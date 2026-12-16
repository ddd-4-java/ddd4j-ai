package io.ddd4j.ai.samples.router;

import java.net.URI;
import java.util.Objects;
import org.springframework.util.Assert;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;

@SpringBootApplication(proxyBeanMethods = false)
class RouterApplication {

    public static void main(String[] args) {
        String question = args.length == 0 ? "如何确认发货？" : String.join(" ", args);
        try (ConfigurableApplicationContext context = SpringApplication.run(RouterApplication.class)) {
            RouterSample sample = context.getBean(RouterSample.class);
            System.out.println("第一轮 " + sample.ask(question));
            System.out.println("第二轮 " + sample.ask(question));
        }
    }

    @Bean
    ChatClient concise(ChatClient.Builder builder) {
        return builder.defaultSystem("用一句话回答。").build();
    }

    @Bean
    ChatClient detailed(ChatClient.Builder builder, Environment environment) {
        String alternate = environment.getProperty("SECONDARY_MODEL");
        String provider = environment.getProperty("SECONDARY_PROVIDER", "ollama");
        Assert.isTrue("ollama".equalsIgnoreCase(provider) || "openai".equalsIgnoreCase(provider),
                "SECONDARY_PROVIDER 只支持 ollama 或 openai");
        if ("openai".equalsIgnoreCase(provider)) {
            String address = environment.getProperty("SECONDARY_BASE_URL");
            String key = environment.getProperty("SECONDARY_API_KEY");
            Assert.hasText(alternate, "请设置 SECONDARY_MODEL");
            Assert.hasText(address, "请设置 SECONDARY_BASE_URL");
            Assert.hasText(key, "请设置 SECONDARY_API_KEY");
            OpenAiChatOptions options = OpenAiChatOptions.builder().baseUrl(endpoint(address)).apiKey(key)
                    .model(alternate).maxRetries(0).build();
            return ChatClient.builder(OpenAiChatModel.builder().options(options).build())
                    .defaultSystem("分步骤解释，并列出注意事项。").build();
        }
        if (StringUtils.hasText(alternate)) {
            String endpoint = environment.getProperty("SECONDARY_BASE_URL",
                    environment.getRequiredProperty("spring.ai.ollama.base-url"));
            OllamaChatModel model = OllamaChatModel.builder().ollamaApi(OllamaApi.builder().baseUrl(endpoint(endpoint)).build())
                    .options(OllamaChatOptions.builder().model(alternate).build()).build();
            return ChatClient.builder(model).defaultSystem("分步骤解释，并列出注意事项。").build();
        }
        return builder.defaultSystem("分步骤解释，并列出注意事项。").build();
    }

    static String endpoint(String input) {
        URI uri;
        try {
            uri = URI.create(input);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("模型服务地址格式错误");
        }
        String host = uri.getHost();
        boolean local = "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "[::1]".equals(host);
        Assert.isTrue(StringUtils.hasText(host) && Objects.isNull(uri.getRawUserInfo())
                && Objects.isNull(uri.getRawQuery()) && Objects.isNull(uri.getRawFragment())
                && ("https".equalsIgnoreCase(uri.getScheme()) || local && "http".equalsIgnoreCase(uri.getScheme())),
                "二级模型使用无凭据的 HTTPS 地址，仅回环允许 HTTP");
        return input;
    }
}
