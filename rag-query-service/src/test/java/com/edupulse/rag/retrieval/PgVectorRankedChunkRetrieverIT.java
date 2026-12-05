package com.edupulse.rag.retrieval;

import com.edupulse.rag.preretrieval.SafeMetadataFilter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "RAG_PGVECTOR_IT_URL", matches = ".+")
class PgVectorRankedChunkRetrieverIT {
    @Test
    void filtersBeforeTopKAndReadsRankedEvidenceFromPgvector() {
        var source = new DriverManagerDataSource(System.getenv("RAG_PGVECTOR_IT_URL"),
                System.getenv("RAG_PGVECTOR_IT_USER"), System.getenv("RAG_PGVECTOR_IT_PASSWORD"));
        var jdbc = new NamedParameterJdbcTemplate(source);
        var model = mock(EmbeddingModel.class);
        float[] embedding = new float[1536];
        embedding[0] = 1;
        when(model.embed("fixture query")).thenReturn(embedding);

        var manager = new DataSourceTransactionManager(source);
        manager.setEnforceReadOnly(true);
        var transaction = new TransactionTemplate(manager);
        transaction.setReadOnly(true);
        transaction.executeWithoutResult(status -> {
            var retriever = new ConnectedRetrievalConfiguration().pgVectorRankedChunkRetriever(
                    jdbc, model, 2, "fixture-only", "text-embedding-3-small");
            var filters = new SafeMetadataFilter.Conjunction("policy", "fixture.pdf", "1.0", 4, true,
                    OffsetDateTime.parse("2025-02-02T03:04:05+02:00"));
            var allowed = RetrievalTestIdentity.verify("school-a", "compliance");
            var hits = retriever.retrieve("fixture query", filters, allowed);
            assertThat(hits).extracting(RetrievedChunk::chunkIndex).containsExactly(0, 1);
            assertThat(hits.getFirst().evidence().text()).isEqualTo("best allowed");
            assertThat(hits.getFirst().evidence().source()).isEqualTo("fixture.pdf");
            assertThat(hits.getFirst().evidence().page()).isEqualTo(4);
            assertThat(hits.getFirst().evidence().cosineSimilarity())
                    .isGreaterThan(hits.getLast().evidence().cosineSimilarity());

            var otherTenant = RetrievalTestIdentity.verify("school-b", "compliance");
            assertThat(retriever.retrieve("fixture query", filters, otherTenant))
                    .extracting(RetrievedChunk::chunkIndex).containsExactly(10);
            var unknownTenant = RetrievalTestIdentity.verify("unknown", "compliance");
            assertThat(retriever.retrieve("fixture query", filters, unknownTenant)).isEmpty();
        });
    }
}
