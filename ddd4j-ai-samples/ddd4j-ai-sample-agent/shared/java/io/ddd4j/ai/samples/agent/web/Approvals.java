package io.ddd4j.ai.samples.agent.web;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;

/** 单机演示用的一次性批准。仅浏览器可取令牌，模型只能提交预览。 */
@Component
public final class Approvals {
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();

    /** 创建独立的待确认列表。 */
    public Approvals() {
    }

    /**
     * 暂存预览和实际操作。同会话的新建议替换尚未执行的旧建议。
     * @param session 会话
     * @param preview 操作预览
     * @param action 确认后执行的操作
     * @return 给模型的待确认说明
     */
    public String propose(String session, String preview, Callable<String> action) {
        pending.values().removeIf(Pending::expired);
        pending.put(session, new Pending(preview, action));
        return "已生成预览，等待用户点击确认。尚未执行，请勿声称已保存或已修改。";
    }

    /**
     * 查询待确认的操作。
     * @param session 会话
     * @return 预览与令牌，过期返回空
     */
    public Map<String, String> preview(String session) {
        Pending item = pending.computeIfPresent(session, (key, entry) -> entry.expired() ? null : entry);
        return Objects.isNull(item) ? Map.of() : Map.of("preview", item.preview, "token", item.token);
    }

    /**
     * 校验并消费令牌，避免重复点击生效。
     * @param session 会话
     * @param token 一次性令牌
     * @param accept 是否同意
     * @return 操作结果
     * @throws Exception 操作失败或令牌失效
     */
    public String decide(String session, String token, boolean accept) throws Exception {
        Pending item = pending.get(session);
        if (Objects.isNull(item) || !item.token.equals(token) || item.expired() || !pending.remove(session, item)) {
            throw new IllegalArgumentException("确认已失效，请重新生成预览");
        }
        return accept ? item.action.call() : "已取消";
    }

    private static final class Pending {
        private final String token = UUID.randomUUID().toString();
        private final Instant expires = Instant.now().plusSeconds(600);
        private final String preview;
        private final Callable<String> action;

        private Pending(String preview, Callable<String> action) {
            this.preview = preview;
            this.action = action;
        }

        private boolean expired() {
            return !Instant.now().isBefore(expires);
        }
    }
}
