package com.edupulse.rag.retrieval;

import com.edupulse.rag.preretrieval.SafeMetadataFilter;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.StringJoiner;

public final class PgVectorRankedChunkRetriever implements RankedChunkRetriever {
    static final int DIMENSIONS = 1536;
    private static final String CHUNK_INDEX = """
            CASE WHEN json_typeof(metadata->'chunk_index') = 'number'
                      AND pg_input_is_valid(metadata->>'chunk_index', 'integer')
                 THEN CAST(metadata->>'chunk_index' AS integer) END
            """.strip();
    private static final String PAGE = """
            CASE WHEN json_typeof(metadata->'page') = 'number'
                      AND pg_input_is_valid(metadata->>'page', 'integer')
                 THEN CAST(metadata->>'page' AS integer) END
            """.strip();
    private static final String VALID_FROM = """
            CASE WHEN json_typeof(metadata->'valid_from') = 'string'
                      AND metadata->>'valid_from' ~ '(Z|[+-][0-9]{2}:[0-9]{2})$'
                      AND pg_input_is_valid(metadata->>'valid_from', 'timestamp with time zone')
                 THEN CAST(metadata->>'valid_from' AS timestamptz) END
            """.strip();
    private static final String SELECT = """
            SELECT metadata->>'doc_id' AS doc_id, metadata->>'version' AS version,
                   %s AS chunk_index, metadata->>'source' AS source, %s AS page, content,
                   embedding <=> CAST(:embedding AS vector) AS distance
            FROM public.vector_store
            WHERE metadata->>'tenant_id' = :tenantId
              AND metadata->>'org_unit' = :orgUnit
              AND metadata->>'access_level' IN (:accessLevels)
              AND json_typeof(metadata->'tenant_id') = 'string'
              AND json_typeof(metadata->'org_unit') = 'string'
              AND json_typeof(metadata->'access_level') = 'string'
              AND json_typeof(metadata->'doc_id') = 'string'
              AND json_typeof(metadata->'version') = 'string'
              AND btrim(metadata->>'doc_id') <> ''
              AND btrim(metadata->>'version') <> ''
              AND (%s) >= 0
              AND embedding IS NOT NULL AND vector_norm(embedding) > 0
            """.formatted(CHUNK_INDEX, PAGE, CHUNK_INDEX);

    private final NamedParameterJdbcOperations jdbc;
    private final EmbeddingModel embeddings;
    private final int topK;

    PgVectorRankedChunkRetriever(NamedParameterJdbcOperations jdbc, EmbeddingModel embeddings, int topK) {
        if (topK < 1 || topK > 100) {
            throw new IllegalArgumentException("rag.retrieval.top-k must be between 1 and 100.");
        }
        this.jdbc = jdbc;
        this.embeddings = embeddings;
        this.topK = topK;
    }

    @Override
    public List<RetrievedChunk> retrieve(String query, SafeMetadataFilter.Filter filters, SecurityContext security) {
        if (security == null || security.orgUnit() == null || security.accessLevels().isEmpty()) {
            throw new SecurityException("A verified retrieval identity is required.");
        }
        Objects.requireNonNull(filters, "Validated metadata filters are required.");
        if (query == null || query.isBlank()) {
            return List.of();
        }

        var parameters = new MapSqlParameterSource()
                .addValue("tenantId", security.tenantId())
                .addValue("orgUnit", security.orgUnit())
                .addValue("accessLevels", security.accessLevels())
                .addValue("embedding", vectorLiteral(embeddings.embed(query)))
                .addValue("topK", topK);
        var sql = new StringBuilder(SELECT);
        appendPublicFilters(sql, parameters, filters);
        sql.append("ORDER BY distance ASC, id ASC LIMIT :topK");

        try {
            return jdbc.query(sql.toString(), parameters, (rs, row) -> new RetrievedChunk(
                    rs.getString("doc_id"), rs.getString("version"), rs.getInt("chunk_index"),
                    new RetrievedChunk.Evidence(rs.getString("source"), rs.getObject("page", Integer.class),
                            rs.getString("content"), 1.0 - rs.getDouble("distance"))));
        } catch (DataAccessException ex) {
            throw new DataRetrievalFailureException("Pgvector chunk retrieval failed.", ex);
        }
    }

    private static void appendPublicFilters(StringBuilder sql, MapSqlParameterSource parameters,
                                            SafeMetadataFilter.Filter filters) {
        switch (filters) {
            case SafeMetadataFilter.Conjunction clause -> {
                String predicate = conjunction(clause, parameters, "");
                if (!predicate.isEmpty()) {
                    sql.append("AND ").append(predicate).append('\n');
                }
            }
            case SafeMetadataFilter.Group group -> {
                var clauses = new StringJoiner(" " + group.operator().name() + " ", "AND (", ")\n");
                for (int i = 0; i < group.clauses().size(); i++) {
                    clauses.add("(" + conjunction(group.clauses().get(i), parameters, "_" + i) + ")");
                }
                sql.append(clauses);
            }
        }
    }

    private static String conjunction(SafeMetadataFilter.Conjunction clause, MapSqlParameterSource parameters,
                                      String suffix) {
        List<String> predicates = new ArrayList<>();
        addFilter(predicates, parameters, "metadata::jsonb->'doc_id' = to_jsonb(CAST(:%s AS text))",
                "docId" + suffix, clause.docId());
        addFilter(predicates, parameters, "metadata::jsonb->'source' = to_jsonb(CAST(:%s AS text))",
                "source" + suffix, clause.source());
        addFilter(predicates, parameters, "metadata::jsonb->'version' = to_jsonb(CAST(:%s AS text))",
                "version" + suffix, clause.version());
        addFilter(predicates, parameters, "(" + PAGE + ") = :%s", "page" + suffix, clause.page());
        addFilter(predicates, parameters, "metadata::jsonb->'is_latest' = to_jsonb(CAST(:%s AS boolean))",
                "latest" + suffix, clause.isLatest());
        addFilter(predicates, parameters, "(" + VALID_FROM + ") = :%s", "validFrom" + suffix, clause.validFrom());
        return String.join(" AND ", predicates);
    }

    private static void addFilter(List<String> predicates, MapSqlParameterSource parameters, String predicate,
                                  String parameter, Object value) {
        if (value != null) {
            predicates.add(predicate.formatted(parameter));
            parameters.addValue(parameter, value);
        }
    }

    private static String vectorLiteral(float[] embedding) {
        if (embedding == null || embedding.length != DIMENSIONS) {
            throw new IllegalStateException("The embedding model must return 1536 dimensions.");
        }
        boolean nonzero = false;
        var literal = new StringJoiner(",", "[", "]");
        for (float value : embedding) {
            if (!Float.isFinite(value)) {
                throw new IllegalStateException("The embedding model returned a non-finite value.");
            }
            nonzero |= value != 0;
            literal.add(Float.toString(value));
        }
        if (!nonzero) {
            throw new IllegalStateException("The embedding model returned a zero vector.");
        }
        return literal.toString();
    }
}
