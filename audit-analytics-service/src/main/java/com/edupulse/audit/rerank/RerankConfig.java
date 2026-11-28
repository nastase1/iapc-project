package com.edupulse.audit.rerank;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(RerankProperties.class)
public class RerankConfig {

    private static final Logger log = LoggerFactory.getLogger(RerankConfig.class);

    @Bean
    RerankingService rerankingService(RerankProperties props) {
        boolean active = props.enabled() && props.apiKey() != null && !props.apiKey().isBlank();
        if (!active) {
            log.warn("Reranker disabled (audit.rerank.enabled=false or no RERANK_API_KEY): using retrieval order");
        }
        RerankScorer scorer = active ? new CohereRerankScorer(props) : (query, docs) -> {
            throw new IllegalStateException("reranker disabled");
        };
        return new RerankingService(scorer, props.topN(), props.topK());
    }
}
