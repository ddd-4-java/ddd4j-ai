package io.ddd4j.ai.samples.mcp;

import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.modern.server.transport.HttpServletMcpTransport;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;

/** SDK 管理 Modern JSON-RPC 请求，嵌入式 Servlet 容器负责 HTTP。 */
@SpringBootApplication(proxyBeanMethods = false)
public class McpServerApplication {

    McpServerApplication() {
    }

    /**
     * 启动本机订单工具服务。
     * @param args Spring Boot 启动参数
     */
    public static void main(String[] args) {
        SpringApplication.run(McpServerApplication.class, args);
    }

    @Bean(destroyMethod = "closeGracefully")
    McpServer server() {
        return McpServer.builder().serverInfo(Implementation.builder("local", "1.0").build())
                .feature(ToolsFeature.ofSync(new OrderTools())).build();
    }

    @Bean
    ServletRegistrationBean<HttpServletMcpTransport> mcpServlet(McpServer server) {
        HttpServletMcpTransport transport = HttpServletMcpTransport.builder(server)
                .endpoint("/mcp").maxRequestSize(65536).build();
        ServletRegistrationBean<HttpServletMcpTransport> servlet = new ServletRegistrationBean<>(transport, "/mcp");
        servlet.setAsyncSupported(true);
        return servlet;
    }
}
