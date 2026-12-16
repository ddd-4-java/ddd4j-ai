package io.ddd4j.ai.samples.mcp;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

import java.util.Set;

/** 保持原生回调的上下文和元数据，只在远程调用成功后登记名称。 */
final class TrackedCallback implements ToolCallback {

    private final ToolCallback delegate;
    private final Set<String> calls;

    TrackedCallback(ToolCallback delegate, Set<String> calls) {
        this.delegate = delegate;
        this.calls = calls;
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return delegate.getToolDefinition();
    }

    @Override
    public ToolMetadata getToolMetadata() {
        return delegate.getToolMetadata();
    }

    @Override
    public String call(String input) {
        String output = delegate.call(input);
        calls.add(getToolDefinition().name());
        return output;
    }

    @Override
    public String call(String input, ToolContext context) {
        String output = delegate.call(input, context);
        calls.add(getToolDefinition().name());
        return output;
    }
}
