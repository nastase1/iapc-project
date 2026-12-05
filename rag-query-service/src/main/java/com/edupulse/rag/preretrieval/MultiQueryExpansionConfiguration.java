package com.edupulse.rag.preretrieval;

import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@Profile("connected")
@ConditionalOnProperty(name = "spring.ai.model.chat", havingValue = "openai")
@EnableConfigurationProperties(MultiQueryExpansionProperties.class)
class MultiQueryExpansionConfiguration {
    @Bean
    OpenAiQueryAlternativesProvider queryAlternativesProvider(ChatModel model, ObjectMapper json,
            MultiQueryExpansionProperties properties,
            @Value("${spring.ai.openai.chat.options.model:gpt-5.4-mini}") String modelName,
            @Value("${spring.ai.openai.chat.max-retries:0}") int retries) {
        if (retries != 0) {
            throw new IllegalStateException("Budgeted query expansion requires spring.ai.openai.chat.max-retries=0.");
        }
        return new OpenAiQueryAlternativesProvider(model, json, properties, modelName);
    }
}
