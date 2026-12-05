package com.edupulse.audit.pipeline;

import com.edupulse.audit.grounding.GroundedAnswer;
import com.edupulse.audit.grounding.GroundedAnswerService;
import com.edupulse.audit.grounding.GroundingProperties;
import com.edupulse.audit.postretrieval.Chunk;
import com.edupulse.audit.postretrieval.ChunkNeighborLookup;
import com.edupulse.audit.postretrieval.RetrievalScope;
import com.edupulse.audit.rerank.RerankScorer;
import com.edupulse.audit.rerank.RerankingService;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class RagPipelineTest {

    private static final double MIN = 0.35;

    private final AtomicInteger rerankCalls = new AtomicInteger();
    private final AtomicInteger llmCalls = new AtomicInteger();
    private final List<String> lookupTenants = new ArrayList<>();
    private String prompt;

    private static RetrievalScope scope(String tenant) {
        return RetrievalScope.forUser(tenant, "finance");
    }

    private static Chunk chunk(int index, String text) {
        return new Chunk("gdpr", "1", index, "gdpr.pdf", 10 + index, text);
    }

    private RagPipeline pipeline(RerankScorer scorer, String llmReply) {
        ChunkNeighborLookup db = (doc, version, index) -> index == 3
                ? Optional.of(chunk(3, "Neighbor text before the hit.")) : Optional.empty();
        return new RagPipeline(
                new RerankingService(scorer, 20, 5),
                scope -> {
                    lookupTenants.add(scope.tenantId());
                    return db;
                },
                new GroundedAnswerService((system, user) -> {
                    llmCalls.incrementAndGet();
                    prompt = user;
                    return llmReply;
                }, new GroundingProperties(MIN, null)),
                new PipelineProperties(1, 3000, 20), MIN);
    }

    private RerankScorer countingScorer(List<RerankScorer.Score> scores) {
        return (q, docs) -> {
            rerankCalls.incrementAndGet();
            return scores;
        };
    }

    @Test
    void answersFromRerankedChunkStitchedWithItsNeighbor() {
        var retrieved = List.of(new RetrievedChunk(chunk(9, "Unrelated provision."), 0.80),
                new RetrievedChunk(chunk(4, "The controller shall notify within 72 hours."), 0.70));
        // the reranker prefers the second chunk
        var pipeline = pipeline(countingScorer(List.of(new RerankScorer.Score(1, 0.9), new RerankScorer.Score(0, 0.2))),
                "Within 72 hours [1].");

        GroundedAnswer answer = pipeline.answer("How fast must a breach be reported?", scope("tenant-a"), retrieved);

        assertThat(answer.refused()).isFalse();
        assertThat(answer.citations()).hasSize(1);
        assertThat(answer.citations().get(0).source()).isEqualTo("gdpr.pdf");
        // the neighbor (chunk 3) was added in front of the hit (chunk 4) and the best hit ranks first
        assertThat(prompt).contains("[1] Source: gdpr.pdf").contains("Neighbor text before the hit.")
                .contains("72 hours");
        assertThat(prompt.indexOf("Neighbor text")).isLessThan(prompt.indexOf("72 hours"));
        assertThat(lookupTenants).containsExactly("tenant-a");
    }

    @Test
    void nothingAboveTheThresholdRefusesWithoutRerankingOrCallingTheModel() {
        var retrieved = List.of(new RetrievedChunk(chunk(1, "text"), 0.10), new RetrievedChunk(chunk(2, "text"), 0.05));

        GroundedAnswer answer = pipeline(countingScorer(List.of()), "never [1]").answer("What is the capital of France?",
                scope("t"), retrieved);

        assertThat(answer.refused()).isTrue();
        assertThat(rerankCalls.get()).isZero();
        assertThat(llmCalls.get()).isZero();
        assertThat(lookupTenants).isEmpty();
    }

    @Test
    void emptyRetrievalIsRefused() {
        assertThat(pipeline(countingScorer(List.of()), "x [1]").answer("q", scope("t"), List.of()).refused()).isTrue();
        assertThat(llmCalls.get()).isZero();
    }

    @Test
    void rerankerFailureStillAnswersFromRetrievalOrder() {
        RerankScorer broken = (q, docs) -> {
            throw new IllegalStateException("rerank down");
        };
        var retrieved = List.of(new RetrievedChunk(chunk(4, "The controller shall notify within 72 hours."), 0.70));

        GroundedAnswer answer = pipeline(broken, "72 hours [1]").answer("q", scope("t"), retrieved);

        assertThat(answer.refused()).isFalse();
        assertThat(prompt).contains("72 hours");
    }

    @Test
    void lowSimilarityChunksNeverReachTheReranker() {
        List<Integer> sent = new ArrayList<>();
        RerankScorer scorer = (q, docs) -> {
            sent.add(docs.size());
            return List.of(new RerankScorer.Score(0, 1.0));
        };
        var retrieved = List.of(new RetrievedChunk(chunk(4, "good"), 0.70), new RetrievedChunk(chunk(5, "noise"), 0.10));

        pipeline(scorer, "good [1]").answer("q", scope("t"), retrieved);

        assertThat(sent).containsExactly(1);
        assertThat(prompt).doesNotContain("noise");
    }
}
