package com.edupulse.rag.pipeline;

import com.edupulse.rag.postretrieval.Chunk;

/** A chunk returned by retrieval with its similarity to the question (0..1, higher is closer). */
public record RetrievedChunk(Chunk chunk, double similarity) {
}
