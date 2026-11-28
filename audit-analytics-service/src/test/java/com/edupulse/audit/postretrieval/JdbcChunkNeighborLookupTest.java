package com.edupulse.audit.postretrieval;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.ResultSet;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcChunkNeighborLookupTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    @Test
    @SuppressWarnings("unchecked")
    void queryIsScopedToDocVersionTenantAndChunkIndex() {
        when(jdbc.query(any(String.class), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

        new JdbcChunkNeighborLookup(jdbc, "tenant-a").find("doc-1", "2", 7);

        verify(jdbc).query(eq(JdbcChunkNeighborLookup.SQL), any(RowMapper.class),
                eq("doc-1"), eq("2"), eq("tenant-a"), eq("7"));
        assertThat(JdbcChunkNeighborLookup.SQL).contains("tenant_id", "doc_id", "version", "chunk_index");
    }

    @Test
    @SuppressWarnings("unchecked")
    void mapsARowToAChunk() throws Exception {
        when(jdbc.query(any(String.class), any(RowMapper.class), any(Object[].class))).thenAnswer(inv -> {
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString("source")).thenReturn("gdpr.pdf");
            when(rs.getString("page")).thenReturn("12");
            when(rs.getString("content")).thenReturn("Article 33 text");
            return List.of(inv.<RowMapper<Chunk>>getArgument(1).mapRow(rs, 0));
        });

        Optional<Chunk> chunk = new JdbcChunkNeighborLookup(jdbc, "t").find("doc-1", "2", 3);

        assertThat(chunk).contains(new Chunk("doc-1", "2", 3, "gdpr.pdf", 12, "Article 33 text"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void missingRowAndNegativeIndexGiveEmpty() {
        when(jdbc.query(any(String.class), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());
        var lookup = new JdbcChunkNeighborLookup(jdbc, "t");

        assertThat(lookup.find("d", "1", 99)).isEmpty();
        assertThat(lookup.find("d", "1", -1)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void databaseFailureDegradesToNoNeighbor() {
        when(jdbc.query(any(String.class), any(RowMapper.class), any(Object[].class)))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        assertThat(new JdbcChunkNeighborLookup(jdbc, "t").find("d", "1", 1)).isEmpty();
    }

    @Test
    void tenantIsRequired() {
        assertThatThrownBy(() -> new JdbcChunkNeighborLookup(jdbc, " ")).isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * Real-database check, skipped unless EDUPULSE_IT_DB is set to the JDBC URL of the pgvector container
     * (for example jdbc:postgresql://localhost:5434/edupulse_db). Inserts and removes its own rows.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "EDUPULSE_IT_DB", matches = ".+")
    void againstRealPostgresRespectsTenantAndVersion() {
        var ds = new DriverManagerDataSource(System.getenv("EDUPULSE_IT_DB"), "postgres", "postgres");
        var real = new JdbcTemplate(ds);
        real.execute("CREATE TABLE IF NOT EXISTS vector_store (id uuid DEFAULT uuid_generate_v4() PRIMARY KEY, "
                + "content text, metadata json, embedding vector(1536))");
        String doc = "it-" + System.nanoTime();
        try {
            insert(real, doc, "1", "tenant-a", 0, "first");
            insert(real, doc, "1", "tenant-a", 1, "second");
            insert(real, doc, "2", "tenant-a", 1, "other version");
            insert(real, doc, "1", "tenant-b", 1, "other tenant");

            var lookup = new JdbcChunkNeighborLookup(real, "tenant-a");

            assertThat(lookup.find(doc, "1", 1)).map(Chunk::text).contains("second");
            assertThat(lookup.find(doc, "2", 1)).map(Chunk::text).contains("other version");
            assertThat(lookup.find(doc, "1", 5)).isEmpty();
            assertThat(new JdbcChunkNeighborLookup(real, "tenant-b").find(doc, "1", 0)).isEmpty();
        } finally {
            real.update("DELETE FROM vector_store WHERE metadata->>'doc_id' = ?", doc);
        }
    }

    private static void insert(JdbcTemplate jdbc, String doc, String version, String tenant, int index, String text) {
        String meta = String.format("{\"doc_id\":\"%s\",\"version\":\"%s\",\"tenant_id\":\"%s\",\"chunk_index\":%d,"
                + "\"source\":\"it.pdf\",\"page\":1}", doc, version, tenant, index);
        jdbc.update("INSERT INTO vector_store (content, metadata) VALUES (?, ?::json)", text, meta);
    }
}
