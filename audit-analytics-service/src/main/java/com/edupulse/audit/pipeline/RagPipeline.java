package com.edupulse.audit.pipeline;

import com.edupulse.audit.grounding.GroundedAnswer;
import com.edupulse.audit.grounding.GroundedAnswerService;
import com.edupulse.audit.grounding.ScoredPassage;
import com.edupulse.audit.postretrieval.Chunk;
import com.edupulse.audit.postretrieval.ChunkNeighborLookup;
import com.edupulse.audit.postretrieval.NeighborStitcher;
import com.edupulse.audit.postretrieval.Passage;
import com.edupulse.audit.postretrieval.RetrievalScope;
import com.edupulse.audit.rerank.RerankingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Post-retrieval and generation, in order: similarity prefilter, rerank (top-N to top-k), neighbor stitching,
 * grounded answer. Retrieval itself (hybrid search, metadata filters) happens before this class.
 * <ul>
 *     <li>Chunks under the grounding similarity threshold are dropped first, so a question with no evidence
 *     costs neither a rerank call nor an LLM call.</li>
 *     <li>Neighbors are read through a lookup restricted to the request's scope.</li>
 *     <li>A stitched passage inherits the best similarity of the retrieved chunks it contains.</li>
 * </ul>
 */
public class RagPipeline {

    private static final Logger log = LoggerFactory.getLogger(RagPipeline.class);

    private final RerankingService reranker;
    private final Function<RetrievalScope, ChunkNeighborLookup> lookupForScope;
    private final GroundedAnswerService grounding;
    private final PipelineProperties props;
    private final double minSimilarity;

    public RagPipeline(RerankingService reranker, Function<RetrievalScope, ChunkNeighborLookup> lookupForScope,
                       GroundedAnswerService grounding, PipelineProperties props, double minSimilarity) {
        this.reranker = reranker;
        this.lookupForScope = lookupForScope;
        this.grounding = grounding;
        this.props = props;
        this.minSimilarity = minSimilarity;
    }

    /** @param retrieved retrieval output, best first */
    public GroundedAnswer answer(String question, RetrievalScope scope, List<RetrievedChunk> retrieved) {
        return run(question, scope, retrieved).answer();
    }

    /** Like {@link #answer} but also returns the passages sent to the model, for the audit trail. */
    public GroundedAnswerService.Result run(String question, RetrievalScope scope, List<RetrievedChunk> retrieved) {
        List<RetrievedChunk> relevant = retrieved.stream().filter(r -> r.similarity() >= minSimilarity).toList();
        if (relevant.isEmpty()) {
            log.info("No retrieved chunk above similarity {} ({} retrieved): refusing early", minSimilarity,
                    retrieved.size());
            return grounding.answerWithContext(question, List.of());
        }
        Map<String, Double> similarity = new HashMap<>();
        for (RetrievedChunk r : relevant) {
            similarity.merge(key(r.chunk()), r.similarity(), Math::max);
        }

        List<Chunk> top = reranker.rerank(question, relevant.stream().map(RetrievedChunk::chunk).toList());

        NeighborStitcher stitcher = new NeighborStitcher(lookupForScope.apply(scope),
                NeighborStitcher.APPROX_TOKENS, props.minOverlapChars());
        List<Passage> passages = stitcher.stitch(top, props.stitchWindow(), props.tokenBudget());

        List<ScoredPassage> scored = passages.stream()
                .map(p -> new ScoredPassage(p, bestSimilarity(p, similarity)))
                .toList();
        return grounding.answerWithContext(question, scored);
    }

    private static double bestSimilarity(Passage p, Map<String, Double> similarity) {
        double best = 0;
        for (int index = p.firstChunkIndex(); index <= p.lastChunkIndex(); index++) {
            best = Math.max(best, similarity.getOrDefault(key(p.docId(), p.version(), index), 0.0));
        }
        return best;
    }

    private static String key(Chunk c) {
        return key(c.docId(), c.version(), c.chunkIndex());
    }

    private static String key(String docId, String version, int chunkIndex) {
        return docId + "\u0000" + version + "\u0000" + chunkIndex;
    }
}
