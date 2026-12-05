package com.edupulse.audit.pipeline;

import com.edupulse.audit.postretrieval.Chunk;

/** A chunk returned by retrieval with its similarity to the question (0..1, higher is closer). */
public record RetrievedChunk(Chunk chunk, double similarity) {
}
