package com.edupulse.rag.retrieval;

import com.edupulse.rag.postretrieval.Chunk;
import com.edupulse.rag.preretrieval.SafeMetadataFilter;

import java.util.List;
import java.util.Objects;
import java.util.Set;

@FunctionalInterface
public interface RankedChunkRetriever {
    /**
     * Return chunks in relevance order. Enforce trusted access restrictions and validated
     * public filters before ranking. Signal a failed search with a runtime exception.
     */
    List<Chunk> retrieve(String query, SafeMetadataFilter.Conjunction filters, SecurityContext security);

    /** Construct from verified server-side identity and access claims. */
    record SecurityContext(String tenantId, Set<String> accessLevels) {
        public SecurityContext {
            if (tenantId == null || tenantId.isBlank()) {
                throw new IllegalArgumentException("A trusted tenant ID is required.");
            }
            accessLevels = Set.copyOf(Objects.requireNonNull(accessLevels));
        }
    }
}
