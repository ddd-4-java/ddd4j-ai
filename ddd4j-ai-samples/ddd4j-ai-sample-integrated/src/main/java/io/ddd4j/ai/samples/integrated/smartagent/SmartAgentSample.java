package io.ddd4j.ai.samples.integrated.smartagent;

import io.ddd4j.ai.extension.agent.agent.AgentScopeAgentAdapter;
import io.ddd4j.ai.extension.agent.service.AgentResult;
import io.ddd4j.ai.extension.agent.service.AgentTask;
import io.ddd4j.ai.extension.mcp.service.McpToolProvider;
import io.ddd4j.ai.extension.rag.service.RagService;
import io.ddd4j.ai.extension.document.Document;
import io.ddd4j.ai.extension.document.DocumentReader;
import io.agentscope.harness.agent.HarnessAgent;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * 场景 3：智能体结合文档和检索增强回答。
 * <p>
 * 另提供 MCP 工具发现入口，列出的工具不会自动授权给模型。
 */
@Component
public class SmartAgentSample {

    private final AgentScopeAgentAdapter agentService;
    private final McpToolProvider mcpToolProvider;
    private final RagService ragService;
    private final DocumentReader documentReader;

    /**
     * 构造 SmartAgentSample。
     *
     * @param harnessAgent 智能体执行器
     * @param mcpToolProvider MCP 工具提供者
     * @param ragService RAG 检索服务
     * @param documentReader 文档读取服务
     */
    public SmartAgentSample(HarnessAgent harnessAgent, McpToolProvider mcpToolProvider,
                            RagService ragService, DocumentReader documentReader) {
        this.agentService = new AgentScopeAgentAdapter(harnessAgent);
        this.mcpToolProvider = mcpToolProvider;
        this.ragService = ragService;
        this.documentReader = documentReader;
    }

    /**
     * 使用 Ddd4j 的同步适配器执行任务。
     *
     * @param instruction 指令内容
     * @return 最终回答文本
     */
    public String run(String instruction) {
        return agentService.execute(AgentTask.of(instruction)).output();
    }

    /**
     * 带知识库的智能体：先生成检索增强回答，再让智能体复核。
     *
     * @param question 用户提问内容
     * @return 文本结果
     */
    public String runWithKnowledge(String question) {
        String context = ragService.query(question);
        String augmented = "待核对的检索增强回答：\n" + context + "\n\n问题：" + question;
        return run(augmented);
    }

    /**
     * 文档理解 + 智能体：读取文档内容作为上下文，让智能体分析。
     *
     * @param file 文件
     * @return 文本结果
     * @throws Exception 执行过程中出现异常时抛出
     */
    public String analyzeDocument(File file) throws Exception {
        Document doc = documentReader.read(file);
        String instruction = "请分析以下文档内容：\n\n" + doc.fullMarkdown()
                + "\n\n请给出文档摘要、关键信息和建议。";
        return run(instruction);
    }

    /**
     * 列出当前可用的 MCP 工具（供前端展示或调试）。
     *
     * @return 结果列表
     */
    public List<Map<String, Object>> availableTools() {
        return mcpToolProvider.availableTools().stream()
                .map(t -> Map.<String, Object>of(
                        "name", t.name(),
                        "description", t.description(),
                        "parameters", t.parameters()))
                .toList();
    }

    /**
     * 异步执行（Mono 语义）。
     *
     * @param instruction 指令内容
     * @return 响应式回答流
     */
    public Mono<String> runAsync(String instruction) {
        return agentService.executeAsync(AgentTask.of(instruction)).map(AgentResult::output);
    }
}
