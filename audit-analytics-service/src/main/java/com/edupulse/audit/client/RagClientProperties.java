package com.edupulse.audit.client;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Connection to {@code rag-query-service} ({@code audit.rag.*}).
 *
 * @param baseUrl    Eureka service URL of the RAG service
 * @param serviceKey key that authorizes this service on {@code /internal/rag/retrieve}; comes from the environment
 *                   ({@code RAG_AUDIT_SERVICE_KEY}), never from a committed file. When blank, retrieval calls fail
 *                   with {@link RagRetrievalException.Reason#NOT_CONFIGURED}
 * @param timeout    connect and read timeout of calls to the RAG service
 */
@ConfigurationProperties(prefix = "audit.rag")
public record RagClientProperties(String baseUrl, String serviceKey, Duration timeout) {

    /** Same format rag-query-service requires: 43 to 128 URL-safe characters. */
    private static final String KEY_FORMAT = "[A-Za-z0-9_-]{43,128}";

    public RagClientProperties {
        baseUrl = baseUrl == null || baseUrl.isBlank() ? "http://rag-query-service" : baseUrl;
        timeout = timeout == null ? Duration.ofSeconds(20) : timeout;
        serviceKey = serviceKey == null ? "" : serviceKey.strip();
        if (!serviceKey.isEmpty() && !serviceKey.matches(KEY_FORMAT)) {
            // the value is deliberately not part of the message
            throw new IllegalArgumentException("audit.rag.service-key must be 43 to 128 URL-safe characters.");
        }
    }

    public boolean hasServiceKey() {
        return !serviceKey.isEmpty();
    }
}
