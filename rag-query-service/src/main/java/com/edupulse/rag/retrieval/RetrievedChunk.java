package com.edupulse.rag.retrieval;

/** Stable identity of a retrieval hit. Its position in the returned list supplies its rank. */
public record RetrievedChunk(String docId, String version, int chunkIndex) {}
