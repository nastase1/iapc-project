package com.edupulse.rag.grounding;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param minSimilarity   passages scoring below this (0..1, cosine similarity) are not used as context;
 *                        if none remains the question is refused without calling the LLM
 * @param refusalMessage  answer returned when the context cannot support an answer
 */
@ConfigurationProperties(prefix = "rag.grounding")
public record GroundingProperties(double minSimilarity, String refusalMessage) {

    public GroundingProperties {
        if (minSimilarity < 0 || minSimilarity > 1) {
            throw new IllegalArgumentException("rag.grounding.min-similarity must be in [0, 1]");
        }
        refusalMessage = refusalMessage == null || refusalMessage.isBlank()
                ? "I cannot answer this from the available compliance documents." : refusalMessage;
    }
}
