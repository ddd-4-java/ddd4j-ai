package io.ddd4j.ai.extension.agent.service;

import java.beans.ConstructorProperties;
import java.util.Map;
import java.util.Objects;

import org.springframework.util.StringUtils;

/**
 * 智能体任务：一次执行的输入描述。
 *
 * @author ddd4j
 */

public final class AgentTask {

    private static final long serialVersionUID = 0L;

    private final String instruction;

    private final Map<String, Object> variables;

    private final String conversationId;
    private final String userId;

    /**
     * 紧凑构造器：校验指令并防御性复制上下文变量。
     *
     * @param instruction    目标指令
     * @param variables      可选上下文变量（注入 prompt 用）
     * @param conversationId 可选会话标识（多轮记忆关联）
     * @throws IllegalArgumentException 当 {@code instruction} 为 {@code null} 或空白时抛出
     */
    public AgentTask(String instruction, Map<String, Object> variables, String conversationId) {
        this(instruction, variables, conversationId, null);
    }

    /**
     * 在服务端绑定身份。调用者应从认证上下文取得用户标识，禁止从模型输入提取。
     *
     * @param instruction 任务内容
     * @param variables 业务变量
     * @param conversationId 多轮会话标识，缺失时每次调用独立
     * @param userId 服务端确认的用户标识，缺失时为匿名用户
     */
    @ConstructorProperties({ "instruction", "variables", "conversationId", "userId" })
    public AgentTask(String instruction, Map<String, Object> variables, String conversationId, String userId) {
        if (!StringUtils.hasText(instruction)) {
            throw new IllegalArgumentException("instruction must not be blank");
        }
        // AgentScope 2.0.2 使用 user/session 组合键，保留 __anon__ 代表匿名用户。
        if (Objects.nonNull(userId) && (!StringUtils.hasText(userId) || userId.contains("/")
                || "__anon__".equals(userId) || ".".equals(userId) || "..".equals(userId))) {
            throw new IllegalArgumentException("Invalid agent user ID");
        }
        if (".".equals(conversationId) || "..".equals(conversationId)) {
            throw new IllegalArgumentException("Invalid conversation ID");
        }
        this.userId = userId;
        variables = Objects.isNull(variables) ? Map.of() : Map.copyOf(variables);
        this.instruction = instruction;
        this.variables = variables;
        this.conversationId = conversationId;
    }

    /**
     * 仅以指令创建任务（无上下文变量、无会话标识）。
     *
     * @param instruction 目标指令
     * @return 新建的任务
     */
    public static AgentTask of(String instruction) {
        return new AgentTask(instruction, Map.of(), null);
    }

    /**
     * 获取可信用户标识。
     * @return 可信用户标识
     */
    public String getUserId() {
        return userId;
    }

    /**
     * 获取任务指令。
     * @return 任务指令
     */
    public String instruction() {
        return instruction;
    }

    /**
     * 获取业务变量。
     * @return 业务变量
     */
    public Map<String, Object> variables() {
        return variables;
    }

    /**
     * 获取会话标识。
     * @return 会话标识
     */
    public String conversationId() {
        return conversationId;
    }

    /**
     * 获取任务指令。
     * @return 任务指令
     */
    public String getInstruction() {
        return instruction();
    }

    /**
     * 获取业务变量。
     * @return 业务变量
     */
    public Map<String, Object> getVariables() {
        return variables();
    }

    /**
     * 获取会话标识。
     * @return 会话标识
     */
    public String getConversationId() {
        return conversationId();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (Objects.isNull(obj) || getClass() != obj.getClass()) {
            return false;
        }
        AgentTask other = (AgentTask) obj;
        return Objects.equals(instruction, other.instruction) && Objects.equals(variables, other.variables)
                && Objects.equals(conversationId, other.conversationId)
                && Objects.equals(userId, other.userId);
    }

    @Override
    public int hashCode() {
        int result = 0;
        result = 31 * result + Objects.hashCode(instruction);
        result = 31 * result + Objects.hashCode(variables);
        result = 31 * result + Objects.hashCode(conversationId);
        return 31 * result + Objects.hashCode(userId);
    }

    @Override
    public String toString() {
        return "AgentTask[instruction=" + instruction + ", variables=" + variables + ", conversationId=" + conversationId + "]";
    }
}
