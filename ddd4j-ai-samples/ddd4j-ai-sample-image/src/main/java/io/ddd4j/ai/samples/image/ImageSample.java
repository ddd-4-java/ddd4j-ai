package io.ddd4j.ai.samples.image;

import org.springframework.ai.image.Image;
import org.springframework.ai.image.ImageModel;
import org.springframework.ai.image.ImagePrompt;
import org.springframework.ai.image.ImageResponse;
import org.springframework.util.StringUtils;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;

/** 将一条文字描述提交给 Spring AI 图像模型，校验并保存一张 PNG。 */
public final class ImageSample {

    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private final ImageModel model;

    /**
     * 绑定应用选定的图像生成模型。
     *
     * @param model 返回 Base64 PNG 的模型
     */
    public ImageSample(ImageModel model) {
        this.model = model;
    }

    /**
     * 生成单张图片，已有目标文件会在请求前被拒绝。
     *
     * @param prompt 图片描述
     * @param output 目标 PNG 的新路径
     * @return 新创建的文件路径
     * @throws IOException 保存文件失败
     */
    public Path generate(String prompt, Path output) throws IOException {
        if (!StringUtils.hasText(prompt) || prompt.length() > 4096) {
            throw new IllegalArgumentException("请输入 1 到 4096 个字符的图像描述");
        }
        if (!output.toString().toLowerCase(Locale.ROOT).endsWith(".png")
                || !Files.notExists(output, LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(output.toAbsolutePath().getParent())
                || !Files.isWritable(output.toAbsolutePath().getParent())) {
            throw new IllegalArgumentException("请在可写目录下指定尚不存在的 PNG 文件");
        }
        ImageResponse response;
        try {
            response = model.call(new ImagePrompt(prompt));
        } catch (RuntimeException ex) {
            // 网关可能在错误正文中回显鉴权信息、原始提示词或图片数据。
            throw new IllegalStateException("图像生成请求失败，检查模型、服务连接与授权。错误类型 "
                    + ex.getClass().getSimpleName());
        }
        if (Objects.isNull(response) || response.getResults().size() != 1 || Objects.isNull(response.getResult())) {
            throw new IllegalStateException("服务没有返回单张图片");
        }
        Image result = response.getResult().getOutput();
        if (Objects.isNull(result) || !StringUtils.hasText(result.getB64Json())) {
            throw new IllegalStateException("未收到 b64_json 图片，拒绝下载模型返回的 URL");
        }
        byte[] png = decodePng(result.getB64Json());
        return Files.write(output, png, StandardOpenOption.CREATE_NEW);
    }

    private static byte[] decodePng(String base64) {
        if (base64.length() > ((MAX_BYTES + 2) / 3) * 4) {
            throw new IllegalStateException("图片超过 16 MiB");
        }
        ImageReader reader = ImageIO.getImageReadersByFormatName("PNG").next();
        try {
            byte[] bytes = Base64.getDecoder().decode(base64);
            if (bytes.length > MAX_BYTES) {
                throw new IllegalStateException("图片超过 16 MiB");
            }
            try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                reader.setInput(input, true, true);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > 16_000_000L) {
                    throw new IllegalStateException("图片超过 1600 万像素");
                }
                reader.read(0).flush();
                return bytes;
            }
        } catch (IOException | IllegalArgumentException ex) {
            throw new IllegalStateException("服务未返回有效的 Base64 PNG");
        } finally {
            reader.dispose();
        }
    }
}
