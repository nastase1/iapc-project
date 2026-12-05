package com.edupulse.rag.retrieval;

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
    List<RetrievedChunk> retrieve(String query, SafeMetadataFilter.Conjunction filters, SecurityContext security);

    final class SecurityContext {
        private final String tenantId;
        private final Set<String> accessLevels;
        private final String orgUnit;

        /** Unverified context for test and non-production retrievers. */
        public SecurityContext(String tenantId, Set<String> accessLevels) {
            this(tenantId, accessLevels, null);
        }

        private SecurityContext(String tenantId, Set<String> accessLevels, String orgUnit) {
            if (tenantId == null || tenantId.isBlank()) {
                throw new IllegalArgumentException("A trusted tenant ID is required.");
            }
            this.tenantId = tenantId;
            this.accessLevels = Set.copyOf(Objects.requireNonNull(accessLevels));
            this.orgUnit = orgUnit;
        }

        static SecurityContext verified(RetrievalIdentityVerifier.Identity identity) {
            return new SecurityContext(identity.tenantId(), Set.of("PUBLIC"), identity.orgUnit());
        }

        public String tenantId() { return tenantId; }

        public Set<String> accessLevels() { return accessLevels; }

        String orgUnit() { return orgUnit; }
    }
}
