package com.edupulse.rag.preretrieval;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.ai.model.openai.autoconfigure.OpenAiChatAutoConfiguration;
import org.springframework.ai.model.tool.autoconfigure.ToolCallingAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class OpenAiQueryExpansionWireTest {
    @Test
    void springAiSendsBoundedJsonRequestsToTheLocalChatFixtureWithoutRetrying() throws Exception {
        var json = JsonMapper.builder().build();
        var requestBody = new AtomicReference<String>();
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                boolean success = requests.incrementAndGet() == 1;
                String body = success ? """
                        {"id":"fixture","object":"chat.completion","created":0,"model":"gpt-5.4-mini",
                         "choices":[{"index":0,"message":{"role":"assistant",
                           "content":%s},
                           "finish_reason":"stop"}],
                         "usage":{"prompt_tokens":125,"completion_tokens":18,"total_tokens":143}}
                        """.formatted(json.writeValueAsString("""
                                {"alternatives":["first reformulation","second reformulation"]}
                                """)) : "{\"error\":{\"message\":\"fixture failure\",\"type\":\"server_error\"}}";
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(success ? 200 : 500, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            new ApplicationContextRunner()
                    .withInitializer(context -> context.getEnvironment().setActiveProfiles("connected"))
                    .withConfiguration(AutoConfigurations.of(OpenAiChatAutoConfiguration.class,
                            ToolCallingAutoConfiguration.class))
                    .withUserConfiguration(MultiQueryExpansionConfiguration.class, MultiQueryExpander.class)
                    .withBean(ObjectMapper.class, () -> json)
                    .withPropertyValues("spring.ai.model.chat=openai", "spring.ai.openai.api-key=fixture-only",
                            "spring.ai.openai.chat.base-url=" + baseUrl, "spring.ai.openai.chat.max-retries=0",
                            "spring.ai.openai.chat.options.model=gpt-5.4-mini", "rag.expansion.variants=2",
                            "rag.expansion.max-output-tokens=64")
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        var expander = context.getBean(MultiQueryExpander.class);
                        var expanded = expander.expand("original question");
                        assertThat(requests).hasValue(1);
                        assertThat(expanded)
                                .containsExactly("original question", "first reformulation", "second reformulation");
                        var request = json.readTree(requestBody.get());
                        assertThat(request.path("max_completion_tokens").asInt()).isEqualTo(64);
                        assertThat(request.path("response_format").path("type").asString()).isEqualTo("json_object");
                        assertThat(request.path("model").asString()).isEqualTo("gpt-5.4-mini");
                        assertThat(expander.expand("original question")).containsExactly("original question");
                        assertThat(requests).hasValue(2);
                    });
        } finally {
            server.stop(0);
        }
    }
}
