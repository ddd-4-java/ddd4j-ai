package io.ddd4j.ai.samples.vectordb;

import org.springframework.ai.vectorstore.redis.RedisVectorStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("redis")
class RedisFields {
    @Bean
    RedisVectorStore.MetadataField tenantField() {
        return RedisVectorStore.MetadataField.tag("tenantId");
    }
}
