package io.ddd4j.ai.samples.vision;

import io.ddd4j.ai.extension.ocr.service.VisionOcrService;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;

/** 使用 Ollama 图文模型完成图片描述、问答、推理和多图对比。 */
@SpringBootApplication(proxyBeanMethods = false)
public class VisionApplication {

    /** 创建 Spring Boot 配置入口。 */
    public VisionApplication() {
    }

    private static final String USAGE = "用法 describe 图片 | ask 图片 问题 | reason 图片 问题 | compare 图片1 图片2 [图片3 图片4]";

    /**
     * 运行一次视觉任务并释放应用上下文。
     *
     * @param args 任务名称、图片路径和按任务要求提供的问题或其他图片
     * @throws IOException 图片无法读取或解码
     */
    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            throw new IllegalArgumentException(USAGE);
        }
        try (ConfigurableApplicationContext context = SpringApplication.run(VisionApplication.class)) {
            VisionOcrService service = new VisionOcrService(context.getBean(ChatModel.class));
            System.out.println(execute(service, args));
        }
    }

    static String execute(VisionOcrService service, String... args) throws IOException {
        if (args.length == 2 && "describe".equals(args[0])) {
            return service.ask("描述图像中的主体、位置和环境，不猜测看不清的细节。", Path.of(args[1]));
        }
        if (args.length >= 3 && args.length <= 5 && "compare".equals(args[0])) {
            Path[] images = Arrays.stream(args, 1, args.length).map(Path::of).toArray(Path[]::new);
            return service.ask("按输入顺序给图片编号，对比共同点和差异。每个判断都注明图号及可见证据。", images);
        }
        if (args.length == 3 && StringUtils.hasText(args[2])) {
            if ("ask".equals(args[0])) {
                return service.ask(args[2], Path.of(args[1]));
            }
            if ("reason".equals(args[0])) {
                return service.ask("依据画面回答，给出结论和简短的可见证据。证据不足时明确说明。问题：" + args[2],
                        Path.of(args[1]));
            }
        }
        throw new IllegalArgumentException(USAGE);
    }
}
