package io.ddd4j.ai.samples.ocr;

import io.ddd4j.ai.extension.ocr.service.VisionOcrService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OcrProfileTest {

    @ParameterizedTest
    @CsvSource({
        "paddleocr,MedAIBase/PaddleOCR-VL,text table formula chart markdown",
        "deepseek,deepseek-ai/DeepSeek-OCR-2,document layout markdown text table formula",
        "glm,glm-ocr,text table formula chart fields",
        "qianfan,baidu/Qianfan-OCR,json layout table fields chart markdown invoice"
    })
    void supportsDocumentedTasks(String profile, String model, String tasks, @TempDir Path folder) throws Exception {
        Path image = folder.resolve("input.png");
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", image.toFile());
        OcrProfile parser = OcrProfile.select(profile);
        assertThat(parser.defaultModel()).isEqualTo(model);
        for (String task : tasks.split(" ")) {
            String answer = "{\"invoiceNumber\":\"001\",\"seller\":\"文具店\",\"amount\":\"12.34\",\"date\":\"2025-06-01\"}";
            VisionOcrService service = new VisionOcrService(prompt -> {
                assertThat(prompt.getUserMessage().getMedia()).hasSize(1);
                assertThat(prompt.getUserMessage().getText()).isNotBlank();
                return new ChatResponse(List.of(new Generation(new AssistantMessage(answer))));
            });
            assertThat(parser.recognize(service, task, image)).contains("001", "文具店");
        }
    }

    @Test
    void rejectsUnsupportedTaskOrUnparseableJson() {
        assertThatThrownBy(() -> OcrProfile.select("unknown")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OcrProfile.select("glm").recognize(null, "document", Path.of("x")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OcrProfile.select("paddleocr").recognize(null, "json", Path.of("x")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
