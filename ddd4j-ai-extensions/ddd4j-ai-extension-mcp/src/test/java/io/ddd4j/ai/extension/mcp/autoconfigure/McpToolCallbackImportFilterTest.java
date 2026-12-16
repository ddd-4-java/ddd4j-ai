package io.ddd4j.ai.extension.mcp.autoconfigure;

import org.junit.jupiter.api.Test;
import org.springframework.ai.mcp.client.common.autoconfigure.McpClientAutoConfiguration;
import org.springframework.ai.mcp.client.common.autoconfigure.McpToolCallbackAutoConfiguration;
import tools.jackson.databind.node.ObjectNode;

import java.lang.reflect.Type;

import static org.assertj.core.api.Assertions.assertThat;

/** 只模拟探测所需的类和方法签名，实际装配由 Starter 往返测试覆盖。 */
class McpToolCallbackImportFilterTest {

    private static final String[] CANDIDATES = {null, McpClientAutoConfiguration.class.getName(),
            McpToolCallbackAutoConfiguration.class.getName(), McpAutoConfiguration.class.getName()};

    @Test
    void keepsNativeConfigurationWhenJackson3SchemaIsAvailable() {
        assertThat(match(true, true)).containsExactly(true, true, true, true);
    }

    @Test
    void jacksonModuleAloneCannotMakeAnOldGeneratorCompatible() {
        assertThat(match(false, true)).containsExactly(true, true, false, true);
    }

    @Test
    void missingSwaggerModuleOnlyExcludesNativeMcpCallbacks() {
        assertThat(match(true, false)).containsExactly(true, true, false, true);
    }

    private boolean[] match(boolean jackson3, boolean swagger) {
        McpToolCallbackImportFilter filter = new McpToolCallbackImportFilter();
        filter.setBeanClassLoader(new ClassLoader(getClass().getClassLoader()) {
            @Override
            public Class<?> loadClass(String name) throws ClassNotFoundException {
                if ("com.github.victools.jsonschema.module.jackson.JacksonSchemaModule".equals(name)) {
                    return Jackson3Generator.class;
                }
                if (jackson3 && "com.github.victools.jsonschema.generator.SchemaGenerator".equals(name)) {
                    return Jackson3Generator.class;
                }
                if (!swagger && "com.github.victools.jsonschema.module.swagger2.Swagger2Module".equals(name)) {
                    throw new ClassNotFoundException(name);
                }
                return super.loadClass(name);
            }
        });
        return filter.match(CANDIDATES, null);
    }

    interface Jackson3Generator {
        ObjectNode generateSchema(Type type, Type... parameters);
    }
}
