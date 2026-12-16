package io.ddd4j.ai.extension.mcp.autoconfigure;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.BeanClassLoaderAware;
import org.springframework.boot.autoconfigure.AutoConfigurationImportFilter;
import org.springframework.boot.autoconfigure.AutoConfigurationMetadata;
import org.springframework.util.ClassUtils;

import java.lang.reflect.Type;

/**
 * 在 Boot 导入配置时隔离与当前 Schema 依赖不兼容的 Spring AI 原生 MCP 回调。
 * 保留 MCP 客户端、Ddd4j 工具端口及业务自行声明的工具。
 *
 * @author ddd4j
 */
@Slf4j
public final class McpToolCallbackImportFilter implements AutoConfigurationImportFilter, BeanClassLoaderAware {

    private static final String NATIVE_CALLBACKS =
            "org.springframework.ai.mcp.client.common.autoconfigure.McpToolCallbackAutoConfiguration";

    private ClassLoader classLoader = McpToolCallbackImportFilter.class.getClassLoader();

    /** 由 Spring Boot 通过 spring.factories 创建。 */
    public McpToolCallbackImportFilter() {
    }

    @Override
    public void setBeanClassLoader(ClassLoader classLoader) {
        this.classLoader = classLoader;
    }

    @Override
    public boolean[] match(String[] autoConfigurationClasses, AutoConfigurationMetadata metadata) {
        boolean[] matches = new boolean[autoConfigurationClasses.length];
        for (int i = 0; i < autoConfigurationClasses.length; i++) {
            // 前面的过滤器可能已将候选项置空。只处理原生回调配置。
            matches[i] = !NATIVE_CALLBACKS.equals(autoConfigurationClasses[i]) || supportsNativeCallbacks();
        }
        return matches;
    }

    private boolean supportsNativeCallbacks() {
        // 2.x 保留 AgentScope 的 Jackson 2 路径。仅引入 MCP 也可能通过共享 BOM 解析到 victools 4。
        if (ClassUtils.isPresent("io.agentscope.core.util.JsonSchemaUtils", classLoader)) {
            log.debug("检测到 AgentScope 的 Schema 工具类，跳过 {}", NATIVE_CALLBACKS);
            return false;
        }
        // 混用不同版本的 module-jackson 和 generator 时，模块存在也无法保证返回类型兼容。
        // loadClass 不触发 Spring AI JsonSchemaUtils 的静态初始化。
        try {
            classLoader.loadClass("com.github.victools.jsonschema.module.jackson.JacksonSchemaModule");
            classLoader.loadClass("com.github.victools.jsonschema.module.swagger2.Swagger2Module");
            Class<?> generator = classLoader.loadClass("com.github.victools.jsonschema.generator.SchemaGenerator");
            Class<?> result = generator.getMethod("generateSchema", Type.class, Type[].class).getReturnType();
            return result.equals(classLoader.loadClass("tools.jackson.databind.node.ObjectNode"));
        } catch (ClassNotFoundException | NoSuchMethodException | LinkageError ex) {
            log.debug("缺少兼容的 victools Schema 接口，跳过 {}，原因 {}", NATIVE_CALLBACKS, ex.toString());
            return false;
        }
    }
}
