package io.ddd4j.ai.extension.tts.service;

import reactor.core.publisher.Flux;

/**
 * 文本转语音端口：合成完整音频字节或流式输出。
 *
 * @author ddd4j
 */
public interface TtsService {

    /**
     * 合成文本为完整音频字节，格式取决于实际服务，Edge 为 MP3，本机 say 为 AIFF。
     *
     * @param text  待合成文本
     * @param voice 当前服务的音色标识，null 用默认音色
     * @return 完整音频字节
     * @throws Exception 网络不可用 / 合成失败
     */
    byte[] synthesize(String text, String voice) throws Exception;

    /**
     * 流式合成，支持音频分片或完整音频的单元素流。
     *
     * @param text  待合成文本
     * @param voice 当前服务的音色标识，null 用默认音色
     * @return 音频分片流
     */
    Flux<byte[]> streamSynthesize(String text, String voice);
}
