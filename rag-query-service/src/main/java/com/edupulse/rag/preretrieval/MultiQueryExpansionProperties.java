package com.edupulse.rag.preretrieval;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.math.BigDecimal;
import java.time.Duration;

@ConfigurationProperties("rag.expansion")
record MultiQueryExpansionProperties(
        @DefaultValue("" + MultiQueryExpander.DEFAULT_VARIANTS) int variants,
        @DefaultValue("3s") Duration timeout,
        @DefaultValue("4096") int maxInputTokens,
        @DefaultValue("256") int maxOutputTokens,
        @DefaultValue("0.005") BigDecimal maxCostUsd,
        @DefaultValue("0.75") BigDecimal inputUsdPerMillion,
        @DefaultValue("4.50") BigDecimal outputUsdPerMillion) {

    MultiQueryExpansionProperties {
        MultiQueryExpander.validateVariants(variants);
        if (timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofMinutes(1)) > 0) {
            throw new IllegalArgumentException("rag.expansion.timeout must be positive and at most one minute.");
        }
        if (maxInputTokens < 1 || maxOutputTokens < 1) {
            throw new IllegalArgumentException("Expansion input and output token limits must be positive.");
        }
        if (maxCostUsd.signum() < 0 || inputUsdPerMillion.signum() <= 0 || outputUsdPerMillion.signum() <= 0) {
            throw new IllegalArgumentException("Expansion budget must be nonnegative and token prices must be positive.");
        }
    }

    BigDecimal costUsd(long inputTokens, int outputTokens) {
        return inputUsdPerMillion.multiply(BigDecimal.valueOf(inputTokens))
                .add(outputUsdPerMillion.multiply(BigDecimal.valueOf(outputTokens))).movePointLeft(6);
    }
}
