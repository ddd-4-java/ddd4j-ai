package io.ddd4j.ai.samples.flow;

import io.ddd4j.ai.extension.flow.service.FlowDefinition;
import io.ddd4j.ai.extension.flow.service.FlowEdge;
import io.ddd4j.ai.extension.flow.service.FlowNodeSpec;
import io.ddd4j.ai.extension.flow.service.FlowNodeType;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.Map;

@SpringBootApplication(proxyBeanMethods = false)
class FlowApplication {

    public static void main(String[] args) throws Exception {
        String question = args.length == 0 ? "发货后如何修改地址？" : String.join(" ", args);
        FlowDefinition flow = FlowDefinition.builder().name("support")
                .node(FlowNodeSpec.builder().id("classify").type(FlowNodeType.LLM)
                        .prompt("用一个词分类客户诉求：{question}").outputKey("category").build())
                .node(FlowNodeSpec.builder().id("respond").type(FlowNodeType.LLM)
                        .prompt("根据分类 {category} 回复客户：{question}").outputKey("reply").build())
                .edge(new FlowEdge("START", "classify"))
                .edge(new FlowEdge("classify", "respond"))
                .edge(new FlowEdge("respond", "END")).build();
        try (ConfigurableApplicationContext context = SpringApplication.run(FlowApplication.class)) {
            FlowSample sample = context.getBean(FlowSample.class);
            Map<String, Object> result = sample.run(flow, Map.of("question", question));
            System.out.println(result.get("category") + " → " + result.get("reply"));
        }
    }
}
