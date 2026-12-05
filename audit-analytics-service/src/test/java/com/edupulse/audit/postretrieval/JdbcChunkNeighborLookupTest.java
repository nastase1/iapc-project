package com.edupulse.audit.postretrieval;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.ResultSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcChunkNeighborLookupTest {

    private static final RetrievalScope SCOPE = RetrievalScope.forUser("tenant-a", "finance");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    @Test
    @SuppressWarnings("unchecked")
    void queryIsRestrictedToDocVersionTenantOrgUnitAccessLevelAndChunkIndex() {
        when(jdbc.query(any(String.class), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

        new JdbcChunkNeighborLookup(jdbc, SCOPE).find("doc-1", "2", 7);

        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).query(eq(JdbcChunkNeighborLookup.sql(1)), any(RowMapper.class), args.capture());
        assertThat(args.getValue()).containsExactly("doc-1", "2", "tenant-a", "finance", "PUBLIC", "7");
        assertThat(JdbcChunkNeighborLookup.sql(1)).contains("tenant_id", "org_unit", "access_level", "doc_id",
                "version", "chunk_index", "json_typeof(metadata->'tenant_id') = 'string'");
    }

    @Test
    @SuppressWarnings("unchecked")
    void severalAccessLevelsAreAllBound() {
        when(jdbc.query(any(String.class), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());
        var scope = new RetrievalScope("t", "ou", Set.of("PUBLIC", "INTERNAL"));

        new JdbcChunkNeighborLookup(jdbc, scope).find("d", "1", 0);

        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).query(eq(JdbcChunkNeighborLookup.sql(2)), any(RowMapper.class), args.capture());
        assertThat(args.getValue()).containsExactly("d", "1", "t", "ou", "INTERNAL", "PUBLIC", "0");
        assertThat(JdbcChunkNeighborLookup.sql(2)).contains("IN (?, ?)");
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

        Optional<Chunk> chunk = new JdbcChunkNeighborLookup(jdbc, SCOPE).find("doc-1", "2", 3);

        assertThat(chunk).contains(new Chunk("doc-1", "2", 3, "gdpr.pdf", 12, "Article 33 text"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void missingRowAndNegativeIndexGiveEmpty() {
        when(jdbc.query(any(String.class), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());
        var lookup = new JdbcChunkNeighborLookup(jdbc, SCOPE);

        assertThat(lookup.find("d", "1", 99)).isEmpty();
        assertThat(lookup.find("d", "1", -1)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void databaseFailureDegradesToNoNeighbor() {
        when(jdbc.query(any(String.class), any(RowMapper.class), any(Object[].class)))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        assertThat(new JdbcChunkNeighborLookup(jdbc, SCOPE).find("d", "1", 1)).isEmpty();
    }

    @Test
    void scopeIsRequiredAndValidated() {
        assertThatThrownBy(() -> new JdbcChunkNeighborLookup(jdbc, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RetrievalScope.forUser(" ", "finance")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RetrievalScope.forUser("t", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetrievalScope("t", "ou", Set.of())).isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * Real-database check, skipped unless EDUPULSE_IT_DB is set to the JDBC URL of the pgvector container
     * (for example jdbc:postgresql://localhost:5434/edupulse_db). Inserts and removes its own rows.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "EDUPULSE_IT_DB", matches = ".+")
    void againstRealPostgresRespectsTenantOrgUnitAccessLevelAndVersion() {
        var ds = new DriverManagerDataSource(System.getenv("EDUPULSE_IT_DB"), "postgres", "postgres");
        var real = new JdbcTemplate(ds);
        real.execute("CREATE TABLE IF NOT EXISTS vector_store (id uuid DEFAULT uuid_generate_v4() PRIMARY KEY, "
                + "content text, metadata json, embedding vector(1536))");
        String doc = "it-" + System.nanoTime();
        try {
            insert(real, doc, "1", "tenant-a", "finance", "PUBLIC", 0, "first");
            insert(real, doc, "1", "tenant-a", "finance", "PUBLIC", 1, "second");
            insert(real, doc, "2", "tenant-a", "finance", "PUBLIC", 1, "other version");
            insert(real, doc, "1", "tenant-b", "finance", "PUBLIC", 2, "other tenant");
            insert(real, doc, "1", "tenant-a", "legal", "PUBLIC", 3, "other org unit");
            insert(real, doc, "1", "tenant-a", "finance", "RESTRICTED", 4, "higher clearance");
            real.update("INSERT INTO vector_store (content, metadata) VALUES (?, ?::json)", "numeric tenant",
                    "{\"doc_id\":\"" + doc + "\",\"version\":\"1\",\"tenant_id\":5,\"org_unit\":\"finance\","
                            + "\"access_level\":\"PUBLIC\",\"chunk_index\":5}");

            var lookup = new JdbcChunkNeighborLookup(real, SCOPE);

            assertThat(lookup.find(doc, "1", 1)).map(Chunk::text).contains("second");
            assertThat(lookup.find(doc, "2", 1)).map(Chunk::text).contains("other version");
            assertThat(lookup.find(doc, "1", 9)).isEmpty();
            assertThat(lookup.find(doc, "1", 2)).as("other tenant").isEmpty();
            assertThat(lookup.find(doc, "1", 3)).as("other org unit").isEmpty();
            assertThat(lookup.find(doc, "1", 4)).as("higher access level").isEmpty();
            assertThat(new JdbcChunkNeighborLookup(real, RetrievalScope.forUser("5", "finance")).find(doc, "1", 5))
                    .as("tenant_id stored as a JSON number").isEmpty();
            assertThat(new JdbcChunkNeighborLookup(real, new RetrievalScope("tenant-a", "finance",
                    Set.of("PUBLIC", "RESTRICTED"))).find(doc, "1", 4)).map(Chunk::text).contains("higher clearance");
        } finally {
            real.update("DELETE FROM vector_store WHERE metadata->>'doc_id' = ?", doc);
        }
    }

    private static void insert(JdbcTemplate jdbc, String doc, String version, String tenant, String orgUnit,
                               String access, int index, String text) {
        String meta = String.format("{\"doc_id\":\"%s\",\"version\":\"%s\",\"tenant_id\":\"%s\",\"org_unit\":\"%s\","
                + "\"access_level\":\"%s\",\"chunk_index\":%d,\"source\":\"it.pdf\",\"page\":1}",
                doc, version, tenant, orgUnit, access, index);
        jdbc.update("INSERT INTO vector_store (content, metadata) VALUES (?, ?::json)", text, meta);
    }
}
