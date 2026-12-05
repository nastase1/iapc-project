package com.edupulse.rag.retrieval;

/** A retrieval hit whose position in the returned list supplies its rank. */
public record RetrievedChunk(String docId, String version, int chunkIndex, Evidence evidence) {
    public RetrievedChunk(String docId, String version, int chunkIndex) {
        this(docId, version, chunkIndex, null);
    }

    /** Cosine similarity for the search that returned this hit, independently of its RRF score. */
    public record Evidence(String source, Integer page, String text, double cosineSimilarity) {}
}
