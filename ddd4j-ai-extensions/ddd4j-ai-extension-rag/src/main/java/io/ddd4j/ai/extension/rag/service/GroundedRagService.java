package io.ddd4j.ai.extension.rag.service;

/** 在原有问答接口之外显式声明支持范围限定和引用的实现。 */
public interface GroundedRagService extends RagService {
    /**
     * 检索一次并核对模型给出的引文。
     * @param question 已授权范围的问题
     * @return 回答及其检索快照
     */
    RagAnswer queryWithSources(RagQuestion question);
}
