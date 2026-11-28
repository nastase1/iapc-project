package com.edupulse.audit.grounding;

import com.edupulse.audit.postretrieval.Passage;

/** A context passage with its similarity to the question (0..1, higher is closer). */
public record ScoredPassage(Passage passage, double similarity) {
}
