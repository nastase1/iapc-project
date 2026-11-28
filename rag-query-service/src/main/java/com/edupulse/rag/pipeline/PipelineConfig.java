package com.edupulse.rag.pipeline;

import com.edupulse.rag.grounding.GroundedAnswerService;
import com.edupulse.rag.grounding.GroundingProperties;
import com.edupulse.rag.postretrieval.ChunkNeighborLookupFactory;
import com.edupulse.rag.rerank.RerankingService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(PipelineProperties.class)
public class PipelineConfig {

    @Bean
    RagPipeline ragPipeline(RerankingService reranker, ChunkNeighborLookupFactory lookups,
                            GroundedAnswerService grounding, PipelineProperties props,
                            GroundingProperties groundingProps) {
        return new RagPipeline(reranker, lookups::forTenant, grounding, props, groundingProps.minSimilarity());
    }
}
