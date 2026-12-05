package com.edupulse.audit.client;

import com.edupulse.audit.pipeline.RetrievedChunk;

import java.util.List;

/**
 * Response of {@code POST /internal/rag/retrieve}: candidates in relevance order (RRF) and whether some of the
 * searches failed ({@code partial}).
 */
public record RagRetrieval(List<RagCandidate> candidates, boolean partial) {

    public RagRetrieval {
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
    }

    /** Usable candidates as pipeline input, order preserved; malformed ones are dropped. */
    public List<RetrievedChunk> toRetrievedChunks() {
        return candidates.stream().filter(RagCandidate::isUsable).map(RagCandidate::toRetrievedChunk).toList();
    }
}
