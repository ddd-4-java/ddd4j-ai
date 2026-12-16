package io.ddd4j.ai.samples.image;

import org.springframework.ai.openai.OpenAiImageModel;
import org.springframework.ai.openai.OpenAiImageOptions;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

class ImageApplication {

    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            throw new IllegalArgumentException("用法 提示词 新建文件.png");
        }
        Map<String, String> env = System.getenv();
        String key = env.get("OPENAI_API_KEY");
        if (!StringUtils.hasText(key)) {
            throw new IllegalArgumentException("需通过环境变量配置 OPENAI_API_KEY");
        }
        String model = env.getOrDefault("OPENAI_IMAGE_MODEL", "gpt-image-1");
        String url = endpoint(env.getOrDefault("OPENAI_IMAGE_BASE_URL", "https://api.openai.com/v1"));
        OpenAiImageOptions.Builder options = OpenAiImageOptions.builder()
                .apiKey(key).baseUrl(url).model(model).n(1).size("1024x1024")
                .timeout(Duration.ofMinutes(3)).maxRetries(0);
        // GPT Image 默认返回 Base64，DALL·E 需要显式指定。
        if (model.startsWith("dall-e-")) {
            options.responseFormat("b64_json");
        }
        OpenAiImageModel client = OpenAiImageModel.builder().options(options.build()).build();
        System.out.println(new ImageSample(client).generate(args[0], Path.of(args[1])));
    }

    static String endpoint(String value) {
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("图像服务地址格式无效");
        }
        String host = uri.getHost();
        boolean loopback = "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "[::1]".equals(host);
        boolean secure = "https".equalsIgnoreCase(uri.getScheme())
                || (loopback && "http".equalsIgnoreCase(uri.getScheme()));
        if (!secure || !StringUtils.hasText(host) || Objects.nonNull(uri.getUserInfo())
                || Objects.nonNull(uri.getQuery()) || Objects.nonNull(uri.getFragment())) {
            throw new IllegalArgumentException("图像服务应使用无凭据或查询参数的 HTTPS 地址，仅本机允许 HTTP");
        }
        return uri.toString();
    }
}
