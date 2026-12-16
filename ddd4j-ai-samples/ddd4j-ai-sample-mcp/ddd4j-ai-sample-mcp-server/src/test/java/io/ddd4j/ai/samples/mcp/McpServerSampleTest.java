package io.ddd4j.ai.samples.mcp;

import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class McpServerSampleTest {

    @Test
    void discoversAndCallsToolsOverHttpAndRejectsUnknownOrders() {
        try (ConfigurableApplicationContext context = SpringApplication.run(McpServerApplication.class,
                "--server.port=0", "--server.address=127.0.0.1")) {
            String endpoint = "http://127.0.0.1:" + context.getEnvironment().getRequiredProperty("local.server.port") + "/mcp";
            McpSyncClient client = McpClient.sync(HttpClientMcpTransport.builder(endpoint).build()).build();
            assertThat(client.listTools().list().tools()).extracting(Tool::name)
                    .containsExactlyInAnyOrder("order", "inventory", "logistics", "echo");
            assertThat(call(client, "order", "orderId", "ORD-1001").content().toString()).contains("SKU-101");
            assertThat(call(client, "inventory", "sku", "SKU-101").content().toString()).contains("24");
            assertThat(call(client, "logistics", "orderId", "ORD-1001").content().toString()).contains("SF-7001");
            assertThat(call(client, "echo", "message", "订单-7").content().toString()).contains("订单-7");
            assertThat(call(client, "order", "orderId", "ORD-9999").isError()).isTrue();
            assertThat(call(client, "order", "orderId", "wrong").isError()).isTrue();
        }
    }

    private static CallToolResult call(McpSyncClient client, String name, String field, String value) {
        return client.tool(name).arguments(Map.of(field, value)).call();
    }
}
