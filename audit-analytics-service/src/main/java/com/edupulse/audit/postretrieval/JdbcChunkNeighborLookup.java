package com.edupulse.audit.postretrieval;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Reads neighbor chunks from the pgvector table written by the ingestion service ({@code vector_store}, with the
 * {@code doc_id}, {@code version}, {@code chunk_index}, {@code tenant_id}, {@code org_unit} and {@code access_level}
 * keys in the {@code metadata} column).
 * <p>
 * Always restricted to one {@link RetrievalScope}: the table holds every organization, so a lookup without tenant,
 * org-unit and access-level filters could leak text across tenants or clearance levels. The scope keys must also be
 * JSON strings (a number or array such as {@code "tenant_id": 5} never matches), as in the search query of
 * {@code rag-query-service}. An instance is created per request.
 * <p>
 * A database failure is logged and treated as "no neighbor": the answer is built from the retrieved chunks
 * alone instead of failing the query.
 */
public class JdbcChunkNeighborLookup implements ChunkNeighborLookup {

    private static final Logger log = LoggerFactory.getLogger(JdbcChunkNeighborLookup.class);

    private final JdbcTemplate jdbc;
    private final RetrievalScope scope;
    private final List<String> accessLevels;
    private final String sql;

    public JdbcChunkNeighborLookup(JdbcTemplate jdbc, RetrievalScope scope) {
        if (scope == null) {
            throw new IllegalArgumentException("A retrieval scope is required.");
        }
        this.jdbc = jdbc;
        this.scope = scope;
        this.accessLevels = List.copyOf(new TreeSet<>(scope.accessLevels()));
        this.sql = sql(accessLevels.size());
    }

    static String sql(int accessLevelCount) {
        String placeholders = String.join(", ", java.util.Collections.nCopies(accessLevelCount, "?"));
        return """
                SELECT content, metadata->>'source' AS source, metadata->>'page' AS page
                FROM vector_store
                WHERE metadata->>'doc_id' = ? AND metadata->>'version' = ?
                  AND metadata->>'tenant_id' = ? AND metadata->>'org_unit' = ?
                  AND metadata->>'access_level' IN (%s)
                  AND json_typeof(metadata->'tenant_id') = 'string'
                  AND json_typeof(metadata->'org_unit') = 'string'
                  AND json_typeof(metadata->'access_level') = 'string'
                  AND metadata->>'chunk_index' = ?
                LIMIT 1""".formatted(placeholders);
    }

    @Override
    public Optional<Chunk> find(String docId, String version, int chunkIndex) {
        if (chunkIndex < 0) {
            return Optional.empty();
        }
        List<Object> args = new ArrayList<>();
        args.add(docId);
        args.add(version);
        args.add(scope.tenantId());
        args.add(scope.orgUnit());
        args.addAll(accessLevels);
        args.add(String.valueOf(chunkIndex));
        try {
            List<Chunk> rows = jdbc.query(sql, (rs, n) -> new Chunk(docId, version, chunkIndex,
                    rs.getString("source"), parsePage(rs.getString("page")), rs.getString("content")), args.toArray());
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
