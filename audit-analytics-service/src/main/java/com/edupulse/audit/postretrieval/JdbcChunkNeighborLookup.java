package com.edupulse.audit.postretrieval;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Optional;

/**
 * Reads neighbor chunks from the pgvector table written by the ingestion service ({@code vector_store}, with the
 * {@code doc_id}, {@code version}, {@code chunk_index} and {@code tenant_id} keys in the {@code metadata} column).
 * <p>
 * Always scoped to one tenant: the table holds every organization, so a neighbor lookup without the tenant
 * filter could leak text across tenants. An instance is therefore created per request.
 * <p>
 * A database failure is logged and treated as "no neighbor": the answer is built from the retrieved chunks
 * alone instead of failing the query.
 */
public class JdbcChunkNeighborLookup implements ChunkNeighborLookup {

    private static final Logger log = LoggerFactory.getLogger(JdbcChunkNeighborLookup.class);

    static final String SQL = """
            SELECT content, metadata->>'source' AS source, metadata->>'page' AS page
            FROM vector_store
            WHERE metadata->>'doc_id' = ? AND metadata->>'version' = ?
              AND metadata->>'tenant_id' = ? AND metadata->>'chunk_index' = ?
            LIMIT 1""";

    private final JdbcTemplate jdbc;
    private final String tenantId;

    public JdbcChunkNeighborLookup(JdbcTemplate jdbc, String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId is required");
        }
        this.jdbc = jdbc;
        this.tenantId = tenantId;
    }

    @Override
    public Optional<Chunk> find(String docId, String version, int chunkIndex) {
        if (chunkIndex < 0) {
            return Optional.empty();
        }
        try {
            List<Chunk> rows = jdbc.query(SQL, (rs, n) -> new Chunk(docId, version, chunkIndex,
                            rs.getString("source"), parsePage(rs.getString("page")), rs.getString("content")),
                    docId, version, tenantId, String.valueOf(chunkIndex));
            return rows.stream().findFirst();
        } catch (DataAccessException e) {
            log.warn("Neighbor lookup failed doc={} version={} chunk={}: {}", docId, version, chunkIndex, e.getMessage());
            return Optional.empty();
        }
    }

    private static Integer parsePage(String page) {
        try {
            return page == null ? null : Integer.valueOf(page);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
