package com.edupulse.rag.preretrieval;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OpenAiQueryAlternativesProviderTest {
    private static final String ORIGINAL = "Cine poate consulta dosarele elevilor?";
    private static final String VARIANTS = """
            {"alternatives":["CINE poate consulta dosarele elevilor?","Cine are acces la dosare?",
             "  cine are acces la dosare?  ","Cui i se permite să consulte dosarele?"]}
            """;

    private final ChatModel model = mock(ChatModel.class);

    @Test
    void sendsOneBoundedChatRequestAndReturnsDistinctConfiguredAlternatives() {
        when(model.call(any(Prompt.class))).thenReturn(response(VARIANTS, 120, 25));
        try (var provider = provider(settings(Duration.ofSeconds(2), 4096, 32, "0.001"))) {
            assertThat(new MultiQueryExpander(provider, 2).expand(ORIGINAL)).containsExactly(ORIGINAL,
                    "Cine are acces la dosare?", "Cui i se permite să consulte dosarele?");
            var prompt = org.mockito.ArgumentCaptor.forClass(Prompt.class);
            verify(model).call(prompt.capture());
            assertThat(prompt.getValue().getSystemMessage().getText()).contains("exactly 2");
            assertThat(prompt.getValue().getUserMessage().getText()).isEqualTo(ORIGINAL);
            var options = (OpenAiChatOptions) prompt.getValue().getOptions();
            assertThat(options.getMaxCompletionTokens()).isEqualTo(32);
            assertThat(options.getTimeout()).isEqualTo(Duration.ofSeconds(2));
            assertThat(options.getStore()).isFalse();
        }
    }

    @Test
    void rejectsInputAndCostBudgetsBeforeCallingTheProvider() {
        try (var inputLimited = provider(settings(Duration.ofSeconds(2), 100, 32, "0.001"));
             var costLimited = provider(settings(Duration.ofSeconds(2), 4096, 32, "0.00001"))) {
            assertThat(new MultiQueryExpander(inputLimited, 2).expand(ORIGINAL)).containsExactly(ORIGINAL);
            assertThat(new MultiQueryExpander(costLimited, 2).expand(ORIGINAL)).containsExactly(ORIGINAL);
            verifyNoInteractions(model);
        }
    }

    @Test
    void fallsBackWhenReportedCostExceedsThePerRequestBudget() {
        when(model.call(any(Prompt.class))).thenReturn(response(VARIANTS, 1200, 25));
        try (var provider = provider(settings(Duration.ofSeconds(2), 4096, 32, "0.001"))) {
            assertThat(new MultiQueryExpander(provider, 2).expand(ORIGINAL)).containsExactly(ORIGINAL);
            verify(model).call(any(Prompt.class));
        }
    }

    @Test
    void rejectsOversizedOrUnreportedCompletionAndMalformedJson() {
        var noUsage = new ChatResponse(List.of(new Generation(new AssistantMessage(VARIANTS))));
        when(model.call(any(Prompt.class))).thenReturn(response(VARIANTS, 120, 33), noUsage,
                response("not a JSON object", 120, 25), response("{\"alternatives\":[7]}", 120, 25));
        try (var provider = provider(settings(Duration.ofSeconds(2), 4096, 32, "0.001"))) {
            var expander = new MultiQueryExpander(provider, 2);
            for (int attempt = 0; attempt < 4; attempt++) {
                assertThat(expander.expand(ORIGINAL)).containsExactly(ORIGINAL);
            }
        }
    }

    @Test
    void fallsBackWhenTheProviderThrows() {
        when(model.call(any(Prompt.class))).thenThrow(new IllegalStateException("private provider error"));
        try (var provider = provider(settings(Duration.ofSeconds(2), 4096, 32, "0.001"))) {
            assertThat(new MultiQueryExpander(provider, 2).expand(ORIGINAL)).containsExactly(ORIGINAL);
            verify(model).call(any(Prompt.class));
        }
    }

    @Test
    void deadlineCancelsTheCallAndReturnsTheOriginal() throws InterruptedException {
        var cancelled = new CountDownLatch(1);
        when(model.call(any(Prompt.class))).thenAnswer(ignored -> {
            try {
                new CountDownLatch(1).await();
                return response(VARIANTS, 120, 25);
            } catch (InterruptedException ex) {
                cancelled.countDown();
                Thread.currentThread().interrupt();
                throw ex;
            }
        });
        try (var provider = provider(settings(Duration.ofMillis(200), 4096, 32, "0.001"))) {
            var expander = new MultiQueryExpander(provider, 2);
            assertTimeoutPreemptively(Duration.ofSeconds(3),
                    () -> assertThat(expander.expand(ORIGINAL)).containsExactly(ORIGINAL));
            assertThat(cancelled.await(2, TimeUnit.SECONDS)).isTrue();
        }
    }

    private OpenAiQueryAlternativesProvider provider(MultiQueryExpansionProperties settings) {
        return new OpenAiQueryAlternativesProvider(model, JsonMapper.builder().build(), settings, "gpt-5.4-mini");
    }

    private static MultiQueryExpansionProperties settings(Duration timeout, int input, int output, String budget) {
        return new MultiQueryExpansionProperties(2, timeout, input, output, new BigDecimal(budget),
                BigDecimal.ONE, BigDecimal.ONE);
    }

    private static ChatResponse response(String content, int input, int output) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(content))),
                ChatResponseMetadata.builder().usage(new DefaultUsage(input, output)).build());
    }
}
