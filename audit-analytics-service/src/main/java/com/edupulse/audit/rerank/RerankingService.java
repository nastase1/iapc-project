package com.edupulse.audit.rerank;

import com.edupulse.audit.postretrieval.Chunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Reorders the top-N retrieved chunks with a reranker and keeps the best top-k.
 * Any reranker failure (timeout, HTTP error, malformed response) falls back to the original retrieval
 * order, so a reranker outage degrades quality but never breaks the query.
 */
public class RerankingService {

    private static final Logger log = LoggerFactory.getLogger(RerankingService.class);

    private final RerankScorer scorer;
    private final int topN;
    private final int topK;

    public RerankingService(RerankScorer scorer, int topN, int topK) {
        if (topK < 1 || topN < topK) {
            throw new IllegalArgumentException("require 1 <= topK <= topN");
        }
        this.scorer = scorer;
        this.topN = topN;
        this.topK = topK;
    }

    /** @param retrieved chunks in retrieval order, best first */
    public List<Chunk> rerank(String query, List<Chunk> retrieved) {
        List<Chunk> candidates = retrieved.size() > topN ? retrieved.subList(0, topN) : retrieved;
        if (candidates.isEmpty()) {
            return List.of();
        }
        long start = System.nanoTime();
        try {
            List<RerankScorer.Score> scores = scorer.score(query, candidates.stream().map(Chunk::text).toList());
            List<Chunk> reranked = order(candidates, scores);
            log.info("Reranked {} candidates to top {} in {} ms", candidates.size(), reranked.size(),
                    (System.nanoTime() - start) / 1_000_000);
            return reranked;
        } catch (RuntimeException e) {
            log.warn("Reranker failed after {} ms, falling back to retrieval order: {}",
                    (System.nanoTime() - start) / 1_000_000, e.toString());
            return fallback(candidates);
        }
    }

    private List<Chunk> order(List<Chunk> candidates, List<RerankScorer.Score> scores) {
        if (scores == null || scores.isEmpty()) {
            throw new IllegalStateException("empty rerank response");
        }
        Set<Integer> seen = new HashSet<>();
        for (RerankScorer.Score score : scores) {
            if (score.index() < 0 || score.index() >= candidates.size() || !seen.add(score.index())) {
                throw new IllegalStateException("invalid rerank index " + score.index());
            }
            if (Double.isNaN(score.relevance())) {
                throw new IllegalStateException("NaN relevance for index " + score.index());
            }
        }
        List<RerankScorer.Score> sorted = new ArrayList<>(scores);
        // stable: ties keep the original retrieval order
        sorted.sort(Comparator.comparingDouble(RerankScorer.Score::relevance).reversed()
                .thenComparingInt(RerankScorer.Score::index));
        return sorted.stream().limit(topK).map(s -> candidates.get(s.index())).toList();
    }

    private List<Chunk> fallback(List<Chunk> candidates) {
        return candidates.size() > topK ? List.copyOf(candidates.subList(0, topK)) : List.copyOf(candidates);
    }
}
