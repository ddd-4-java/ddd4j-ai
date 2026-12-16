package io.ddd4j.ai.samples.agent;

import io.agentscope.harness.agent.HarnessAgent;
import io.ddd4j.ai.extension.agent.agent.AgentScopeAgentAdapter;
import io.ddd4j.ai.extension.agent.service.AgentResult;
import io.ddd4j.ai.extension.agent.service.AgentTask;
import java.util.Map;
import java.util.UUID;
import reactor.core.publisher.Mono;

/**
 * agent 智能体组件使用示例（Agentscope 域模型）：装配好的 HarnessAgent 可直接注入，
 * 也可由业务自行用 {@code HarnessAgent.builder()} 构造定制智能体。
 *
 * <p>本地入口使用离线模型。接入真实模型时，业务服务引入 {@code ddd4j-ai-extension-agent}，并配置
 * {@code ddd4j.ai.agent.api-key} + {@code ddd4j.ai.agent.model-name}（OpenAI 兼容协议，
 * 或业务侧注入 {@code io.agentscope.core.model.Model} Bean）。
 *
 * @author ddd4j
 */
public class AgentSample {

    private final String session = UUID.randomUUID().toString();
    private final AgentScopeAgentAdapter agentService;

    /**
     * 构造 AgentSample。
     *
     * @param harnessAgent 智能体执行器
     */
    public AgentSample(HarnessAgent harnessAgent) {
        this.agentService = new AgentScopeAgentAdapter(harnessAgent);
    }

    /**
     * 同步执行：返回最终回答文本。
     *
     * @param instruction 指令内容
     * @return 最终回答文本
     */
    public String run(String instruction) {
        return agentService.execute(new AgentTask(instruction, Map.of(), session)).output();
    }

    /**
     * 异步执行：返回响应式回答。
     *
     * @param instruction 指令内容
     * @return 响应式回答流
     */
    public Mono<String> runAsync(String instruction) {
        return agentService.executeAsync(new AgentTask(instruction, Map.of(), session)).map(AgentResult::output);
    }
}
