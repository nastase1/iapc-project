package com.edupulse.audit.grounding;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param minSimilarity   passages scoring below this (0..1, cosine similarity) are not used as context;
 *                        if none remains the question is refused without calling the LLM;
 *                        when unset it defaults to {@link #DEFAULT_MIN_SIMILARITY}, never to "no threshold"
 * @param refusalMessage  answer returned when the context cannot support an answer
 */
@ConfigurationProperties(prefix = "audit.grounding")
public record GroundingProperties(Double minSimilarity, String refusalMessage) {

    public static final double DEFAULT_MIN_SIMILARITY = 0.35;

    public GroundingProperties {
        minSimilarity = minSimilarity == null ? DEFAULT_MIN_SIMILARITY : minSimilarity;
        if (minSimilarity < 0 || minSimilarity > 1) {
            throw new IllegalArgumentException("audit.grounding.min-similarity must be in [0, 1]");
        }
        refusalMessage = refusalMessage == null || refusalMessage.isBlank()
                ? "I cannot answer this from the available compliance documents." : refusalMessage;
    }
}
