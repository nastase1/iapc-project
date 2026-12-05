package com.edupulse.audit.rerank;

import java.util.List;

/** Scores documents against a query. Implementations may call an external model and may throw. */
public interface RerankScorer {

    /**
     * @return one result per scored document: index into {@code documents} and relevance score (higher is better)
     */
    List<Score> score(String query, List<String> documents);

    record Score(int index, double relevance) {
    }
}
