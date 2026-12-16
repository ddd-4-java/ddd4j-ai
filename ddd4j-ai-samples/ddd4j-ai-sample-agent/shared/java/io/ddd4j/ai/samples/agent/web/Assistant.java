package io.ddd4j.ai.samples.agent.web;

import io.agentscope.core.tool.Toolkit;
import java.util.List;

/** 每个独立应用的提示、示例问题和授权工具。 */
public interface Assistant {
    /**
     * 获取应用标题。
     * @return 应用标题
     */
    String title();

    /**
     * 同端口切换场景时隔离本地历史，默认场景沿用原存储键。
     * @return 场景标识
     */
    default String scope() {
        return "";
    }

    /**
     * 获取身份与业务规则。
     * @return 身份与业务规则
     */
    String instructions();

    /**
     * 获取可编辑的自然语言问题。
     * @return 可编辑的自然语言问题
     */
    List<String> examples();

    /**
     * 注册本应用允许的工具。
     * @param toolkit 工具集
     */
    void register(Toolkit toolkit);
}
