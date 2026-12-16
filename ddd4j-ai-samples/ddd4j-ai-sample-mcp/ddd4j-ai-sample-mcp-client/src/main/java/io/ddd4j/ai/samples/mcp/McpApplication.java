package io.ddd4j.ai.samples.mcp;

import io.ddd4j.ai.extension.mcp.service.ToolDefinition;
import org.springframework.ai.util.JsonHelper;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.Map;

/** 发现、查看 Schema 和按完整工具名调用。单条消息仍执行 local_echo。 */
@SpringBootApplication(proxyBeanMethods = false)
class McpApplication {

    public static void main(String[] args) throws Exception {
        try (ConfigurableApplicationContext context = SpringApplication.run(McpApplication.class)) {
            McpSample sample = context.getBean(McpSample.class);
            JsonHelper json = new JsonHelper();
            if (args.length == 1 && "list".equals(args[0])) {
                for (ToolDefinition tool : sample.availableTools()) {
                    System.out.println(tool.name() + " " + tool.description());
                }
            } else if (args.length == 2 && "schema".equals(args[0])) {
                System.out.println(json.toJson(sample.definition(args[1]).parameters()));
            } else if (args.length == 3 && "call".equals(args[0])) {
                System.out.println(sample.invoke(args[1], json.fromJsonToMap(args[2])));
            } else if (args.length <= 1) {
                System.out.println("local_echo " + json.toJson(sample.definition("local_echo").parameters()));
                System.out.println(sample.invoke("local_echo", Map.of("message", args.length == 0 ? "你好" : args[0])));
            } else {
                throw new IllegalArgumentException("用法 list | schema 工具名 | call 工具名 JSON | 消息");
            }
        }
    }
}
