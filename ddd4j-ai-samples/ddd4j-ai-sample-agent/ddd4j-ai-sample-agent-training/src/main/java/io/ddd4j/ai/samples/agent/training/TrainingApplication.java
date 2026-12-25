package io.ddd4j.ai.samples.agent.training;

import io.agentscope.core.tool.Toolkit;
import io.ddd4j.ai.samples.agent.chat.OrderTools;
import io.ddd4j.ai.samples.agent.web.Assistant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.List;

/** 仅提供订单客服推理。离线训练进程通过回环地址调用与 Chat 相同的会话和工具。 */
@SpringBootApplication(scanBasePackages = "io.ddd4j.ai.samples.agent", proxyBeanMethods = false)
class TrainingApplication implements Assistant {
    private final OrderTools orders;

    @Value("${sample.study:off}")
    private String study = "off";

    @Bean
    static OrderTools orderTools(@Value("${sample.study:off}") String mode) throws IOException {
        if ("off".equals(mode)) {
            return new OrderTools();
        }
        if ("practice".equals(mode) || "evaluation".equals(mode)) {
            return new OrderTools(new ClassPathResource("orders-" + mode + ".properties"));
        }
        throw new IllegalArgumentException("不支持的订单演练模式");
    }

    TrainingApplication(OrderTools orders) {
        this.orders = orders;
    }

    public static void main(String[] args) {
        SpringApplication.run(TrainingApplication.class, args);
    }

    @Override
    public String title() {
        return "订单客服训练与回放";
    }

    @Override
    public String instructions() {
        String scope = "off".equals(study) ? "每次只调用一个工具，不能重复调用。"
                : "每次只调用一个工具，不重复调用相同参数。多个编号按给定顺序分别查，逐项对应回答。"
                + "只问发货状态和物流号时只查订单。预售未发货时查仓库规则，说明起算条件和时限。";
        return OrderTools.INSTRUCTIONS
                + "已有物流号时只查物流。只问仓库规则时只查规则。未查到订单时停止查询并请顾客核对编号。"
                + scope + "用简短中文答复，保留物流号、所在地点和规则中的小时数。";
    }

    @Override
    public List<String> examples() {
        return List.of("查一下订单 DDD20260001 的物流和发货时效。", "帮忙看一下我的订单。", "杭州仓多久能发货？");
    }

    @Override
    public void register(Toolkit toolkit) {
        toolkit.registerTool(orders);
    }
}
