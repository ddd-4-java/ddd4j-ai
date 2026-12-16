package io.ddd4j.ai.extension.ocr.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.util.MimeTypeUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VisionOcrServiceTest {

    private static final String VALID = "{\"invoiceNumber\":\"INV001\",\"seller\":\"商户\","
            + "\"amount\":\"12.30\",\"date\":\"2024-02-29\"}";
    @TempDir
    Path folder;

    private Path picture(String type) throws IOException {
        Path image = folder.resolve(type + ".data");
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), type, image.toFile());
        return image;
    }

    private static ChatResponse answer(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    @Test
    void preservesQuestionImageOrderAndBytesRegardlessOfFileExtension() throws Exception {
        Path first = picture("png");
        Path second = picture("jpg");
        byte[] png = Files.readAllBytes(first);
        byte[] jpg = Files.readAllBytes(second);
        VisionOcrService service = new VisionOcrService(prompt -> {
            UserMessage message = prompt.getUserMessage();
            assertThat(message.getText()).isEqualTo("比较两张图");
            assertThat(message.getMedia()).hasSize(2);
            assertThat(message.getMedia().get(0).getMimeType()).isEqualTo(MimeTypeUtils.IMAGE_PNG);
            assertThat(message.getMedia().get(0).getDataAsByteArray()).isEqualTo(png);
            assertThat(message.getMedia().get(1).getMimeType()).isEqualTo(MimeTypeUtils.IMAGE_JPEG);
            assertThat(message.getMedia().get(1).getDataAsByteArray()).isEqualTo(jpg);
            return answer("两张图不同");
        });
        assertThat(service.ask("比较两张图", first, second)).isEqualTo("两张图不同");
    }

    @Test
    void validatesBeforeSendingToModel() throws IOException {
        VisionOcrService service = new VisionOcrService(prompt -> {
            throw new AssertionError("无效请求不得发送");
        });
        Path text = Files.writeString(folder.resolve("fake.jpg"), "不是图片");
        Path link = Files.createSymbolicLink(folder.resolve("link"), picture("png"));
        assertThatThrownBy(() -> service.ask("?", text)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.ask("?", link)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.ask("?", new Path[5])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.ask("?")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.ask("  ", text)).isInstanceOf(IllegalArgumentException.class);
        Path huge = Files.write(folder.resolve("huge"), new byte[8 * 1024 * 1024 + 1]);
        assertThatThrownBy(() -> service.ask("?", huge)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsBlankModelOutput() throws IOException {
        Path image = picture("png");
        assertThatThrownBy(() -> new VisionOcrService(prompt -> answer("  ")).ask("?", image))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new VisionOcrService(prompt -> new ChatResponse(List.of())).ask("?", image))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void parsesExactInvoiceAmountAndDate() throws Exception {
        VisionOcrService service = new VisionOcrService(prompt -> {
            assertThat(prompt.getUserMessage().getText()).contains("invoiceNumber", "seller", "amount", "date");
            return answer(VALID);
        });
        Invoice invoice = service.invoice(picture("png"));
        assertThat(invoice.getInvoiceNumber()).isEqualTo("INV001");
        assertThat(invoice.getSeller()).isEqualTo("商户");
        assertThat(invoice.getAmount()).isEqualByComparingTo("12.30");
        assertThat(invoice.getDate()).isEqualTo(LocalDate.of(2024, 2, 29));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "01.00", "12.345", "1e6", "", "1,000", "9999999999999999"})
    void rejectsAmbiguousOrNonPositiveAmounts(String amount) {
        assertThatThrownBy(() -> Invoice.parse(VALID.replace("12.30", amount)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsImpossibleFutureDateAndAmbiguousJson() {
        for (String bad : List.of(VALID.replace("2024-02-29", "2023-02-29"),
                VALID.replace("2024-02-29", "2999-01-01"), VALID.replace("INV001", " "),
                VALID.replace("商户", ""), VALID.replace("{", "{\"amount\":12,"),
                VALID + "{}", "{}", "[]", "正文", VALID.replace("\"商户\"", "null"))) {
            assertThatThrownBy(() -> Invoice.parse(bad)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
