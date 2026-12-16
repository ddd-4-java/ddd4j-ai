package io.ddd4j.ai.samples.image;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.image.Image;
import org.springframework.ai.image.ImageGeneration;
import org.springframework.ai.image.ImageResponse;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImageSampleTest {

    @TempDir
    Path folder;

    @Test
    void savesGeneratedPngOnceAndRejectsOverwriteBeforeBilling() throws Exception {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 1, BufferedImage.TYPE_INT_RGB), "png", png);
        AtomicInteger calls = new AtomicInteger();
        ImageSample sample = new ImageSample(prompt -> {
            calls.incrementAndGet();
            assertThat(prompt.getInstructions().get(0).getText()).isEqualTo("雪山");
            return response(null, Base64.getEncoder().encodeToString(png.toByteArray()));
        });
        Path file = folder.resolve("snow.png");
        assertThat(sample.generate("雪山", file)).hasBinaryContent(png.toByteArray());
        assertThatThrownBy(() -> sample.generate("雪山", file)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sample.generate("  ", folder.resolve("o.png")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sample.generate("雪山", folder.resolve("s.jpg")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void rejectsRemoteUrlsMalformedDataAndEmptyResponsesWithoutWriting() {
        Path file = folder.resolve("snow.png");
        for (ImageResponse output : List.of(response("http://127.0.0.1/ignore", null),
                response(null, "@bad"), response(null, "dGV4dA=="), new ImageResponse(List.of()))) {
            ImageSample sample = new ImageSample(prompt -> output);
            assertThatThrownBy(() -> sample.generate("雪山", file)).isInstanceOf(IllegalStateException.class);
            assertThat(Files.exists(file)).isFalse();
        }
    }

    @Test
    void onlyAllowsTlsOrLocalLoopbackForApiKeys() {
        assertThat(ImageApplication.endpoint("https://api.openai.com/v1")).isEqualTo("https://api.openai.com/v1");
        assertThat(ImageApplication.endpoint("http://127.0.0.1:8012/v1")).contains("127.0.0.1");
        for (String url : List.of("http://example.org", "https://u:p@example.org", "https://example.org/?token=x")) {
            assertThatThrownBy(() -> ImageApplication.endpoint(url)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static ImageResponse response(String url, String data) {
        return new ImageResponse(List.of(new ImageGeneration(new Image(url, data))));
    }
}
