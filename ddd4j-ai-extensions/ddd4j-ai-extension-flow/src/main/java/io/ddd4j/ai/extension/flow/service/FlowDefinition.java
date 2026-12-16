package io.ddd4j.ai.extension.flow.service;

import java.beans.ConstructorProperties;

import java.util.List;
import java.util.Objects;

/**
 * 工作流定义（声明式 DSL）：节点集合 + 有向边集合。
 *
 * @author ddd4j
 */

public final class FlowDefinition {

    private static final long serialVersionUID = 0L;

    private final String name;

    private final List<FlowNodeSpec> nodes;

    private final List<FlowEdge> edges;

    /**
     * 压缩构造器：节点与边拷贝为不可变列表。
     *
     * @param name 工作流名称（诊断标识）
     * @param nodes 节点定义
     * @param edges 有向边（from → to；from 为 {@code "START"} 表示入口）
     * @throws NullPointerException {@code name}/{@code nodes}/{@code edges} 任一为 {@code null}
     */

    @ConstructorProperties({ "name", "nodes", "edges" })
    public FlowDefinition(String name, List<FlowNodeSpec> nodes, List<FlowEdge> edges) {
        Objects.requireNonNull(name, "name must not be null");
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
        this.name = name;
        this.nodes = nodes;
        this.edges = edges;
    }

    /**
     * 创建构建器。
     *
     * @return 空构建器
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * 流式构建器：逐步登记名称、节点与边。
     */
    public static final class Builder {

        /** 创建尚未添加节点的工作流构建器。 */
        public Builder() {
        }

        private final java.util.ArrayList<FlowNodeSpec> nodes = new java.util.ArrayList<>();

        private final java.util.ArrayList<FlowEdge> edges = new java.util.ArrayList<>();

        private String name;

        /**
         * 设置工作流名称。
         *
         * @param name 工作流名称
         * @return 当前构建器
         */
        public Builder name(String name) {
            this.name = name;
            return this;
        }

        /**
         * 追加节点。
         *
         * @param node 节点定义
         * @return 当前构建器
         */
        public Builder node(FlowNodeSpec node) {
            nodes.add(node);
            return this;
        }

        /**
         * 追加有向边。
         *
         * @param edge 有向边
         * @return 当前构建器
         */
        public Builder edge(FlowEdge edge) {
            edges.add(edge);
            return this;
        }

        /**
         * 构建工作流定义。
         *
         * @return 不可变的工作流定义
         */
        public FlowDefinition build() {
            return new FlowDefinition(name, nodes, edges);
        }
    }

    /** {@return 工作流名称（诊断标识）} */
    public String name() {
        return name;
    }

    /** {@return 节点定义} */
    public List<FlowNodeSpec> nodes() {
        return nodes;
    }

    /** {@return 有向边（from → to，from 为 {@code "START"} 表示入口）} */
    public List<FlowEdge> edges() {
        return edges;
    }

    /** {@return 工作流名称（诊断标识）} */
    public String getName() {
        return name();
    }

    /** {@return 节点定义} */
    public List<FlowNodeSpec> getNodes() {
        return nodes();
    }

    /** {@return 有向边（from → to，from 为 {@code "START"} 表示入口）} */
    public List<FlowEdge> getEdges() {
        return edges();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (Objects.isNull(obj) || getClass() != obj.getClass()) {
            return false;
        }
        FlowDefinition other = (FlowDefinition) obj;
        return Objects.equals(this.name, other.name) && Objects.equals(this.nodes, other.nodes) && Objects.equals(this.edges, other.edges);
    }

    @Override
    public int hashCode() {
        int result = 0;
        result = 31 * result + Objects.hashCode(name);
        result = 31 * result + Objects.hashCode(nodes);
        result = 31 * result + Objects.hashCode(edges);
        return result;
    }

    @Override
    public String toString() {
        return "FlowDefinition[name=" + name + ", nodes=" + nodes + ", edges=" + edges + "]";
    }
}
