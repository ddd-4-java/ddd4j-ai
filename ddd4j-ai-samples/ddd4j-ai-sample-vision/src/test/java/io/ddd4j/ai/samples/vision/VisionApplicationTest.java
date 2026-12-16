package io.ddd4j.ai.samples.vision;

import io.ddd4j.ai.extension.ocr.service.VisionOcrService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VisionApplicationTest {

    @Test
    void describesAsksReasonsAndCompares(@TempDir Path folder) throws Exception {
        Path file = folder.resolve("image.png");
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
        String image = file.toString();
        VisionOcrService service = new VisionOcrService(prompt -> {
            String content = prompt.getUserMessage().getMedia().size() + " " + prompt.getUserMessage().getText();
            return new ChatResponse(List.of(new Generation(new AssistantMessage(content))));
        });
        assertThat(VisionApplication.execute(service, "describe", image)).startsWith("1 ").contains("描述");
        assertThat(VisionApplication.execute(service, "ask", image, "谁在画面里？")).isEqualTo("1 谁在画面里？");
        assertThat(VisionApplication.execute(service, "reason", image, "哪一侧更拥挤？")).contains("证据", "哪一侧更拥挤？");
        assertThat(VisionApplication.execute(service, "compare", image, image)).startsWith("2 ").contains("对比");
        assertThatThrownBy(() -> VisionApplication.execute(service, "compare", image))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VisionApplication.execute(service, "reason", image, " "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VisionApplication.execute(service, "unknown", image))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
