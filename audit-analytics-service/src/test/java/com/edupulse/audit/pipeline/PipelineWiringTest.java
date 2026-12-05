package com.edupulse.audit.pipeline;

import com.edupulse.audit.audit.AuditService;
import com.edupulse.audit.grounding.GroundingConfig;
import com.edupulse.audit.grounding.GroundingProperties;
import com.edupulse.audit.postretrieval.ChunkNeighborLookupFactory;
import com.edupulse.audit.rerank.RerankConfig;
import com.edupulse.audit.rerank.RerankProperties;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Checks that the Story 4 beans wire together and bind the {@code audit.*} properties. */
class PipelineWiringTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(ChatClient.Builder.class, () -> mock(ChatClient.Builder.class))
            .withBean(AuditService.class, () -> mock(AuditService.class))
            .withUserConfiguration(RerankConfig.class, GroundingConfig.class, PipelineConfig.class,
                    ChunkNeighborLookupFactory.class);

    @Test
    void pipelineIsBuiltWithDefaults() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(RagPipeline.class).hasSingleBean(AuditedRagPipeline.class);
            assertThat(context.getBean(RerankProperties.class).topN()).isEqualTo(20);
            assertThat(context.getBean(GroundingProperties.class).minSimilarity()).isEqualTo(0.35);
            assertThat(context.getBean(PipelineProperties.class).stitchWindow()).isEqualTo(1);
        });
    }

    @Test
    void auditPrefixedPropertiesAreBound() {
        runner.withPropertyValues("audit.rerank.top-n=30", "audit.rerank.top-k=4",
                        "audit.grounding.min-similarity=0.5", "audit.pipeline.token-budget=1234")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(RerankProperties.class).topN()).isEqualTo(30);
                    assertThat(context.getBean(RerankProperties.class).topK()).isEqualTo(4);
                    assertThat(context.getBean(GroundingProperties.class).minSimilarity()).isEqualTo(0.5);
                    assertThat(context.getBean(PipelineProperties.class).tokenBudget()).isEqualTo(1234);
                });
    }

    @Test
    void invalidThresholdFailsStartup() {
        runner.withPropertyValues("audit.grounding.min-similarity=1.5")
                .run(context -> assertThat(context).hasFailed());
    }
}
