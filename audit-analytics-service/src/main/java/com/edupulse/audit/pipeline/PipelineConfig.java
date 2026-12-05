package com.edupulse.audit.pipeline;

import com.edupulse.audit.audit.AuditService;
import com.edupulse.audit.grounding.GroundedAnswerService;
import com.edupulse.audit.grounding.GroundingProperties;
import com.edupulse.audit.postretrieval.ChunkNeighborLookupFactory;
import com.edupulse.audit.rerank.RerankingService;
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

    @Bean
    AuditedRagPipeline auditedRagPipeline(RagPipeline pipeline, AuditService auditService) {
        return new AuditedRagPipeline(pipeline, auditService);
    }
}
