package com.edupulse.audit.client;

import com.edupulse.audit.pipeline.RetrievedChunk;
import com.edupulse.audit.postretrieval.Chunk;

/**
 * One retrieved chunk as returned by {@code POST /internal/rag/retrieve}.
 *
 * @param cosineSimilarity raw cosine score of the search that returned the chunk; it can be negative
 */
public record RagCandidate(String docId, String version, int chunkIndex, String source, Integer page, String text,
                           double cosineSimilarity) {

    /** @return whether the fields the pipeline relies on are present and sane */
    public boolean isUsable() {
        return notBlank(docId) && notBlank(version) && notBlank(source) && notBlank(text)
                && chunkIndex >= 0 && Double.isFinite(cosineSimilarity);
    }

    /**
     * The pipeline works with a similarity in [0, 1]; a negative cosine is clamped to 0 (interim mapping agreed with
     * rag-query-service, to be verified against the golden set).
     */
    public RetrievedChunk toRetrievedChunk() {
        double similarity = Math.max(0.0, Math.min(1.0, cosineSimilarity));
        return new RetrievedChunk(new Chunk(docId, version, chunkIndex, source, page, text), similarity);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
