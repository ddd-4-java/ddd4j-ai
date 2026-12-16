package io.ddd4j.ai.extension.flow.service.impl;

import java.util.List;
import java.util.Map;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.NodeOutput;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.harness.agent.HarnessAgent;
import io.ddd4j.ai.extension.agent.agent.AgentScopeAgentAdapter;
import io.ddd4j.ai.extension.agent.service.AgentService;
import io.ddd4j.ai.extension.chat.service.ChatService;
import io.ddd4j.ai.extension.chat.service.impl.ChatClientAdapter;
import io.ddd4j.ai.extension.flow.service.FlowDefinition;
import io.ddd4j.ai.extension.flow.service.FlowEdge;
import io.ddd4j.ai.extension.flow.service.FlowNodeSpec;
import io.ddd4j.ai.extension.flow.service.FlowNodeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link GraphFlowService} 单元测试：真实 StateGraph 执行（fake 对话 + mock 工具，无需 Docker）。
 *
 * @author ddd4j
 */
class GraphFlowServiceTest {

    private ChatService chatService;
    private ToolCallback upperTool;

    private static FlowNodeSpec llm(String id, String prompt, String outputKey) {
        return FlowNodeSpec.builder()
                .id(id)
                .type(FlowNodeType.LLM)
                .prompt(prompt)
                .outputKey(outputKey)
                .build();
    }

    @BeforeEach
    void setUp() {
        chatService = mock(ChatService.class);
        upperTool = mock(ToolCallback.class);
        when(upperTool.getToolDefinition()).thenReturn(ToolDefinition.builder()
                .name("upper")
                .description("upper")
                .inputSchema("{}")
                .build());
        when(upperTool.call(anyString())).thenAnswer(inv -> inv.getArgument(0).toString().toUpperCase());
    }

    @Test
    void llmNodeRunsWithDefaultChatAdapterWithoutMemory() throws Exception {
        ChatModel model = prompt -> {
            String output = "回答 " + prompt.getUserMessage().getText();
            return new ChatResponse(List.of(new Generation(new AssistantMessage(output))));
        };
        ChatService adapter = new ChatClientAdapter(ChatClient.create(model), null, null);
        GraphFlowService service = new GraphFlowService(adapter, List.of());
        FlowDefinition flow = FlowDefinition.builder()
                .name("single-turn")
                .node(llm("ask", "介绍 {topic}", "answer"))
                .edge(new FlowEdge("START", "ask"))
                .edge(new FlowEdge("ask", "END"))
                .build();

        Map<String, Object> state = service.run(service.compile(flow), Map.of("topic", "DDD"));

        assertThat(state).containsEntry("answer", "回答 介绍 DDD");
    }

    @Test
    void llmChain_writesEachNodeOutputToState() throws Exception {
        when(chatService.chat(anyString())).thenReturn("first", "second");
        FlowDefinition definition = FlowDefinition.builder()
                .name("chain")
                .node(llm("a", "do A", "a_out"))
                .node(llm("b", "do B", "b_out"))
                .edge(new FlowEdge("START", "a"))
                .edge(new FlowEdge("a", "b"))
                .edge(new FlowEdge("b", "END"))
                .build();
        GraphFlowService service = new GraphFlowService(chatService, List.of());

        CompiledGraph graph = service.compile(definition);
        Map<String, Object> state = service.run(graph, Map.of());

        assertThat(state).containsEntry("a_out", "first").containsEntry("b_out", "second");
    }

    @Test
    void llmNode_promptPlaceholdersReplacedByState() throws Exception {
        when(chatService.chat(anyString())).thenReturn("generated");
        FlowDefinition definition = FlowDefinition.builder()
                .name("placeholder")
                .node(llm("a", "写关于 {topic} 的文章", "a_out"))
                .edge(new FlowEdge("START", "a"))
                .edge(new FlowEdge("a", "END"))
                .build();
        GraphFlowService service = new GraphFlowService(chatService, List.of());

        service.run(service.compile(definition), Map.of("topic", "DDD"));

        verify(chatService).chat("写关于 DDD 的文章");
    }

    @Test
    void toolNode_executesToolCallbackWithStateValue() throws Exception {
        when(chatService.chat(anyString())).thenReturn("hello");
        FlowDefinition definition = FlowDefinition.builder()
                .name("tool")
                .node(llm("a", "produce text", "text"))
                .node(FlowNodeSpec.builder()
                        .id("t")
                        .type(FlowNodeType.TOOL)
                        .toolName("upper")
                        .inputKey("text")
                        .outputKey("upper_out")
                        .build())
                .edge(new FlowEdge("START", "a"))
                .edge(new FlowEdge("a", "t"))
                .edge(new FlowEdge("t", "END"))
                .build();
        GraphFlowService service = new GraphFlowService(chatService, List.of(upperTool));

        Map<String, Object> state = service.run(service.compile(definition), Map.of());

        assertThat(state).containsEntry("upper_out", "HELLO");
        verify(upperTool).call("hello");
    }

    @Test
    void branchNode_routesByStateValue() throws Exception {
        when(chatService.chat(anyString())).thenReturn("probe", "on x", "on y");
        FlowDefinition definition = FlowDefinition.builder()
                .name("branch")
                .node(llm("a", "probe", "a_out"))
                .node(FlowNodeSpec.builder()
                        .id("branch")
                        .type(FlowNodeType.BRANCH)
                        .inputKey("route")
                        .branches(Map.of("x", "xNode", "y", "yNode"))
                        .build())
                .node(llm("xNode", "exec x", "x_out"))
                .node(llm("yNode", "exec y", "y_out"))
                .edge(new FlowEdge("START", "a"))
                .edge(new FlowEdge("a", "branch"))
                .edge(new FlowEdge("xNode", "END"))
                .edge(new FlowEdge("yNode", "END"))
                .build();
        GraphFlowService service = new GraphFlowService(chatService, List.of());

        Map<String, Object> state = service.run(service.compile(definition), Map.of("route", "x"));

        assertThat(state).containsEntry("x_out", "on x").doesNotContainKey("y_out");
        verify(chatService, never()).chat("exec y");
    }

    @Test
    void agentNode_executesAgentService() throws Exception {
        io.ddd4j.ai.extension.agent.service.AgentService agentService =
                org.mockito.Mockito.mock(io.ddd4j.ai.extension.agent.service.AgentService.class);
        org.mockito.Mockito.when(agentService.execute(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new io.ddd4j.ai.extension.agent.service.AgentResult(
                        "agent final answer", List.of(), null));
        // Mockito mock 不执行接口 default 方法：AGENT 节点已改走 executeAsync，
        // 若不一并 stub，未 stub 的方法会返回 null（而非命中接口 default）。
        org.mockito.Mockito.when(agentService.executeAsync(org.mockito.ArgumentMatchers.any()))
                .thenReturn(reactor.core.publisher.Mono.just(
                        new io.ddd4j.ai.extension.agent.service.AgentResult(
                                "agent final answer", List.of(), null)));
        GraphFlowService service = new GraphFlowService(chatService, List.of(), agentService);

        FlowDefinition definition = FlowDefinition.builder()
                .name("agent-flow")
                .node(FlowNodeSpec.builder()
                        .id("a").type(FlowNodeType.AGENT)
                        .prompt("研究 {topic}").outputKey("agent_out")
                        .build())
                .edge(new FlowEdge("START", "a"))
                .edge(new FlowEdge("a", "END"))
                .build();

        Map<String, Object> state = service.run(service.compile(definition), Map.of("topic", "AI"));

        assertThat(state).containsEntry("agent_out", "agent final answer");
    }

    @Test
    void branchNode_unknownValueFails() throws Exception {
        when(chatService.chat(anyString())).thenReturn("probe");
        FlowDefinition definition = FlowDefinition.builder()
                .name("branch-miss")
                .node(llm("a", "probe", "a_out"))
                .node(FlowNodeSpec.builder()
                        .id("branch")
                        .type(FlowNodeType.BRANCH)
                        .inputKey("route")
                        .branches(Map.of("x", "xNode"))
                        .build())
                .node(llm("xNode", "exec x", "x_out"))
                .edge(new FlowEdge("START", "a"))
                .edge(new FlowEdge("a", "branch"))
                .edge(new FlowEdge("xNode", "END"))
                .build();
        GraphFlowService service = new GraphFlowService(chatService, List.of());

        CompiledGraph graph = service.compile(definition);

        assertThatThrownBy(() -> service.run(graph, Map.of("route", "nope")))
                .isInstanceOf(RuntimeException.class);
    }

    /**
     * 回归锚点：AGENT 节点 + 内部会真正阻塞的智能体（真实 {@code AgentScopeAgentAdapter}，
     * 其 {@code execute()} 内部 {@code .block()}），在 Reactor 非阻塞线程上订阅整个 flow。
     *
     * <p><b>修复前此处必抛</b> {@code block()/blockFirst()/blockLast() are blocking, which is
     * not supported in thread parallel-N}（见 spec 2026-09-11-agent-blocking-call-remediation-design
     * §2 F2 的判别实验）。本用例精确复现该失败条件：若它变绿，说明 AGENT 节点已不再阻塞。
     *
     * <p>注意：必须给 agent 调用**注入延迟**——瞬时完成时 Reactor 不做 NonBlocking 检查，
     * 会给出骗人的绿灯。
     */
    @Test
    void agentNode_withBlockingAgentService_subscribedOnNonBlockingThread_succeeds() throws Exception {
        HarnessAgent harness = mock(HarnessAgent.class);
        when(harness.call(any(Msg.class), any(RuntimeContext.class)))
                .thenReturn(reactor.core.publisher.Mono
                        .<io.agentscope.core.message.Msg>just(
                                new io.agentscope.core.message.AssistantMessage("flow answer"))
                        .delayElement(java.time.Duration.ofMillis(200)));

        // 真实适配器与延迟完成的模型，验证订阅线程与上下文传递。
        AgentService blockingAgent = new AgentScopeAgentAdapter(harness);

        GraphFlowService service = new GraphFlowService(chatService, List.of(), blockingAgent);
        FlowDefinition definition = FlowDefinition.builder()
                .name("agent-flow-nb")
                .node(FlowNodeSpec.builder().id("a").type(FlowNodeType.AGENT)
                        .prompt("研究 {topic}").outputKey("agent_out").build())
                .edge(new FlowEdge("START", "a"))
                .edge(new FlowEdge("a", "END"))
                .build();

        NodeOutput last = service.stream(service.compile(definition), Map.of("topic", "AI"))
                .subscribeOn(reactor.core.scheduler.Schedulers.parallel())
                .blockLast();

        assertThat(last).isNotNull();
        assertThat(last.state().data()).containsEntry("agent_out", "flow answer");
        ArgumentCaptor<RuntimeContext> context = ArgumentCaptor.forClass(RuntimeContext.class);
        verify(harness).call(any(Msg.class), context.capture());
        assertThat(context.getValue().getSessionId()).isNotBlank();
    }
}
