package com.edupulse.audit.pipeline;

import com.edupulse.audit.audit.AuditEvent;
import com.edupulse.audit.audit.AuditRepository;
import com.edupulse.audit.audit.AuditService;
import com.edupulse.audit.grounding.GroundedAnswerService;
import com.edupulse.audit.grounding.GroundingProperties;
import com.edupulse.audit.postretrieval.Chunk;
import com.edupulse.audit.postretrieval.RetrievalScope;
import com.edupulse.audit.rerank.RerankingService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real-database check of the audit trail, skipped unless EDUPULSE_IT_DB is set (JDBC URL of the pgvector
 * container, for example jdbc:postgresql://localhost:5434/edupulse_db). Uses a unique tenant and removes its rows.
 */
@EnabledIfEnvironmentVariable(named = "EDUPULSE_IT_DB", matches = ".+")
class AuditedRagPipelineDatabaseTest {

    @Test
    void answeredAndRefusedQuestionsLandInTheAuditTrailAndFeedTheLatencyStats() {
        var ds = new DriverManagerDataSource(System.getenv("EDUPULSE_IT_DB"), "postgres", "postgres");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(ds);
        var jdbc = new JdbcTemplate(ds);
        var audit = new AuditService(new AuditRepository(JdbcClient.create(ds)));
        String tenant = "it-" + UUID.randomUUID();
        try {
            var inner = new RagPipeline(new RerankingService((q, d) -> List.of(new com.edupulse.audit.rerank.RerankScorer.Score(0, 1)), 20, 5),
                    s -> (doc, v, i) -> Optional.empty(),
                    new GroundedAnswerService((s, u) -> "Within 72 hours [1].", new GroundingProperties(0.35, null)),
                    new PipelineProperties(0, 3000, 20), 0.35);
            var pipeline = new AuditedRagPipeline(inner, audit);
            var evidence = List.of(new RetrievedChunk(
                    new Chunk("gdpr", "1", 4, "gdpr.pdf", 33, "The controller shall notify within 72 hours."), 0.8));

            pipeline.answer("How fast must a breach be reported?", RetrievalScope.forUser(tenant, "finance"), "officer", evidence);
            pipeline.answer("What is the capital of France?", RetrievalScope.forUser(tenant, "finance"), "officer",
                    List.of(new RetrievedChunk(new Chunk("gdpr", "1", 1, "gdpr.pdf", 1, "unrelated"), 0.05)));

            List<AuditEvent> events = audit.list(tenant, 10);
            assertThat(events).extracting(AuditEvent::eventType).containsExactlyInAnyOrder("RAG_QUERY", "RAG_REFUSED");
            AuditEvent answered = events.stream().filter(e -> e.eventType().equals("RAG_QUERY")).findFirst().orElseThrow();
            assertThat(answered.context()).contains("Source: gdpr.pdf").contains("Page: 33");
            assertThat(answered.userId()).isEqualTo("officer");
            assertThat(audit.latencyStats(tenant).toString()).isNotBlank();
        } finally {
            jdbc.update("DELETE FROM audit_event WHERE tenant_id = ?", tenant);
        }
    }
}
