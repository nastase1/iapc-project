package com.edupulse.audit.postretrieval;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Creates the scope-restricted neighbor lookup for one request. */
@Component
public class ChunkNeighborLookupFactory {

    private final JdbcTemplate jdbc;

    public ChunkNeighborLookupFactory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public ChunkNeighborLookup forScope(RetrievalScope scope) {
        return new JdbcChunkNeighborLookup(jdbc, scope);
    }
}
