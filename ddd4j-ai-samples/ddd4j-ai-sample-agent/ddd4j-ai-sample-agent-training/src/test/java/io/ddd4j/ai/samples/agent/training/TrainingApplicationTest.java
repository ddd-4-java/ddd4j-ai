package io.ddd4j.ai.samples.agent.training;

import io.agentscope.core.tool.Toolkit;
import io.ddd4j.ai.samples.agent.chat.OrderTools;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TrainingApplicationTest {

    @Test
    void extendedLedgersAreReadOnlyAndIsolatedByRun() throws IOException {
        OrderTools original = TrainingApplication.orderTools("off");
        OrderTools practice = TrainingApplication.orderTools("practice");
        OrderTools evaluation = TrainingApplication.orderTools("evaluation");
        assertThat(original.order("DDD20260101")).contains("未找到");
        assertThat(practice.order("DDD20260101")).contains("预售未发货");
        assertThat(practice.order("DDD20260201")).contains("未找到");
        assertThat(evaluation.order("DDD20260101")).contains("未找到");
        assertThat(evaluation.order("DDD20260201")).contains("已发货");
        assertThat(evaluation.order("DDD20260221")).contains("预售未发货");
        assertThat(evaluation.rules("合肥仓")).contains("到货");
        assertThat(evaluation.order("DDD20260001")).isEqualTo(original.order("DDD20260001"));
        assertThatThrownBy(() -> TrainingApplication.orderTools("other")).isInstanceOf(IllegalArgumentException.class);
    }


    @Test
    void supplementsCannotShadowTheSignedLedger() {
        assertThatThrownBy(() -> new OrderTools(new ClassPathResource("orders.properties")))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("冲突");
    }

    @Test
    void exposesOnlyReadOnlyOrderToolsWithTheTrainingLedger() throws IOException {
        OrderTools orders = new OrderTools();
        TrainingApplication application = new TrainingApplication(orders);
        Toolkit tools = new Toolkit();
        application.register(tools);
        assertThat(tools.getToolNames()).containsExactlyInAnyOrder(
                "query_order", "query_logistics", "search_shipping_policy");
        assertThat(orders.order("DDD20260001")).contains("SF-217");
        assertThat(orders.shipping("SF-217")).contains("南京");
        assertThat(orders.rules("杭州仓")).contains("48");
        assertThat(orders.order("DDD20999999")).contains("未找到");
        assertThat(application.instructions()).contains(OrderTools.INSTRUCTIONS);
        assertThat(application.examples()).isNotEmpty();
    }
}
