package com.edupulse.audit.rerank;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Reranker configuration ({@code audit.rerank.*}). The model is pinned explicitly (never "latest") so that
 * MRR measurements stay comparable between runs. The API key is read from the environment, never committed.
 *
 * @param enabled  when false (or without an API key) the original retrieval order is used
 * @param url      rerank endpoint (Cohere-compatible {@code /v2/rerank})
 * @param model    pinned model identifier
 * @param apiKey   API key, from {@code RERANK_API_KEY}
 * @param topN     candidates sent to the reranker
 * @param topK     candidates kept after reranking
 * @param timeout  hard limit for the rerank call; on expiry the original order is used
 */
@ConfigurationProperties(prefix = "audit.rerank")
public record RerankProperties(boolean enabled, String url, String model, String apiKey,
                               int topN, int topK, Duration timeout) {

    public RerankProperties {
        url = url == null || url.isBlank() ? "https://api.cohere.com/v2/rerank" : url;
        model = model == null || model.isBlank() ? "rerank-v3.5" : model;
        topN = topN <= 0 ? 20 : topN;
        topK = topK <= 0 ? 5 : topK;
        timeout = timeout == null ? Duration.ofSeconds(3) : timeout;
        if (topK > topN) {
            throw new IllegalArgumentException("audit.rerank.top-k must be <= audit.rerank.top-n");
        }
    }
}
