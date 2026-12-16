package io.ddd4j.ai.extension.agent.dispatch;

import java.beans.ConstructorProperties;

import java.util.Objects;

import java.time.Instant;

/**
 * 派发任务记录：一个计划（plan）下的一行子任务。
 *
 * @author ddd4j
 */

public final class AgentDispatchTask {

    private static final long serialVersionUID = 0L;

    private final String id;

    private final String planId;

    private final String instruction;

    private final String status;

    private final String result;

    private final Instant createdAt;

    /** 任务等待调度。 */
    public static final String PENDING = "PENDING";

    /** 任务正在执行。 */
    public static final String RUNNING = "RUNNING";

    /** 任务已经成功完成。 */
    public static final String DONE = "DONE";

    /** 任务以失败结束。 */
    public static final String FAILED = "FAILED";

    /**
     * 创建一条 PENDING 状态的子任务记录。
     *
     * @param planId      所属计划 id
     * @param instruction 子任务指令
     * @return 携带随机 UUID 与当前时间的任务记录
     */
    public static AgentDispatchTask pending(String planId, String instruction) {
        return new AgentDispatchTask(java.util.UUID.randomUUID().toString(), planId, instruction, PENDING, null, Instant.now());
    }

    /**
     * 复制本任务并替换状态与结果（不可变更新）。
     *
     * @param newStatus 新状态（RUNNING / DONE / FAILED）
     * @param newResult 新结果内容，可为 {@code null}
     * @return 状态更新后的任务记录
     */
    public AgentDispatchTask withStatus(String newStatus, String newResult) {
        return new AgentDispatchTask(id, planId, instruction, newStatus, newResult, createdAt);
    }

    /**
     * 保存派发任务的状态和执行结果。
     * @param id 任务 id（UUID）
     * @param planId 所属计划 id
     * @param instruction 子任务指令（子智能体的输入）
     * @param status 状态：PENDING / RUNNING / DONE / FAILED
     * @param result 执行结果（DONE 时为子智能体回答；FAILED 时为错误消息）
     * @param createdAt 创建时间
     */
    @ConstructorProperties({ "id", "planId", "instruction", "status", "result", "createdAt" })
    public AgentDispatchTask(String id, String planId, String instruction, String status, String result, Instant createdAt) {
        this.id = id;
        this.planId = planId;
        this.instruction = instruction;
        this.status = status;
        this.result = result;
        this.createdAt = createdAt;
    }

    /** {@return 任务 id（UUID）} */
    public String id() {
        return id;
    }

    /** {@return 所属计划 id} */
    public String planId() {
        return planId;
    }

    /** {@return 子任务指令} */
    public String instruction() {
        return instruction;
    }

    /** {@return 任务状态} */
    public String status() {
        return status;
    }

    /** {@return 成功时的回答或失败时的错误信息} */
    public String result() {
        return result;
    }

    /** {@return 创建时间} */
    public Instant createdAt() {
        return createdAt;
    }

    /** {@return 任务 id（UUID）} */
    public String getId() {
        return id();
    }

    /** {@return 所属计划 id} */
    public String getPlanId() {
        return planId();
    }

    /** {@return 子任务指令} */
    public String getInstruction() {
        return instruction();
    }

    /** {@return 任务状态} */
    public String getStatus() {
        return status();
    }

    /** {@return 成功时的回答或失败时的错误信息} */
    public String getResult() {
        return result();
    }

    /** {@return 创建时间} */
    public Instant getCreatedAt() {
        return createdAt();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (Objects.isNull(obj) || getClass() != obj.getClass()) {
            return false;
        }
        AgentDispatchTask other = (AgentDispatchTask) obj;
        return Objects.equals(this.id, other.id) && Objects.equals(this.planId, other.planId) && Objects.equals(this.instruction, other.instruction) && Objects.equals(this.status, other.status) && Objects.equals(this.result, other.result) && Objects.equals(this.createdAt, other.createdAt);
    }

    @Override
    public int hashCode() {
        int result = 0;
        result = 31 * result + Objects.hashCode(id);
        result = 31 * result + Objects.hashCode(planId);
        result = 31 * result + Objects.hashCode(instruction);
        result = 31 * result + Objects.hashCode(status);
        result = 31 * result + Objects.hashCode(result);
        result = 31 * result + Objects.hashCode(createdAt);
        return result;
    }

    @Override
    public String toString() {
        return "AgentDispatchTask[id=" + id + ", planId=" + planId + ", instruction=" + instruction + ", status=" + status + ", result=" + result + ", createdAt=" + createdAt + "]";
    }
}
