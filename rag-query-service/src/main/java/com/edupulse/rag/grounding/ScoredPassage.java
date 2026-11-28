package com.edupulse.rag.grounding;

import com.edupulse.rag.postretrieval.Passage;

/** A context passage with its similarity to the question (0..1, higher is closer). */
public record ScoredPassage(Passage passage, double similarity) {
}
