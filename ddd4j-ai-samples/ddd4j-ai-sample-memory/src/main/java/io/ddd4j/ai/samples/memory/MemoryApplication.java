package io.ddd4j.ai.samples.memory;

import io.ddd4j.ai.extension.memory.service.impl.WindowMemoryService;

import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;

import org.springframework.ai.chat.memory.repository.jdbc.JdbcChatMemoryRepository;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.util.Assert;

import java.nio.file.Path;

class MemoryApplication {

    // 只在调用者指定的本地样例目录使用嵌入式 H2，拒绝 JDBC URL 中的额外选项。
    static MemorySample disk(Path folder) {
        String file = folder.toAbsolutePath().normalize().resolve("sample-history").toString();
        Assert.isTrue(!file.contains(";"), "工作目录含不支持的字符");
        DriverManagerDataSource dataSource = new DriverManagerDataSource("jdbc:h2:file:" + file);
        new ResourceDatabasePopulator(new ClassPathResource(
                "org/springframework/ai/chat/memory/repository/jdbc/schema-h2.sql")).execute(dataSource);
        return new MemorySample(new WindowMemoryService(
                JdbcChatMemoryRepository.builder().dataSource(dataSource).build(), 6));
    }

    public static void main(String[] args) {
        if (args.length > 0 && "disk".equals(args[0])) {
            Assert.isTrue(args.length == 3 || args.length == 5, "disk 目录 会话 [问题 回答]");
            Assert.isTrue(args[2].matches("[a-zA-Z0-9_-]{1,36}"), "无效会话");
            MemorySample history = disk(Path.of(args[1]));
            if (args.length == 5) {
                history.record(args[2], args[3], args[4]);
            }
            history.history(args[2]).forEach(m -> System.out.println(m.getMessageType() + " " + m.getText()));
            return;
        }
        MemorySample sample = new MemorySample(new WindowMemoryService(new InMemoryChatMemoryRepository(), 6));
        sample.record("trip", "目的地是哪里？", args.length == 0 ? "杭州" : args[0]);
        sample.record("work", "项目名称？", "DDD4J");
        sample.history("trip").forEach(message -> System.out.println(message.getText()));
        sample.forget("trip");
        System.out.println("trip 消息数 = " + sample.history("trip").size());
        System.out.println("work 消息数 = " + sample.history("work").size());
    }
}
