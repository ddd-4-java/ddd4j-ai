package io.ddd4j.ai.extension.mcp.autoconfigure;

import io.ddd4j.ai.extension.mcp.service.McpToolProvider;
import io.ddd4j.ai.extension.mcp.service.impl.SpringAiMcpToolProvider;
import io.modelcontextprotocol.client.McpAsyncClient;
import io.modelcontextprotocol.client.McpSyncClient;
import org.springframework.ai.mcp.DefaultMcpToolNamePrefixGenerator;
import org.springframework.ai.mcp.McpToolFilter;
import org.springframework.ai.mcp.McpToolNamePrefixGenerator;
import org.springframework.ai.mcp.client.common.autoconfigure.McpClientAutoConfiguration;
import org.springframework.ai.mcp.client.common.autoconfigure.McpClientModernAutoConfiguration;
import org.springframework.ai.mcp.client.common.autoconfigure.McpToolCallbackAutoConfiguration;
import org.springframework.ai.mcp.modern.client.AsyncModernMcpConnection;
import org.springframework.ai.mcp.modern.client.McpModernToolFilter;
import org.springframework.ai.mcp.modern.client.McpModernToolNamePrefixGenerator;
import org.springframework.ai.mcp.modern.client.SyncModernMcpConnection;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.AnyNestedCondition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.ResolvableType;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 从 Spring AI Starter 的客户端列表和应用单独注册的客户端装配 MCP 工具端口。
 *
 * @author ddd4j
 */
@AutoConfiguration(after = {McpClientAutoConfiguration.class, McpClientModernAutoConfiguration.class,
        McpToolCallbackAutoConfiguration.class})
@ConditionalOnClass({McpSyncClient.class, SyncModernMcpConnection.class})
@ConditionalOnProperty(name = {"ddd4j.ai.mcp.enabled", "spring.ai.mcp.client.enabled"},
        havingValue = "true", matchIfMissing = true)
public class McpAutoConfiguration {

    /** 创建 MCP 自动配置。 */
    public McpAutoConfiguration() {
    }

    @Bean
    @Conditional(HasMcpClients.class)
    @ConditionalOnMissingBean(McpToolProvider.class)
    McpToolProvider mcpToolProvider(ListableBeanFactory beans) {
        List<Object> clients = new ArrayList<>();
        addClients(beans, McpSyncClient.class, clients);
        addClients(beans, McpAsyncClient.class, clients);
        int legacyCount = clients.size();
        addClients(beans, SyncModernMcpConnection.class, clients);
        addClients(beans, AsyncModernMcpConnection.class, clients);
        McpToolFilter legacyFilter = beans.getBeanProvider(McpToolFilter.class).getIfAvailable();
        McpModernToolFilter modernFilter = beans.getBeanProvider(McpModernToolFilter.class).getIfAvailable();
        // 原生回调退让后，仍须防止 Legacy 的可见性限制在 Modern 连接上被静默绕过。
        if (clients.size() > legacyCount && Objects.nonNull(legacyFilter) && Objects.isNull(modernFilter)) {
            throw new IllegalStateException("McpToolFilter 仅适用于 Legacy 连接，请为 Modern 连接配置 McpModernToolFilter");
        }
        return new SpringAiMcpToolProvider(clients,
                Objects.requireNonNullElse(legacyFilter, (info, tool) -> true),
                beans.getBeanProvider(McpToolNamePrefixGenerator.class)
                        .getIfAvailable(DefaultMcpToolNamePrefixGenerator::new),
                Objects.requireNonNullElseGet(modernFilter, McpModernToolFilter::acceptAll),
                beans.getBeanProvider(McpModernToolNamePrefixGenerator.class)
                        .getIfAvailable(McpModernToolNamePrefixGenerator::connectionPrefix));
    }

    private static <T> void addClients(ListableBeanFactory beans, Class<T> type, List<Object> clients) {
        beans.getBeanProvider(type).orderedStream().forEach(clients::add);
        ResolvableType listType = ResolvableType.forClassWithGenerics(List.class, type);
        beans.<List<T>>getBeanProvider(listType).orderedStream().forEach(clients::addAll);
    }

    static class HasMcpClients extends AnyNestedCondition {

        HasMcpClients() {
            super(ConfigurationPhase.REGISTER_BEAN);
        }

        @ConditionalOnBean(value = McpSyncClient.class, parameterizedContainer = List.class)
        static class Sync {
        }

        @ConditionalOnBean(value = McpAsyncClient.class, parameterizedContainer = List.class)
        static class Async {
        }

        @ConditionalOnBean(value = SyncModernMcpConnection.class, parameterizedContainer = List.class)
        static class ModernSync {
        }

        @ConditionalOnBean(value = AsyncModernMcpConnection.class, parameterizedContainer = List.class)
        static class ModernAsync {
        }
    }
}
