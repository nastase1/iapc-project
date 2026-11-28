package com.edupulse.audit.grounding;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(GroundingProperties.class)
public class GroundingConfig {

    @Bean
    AnswerGenerator answerGenerator(ChatClient.Builder builder) {
        ChatClient client = builder.build();
        return (system, user) -> client.prompt().system(system).user(user).call().content();
    }

    @Bean
    GroundedAnswerService groundedAnswerService(AnswerGenerator generator, GroundingProperties props) {
        return new GroundedAnswerService(generator, props);
    }
}
