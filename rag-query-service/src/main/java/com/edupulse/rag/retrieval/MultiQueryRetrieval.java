package com.edupulse.rag.retrieval;

import com.edupulse.rag.postretrieval.Chunk;
import com.edupulse.rag.preretrieval.MultiQueryExpander;
import com.edupulse.rag.preretrieval.SafeMetadataFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class MultiQueryRetrieval {
    private static final Logger log = LoggerFactory.getLogger(MultiQueryRetrieval.class);
    private final MultiQueryExpander expander;
    private final RankedChunkRetriever retriever;
    private final ReciprocalRankFusion fusion;

    public MultiQueryRetrieval(MultiQueryExpander expander, RankedChunkRetriever retriever,
                               ReciprocalRankFusion fusion) {
        this.expander = expander;
        this.retriever = retriever;
        this.fusion = fusion;
    }

    public Result search(String expandedQuery, SafeMetadataFilter.Conjunction filters,
                         RankedChunkRetriever.SecurityContext security) {
        Objects.requireNonNull(filters);
        Objects.requireNonNull(security);
        List<String> queries = expander.expand(expandedQuery);
        List<List<Chunk>> rankings = new ArrayList<>();
        int failures = 0;
        for (String query : queries) {
            try {
                rankings.add(List.copyOf(retriever.retrieve(query, filters, security)));
            } catch (RuntimeException ex) {
                failures++;
                log.debug("Ranked chunk retrieval failed ({})", ex.getClass().getSimpleName());
            }
        }
        long start = System.nanoTime();
        List<ReciprocalRankFusion.ScoredChunk> chunks = fusion.fuse(rankings);
        long fusionNanos = System.nanoTime() - start;
        log.debug("RRF took {} ns, retrievalCalls={}, failedCalls={}", fusionNanos, queries.size(), failures);
        return new Result(queries, chunks, failures, fusionNanos);
    }

    public record Result(List<String> searchQueries, List<ReciprocalRankFusion.ScoredChunk> chunks,
                         int failedCalls, long fusionNanos) {}
}
