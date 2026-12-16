package io.ddd4j.ai.samples.prompt;

import org.springframework.ai.chat.model.ChatModel;
import java.util.Map;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

/** 运行提示词、结构化输出与核查对照。 */
@SpringBootApplication(proxyBeanMethods = false)
public class PromptApplication {

    PromptApplication() {
    }

    /**
     * 运行提示词、结构化输出与核查对照。
     * @param args 模式和可选问题
     */
    public static void main(String[] args) {
        String mode = args.length == 0 ? "template" : args[0];
        String[] settings = "judge".equals(mode) || "fact".equals(mode)
                ? new String[] {"--spring.ai.ollama.chat.options.temperature=0"} : new String[0];
        try (ConfigurableApplicationContext context = SpringApplication.run(PromptApplication.class, settings)) {
            String input = args.length > 1 ? args[1] : Map.of("hotel", "请推荐有游泳池且不超过 500 元的酒店。",
                    "summary", "归纳仓库规则", "fact", "E-21 在 24 小时内发货。", "judge", "E-21 的发货时效为 24 小时")
                    .getOrDefault(mode, "订单 E-21 付款后多久发货？");
            System.out.println(new PromptExamples(context.getBean(ChatModel.class)).run(mode, input));
        }
    }
}
