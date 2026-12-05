package com.edupulse.rag.retrieval;

import com.edupulse.rag.preretrieval.SafeMetadataFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PgVectorRankedChunkRetrieverTest {
    private final NamedParameterJdbcOperations jdbc = mock(NamedParameterJdbcOperations.class);
    private final EmbeddingModel embeddings = mock(EmbeddingModel.class);
    private final PgVectorRankedChunkRetriever retriever = new PgVectorRankedChunkRetriever(jdbc, embeddings, 2);
    private final SafeMetadataFilter.Filter noFilters = new SafeMetadataFilter().validate(null);
    private final RankedChunkRetriever.SecurityContext security =
            RetrievalTestIdentity.verify("school-a", "compliance");

    @BeforeEach
    void provideEmbedding() {
        float[] vector = new float[1536];
        vector[0] = 1;
        when(embeddings.embed("query")).thenReturn(vector);
    }

    @Test
    void bindsVerifiedScopeAndAllTypedFiltersBeforeRanking() throws Exception {
        var timestamp = OffsetDateTime.parse("2025-02-02T03:04:05+02:00");
        var filters = new SafeMetadataFilter.Conjunction("policy-1", "school's policy.pdf", "1.0", 4, true, timestamp);
        ResultSet first = row(0, 0.125);
        ResultSet second = row(1, 0.375);
        doAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            SqlParameterSource bindings = invocation.getArgument(1);
            RowMapper<RetrievedChunk> mapper = invocation.getArgument(2);
            assertThat(sql).contains("metadata->>'tenant_id' = :tenantId", "metadata->>'org_unit' = :orgUnit",
                    "metadata->>'access_level' IN (:accessLevels)", "CAST(:embedding AS vector)", ":docId",
                    ":source", ":version", "pg_input_is_valid", "= :page", "CAST(:latest AS boolean)",
                    "AS timestamptz", "= :validFrom", "ORDER BY distance ASC, id ASC LIMIT :topK")
                    .doesNotContain("school-a", "school's policy.pdf");
            assertThat(bindings.getValue("tenantId")).isEqualTo("school-a");
            assertThat(bindings.getValue("orgUnit")).isEqualTo("compliance");
            assertThat(bindings.getValue("accessLevels")).isEqualTo(Set.of("PUBLIC"));
            assertThat(bindings.getValue("docId")).isEqualTo("policy-1");
            assertThat(bindings.getValue("source")).isEqualTo("school's policy.pdf");
            assertThat(bindings.getValue("version")).isEqualTo("1.0");
            assertThat(bindings.getValue("page")).isEqualTo(4);
            assertThat(bindings.getValue("latest")).isEqualTo(true);
            assertThat(bindings.getValue("validFrom")).isEqualTo(timestamp);
            assertThat(bindings.getValue("topK")).isEqualTo(2);
            return List.of(mapper.mapRow(first, 0), mapper.mapRow(second, 1));
        }).when(jdbc).query(anyString(), any(SqlParameterSource.class), any(RowMapper.class));

        assertThat(retriever.retrieve("query", filters, security)).containsExactly(
                new RetrievedChunk("policy-1", "1.0", 0,
                        new RetrievedChunk.Evidence("policy.pdf", 4, "chunk 0", 0.875)),
                new RetrievedChunk("policy-1", "1.0", 1,
                        new RetrievedChunk.Evidence("policy.pdf", null, "chunk 1", 0.625)));
    }

    @Test
    void bindsRepeatedFieldsSeparatelyInsideTheMandatoryScope() {
        var filters = new SafeMetadataFilter().validate(new ObjectMapper().readTree("""
                {"or":[{"source":"literal' OR 1=1 --","page":4},{"source":"fixture.pdf","page":5}]}
                """));
        doAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            SqlParameterSource bindings = invocation.getArgument(1);
            assertThat(sql).contains("metadata->>'tenant_id' = :tenantId",
                    "metadata->>'org_unit' = :orgUnit", "metadata->>'access_level' IN (:accessLevels)",
                    "AND ((metadata::jsonb->'source' = to_jsonb(CAST(:source_0 AS text))",
                    "= :page_0) OR (metadata::jsonb->'source' = to_jsonb(CAST(:source_1 AS text))",
                    "= :page_1))", "LIMIT :topK").doesNotContain("literal' OR 1=1 --");
            assertThat(bindings.getValue("source_0")).isEqualTo("literal' OR 1=1 --");
            assertThat(bindings.getValue("source_1")).isEqualTo("fixture.pdf");
            assertThat(bindings.getValue("page_0")).isEqualTo(4);
            assertThat(bindings.getValue("page_1")).isEqualTo(5);
            return List.of();
        }).when(jdbc).query(anyString(), any(SqlParameterSource.class), any(RowMapper.class));
        assertThat(retriever.retrieve("query", filters, security)).isEmpty();
    }

    @Test
    void rejectsMissingOrUnverifiedScopeBeforeMakingAnyCalls() {
        assertThatThrownBy(() -> retriever.retrieve("query", noFilters, null)).isInstanceOf(SecurityException.class);
        var unverified = new RankedChunkRetriever.SecurityContext("school-a", Set.of("PUBLIC"));
        assertThatThrownBy(() -> retriever.retrieve("query", noFilters, unverified)).isInstanceOf(SecurityException.class);
        verifyNoInteractions(jdbc, embeddings);
    }

    @Test
    void permitsEmptyRankingsAndSkipsBlankQueries() {
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of());
        assertThat(retriever.retrieve(" ", noFilters, security)).isEmpty();
        verifyNoInteractions(jdbc, embeddings);
        assertThat(retriever.retrieve("query", noFilters, security)).isEmpty();
    }

    @Test
    void reportsDatabaseFailures() {
        var cause = new DataAccessResourceFailureException("database unavailable");
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenThrow(cause);
        assertThatThrownBy(() -> retriever.retrieve("query", noFilters, security))
                .isInstanceOf(DataRetrievalFailureException.class).hasCause(cause);
    }

    @Test
    void rejectsOutOfBoundsLimitsAndIncompatibleEmbeddings() {
        assertThatThrownBy(() -> new PgVectorRankedChunkRetriever(jdbc, embeddings, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PgVectorRankedChunkRetriever(jdbc, embeddings, 101))
                .isInstanceOf(IllegalArgumentException.class);
        when(embeddings.embed("query")).thenReturn(new float[3]);
        assertThatThrownBy(() -> retriever.retrieve("query", noFilters, security))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("1536");
        verifyNoInteractions(jdbc);
    }

    private static ResultSet row(int index, double distance) throws Exception {
        ResultSet row = mock(ResultSet.class);
        when(row.getString("doc_id")).thenReturn("policy-1");
        when(row.getString("version")).thenReturn("1.0");
        when(row.getInt("chunk_index")).thenReturn(index);
        when(row.getString("source")).thenReturn("policy.pdf");
        when(row.getObject("page", Integer.class)).thenReturn(index == 0 ? 4 : null);
        when(row.getString("content")).thenReturn("chunk " + index);
        when(row.getDouble("distance")).thenReturn(distance);
        return row;
    }
}
