package com.edupulse.audit.rerank;

import com.edupulse.audit.postretrieval.Chunk;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RerankingServiceTest {

    private static List<Chunk> chunks(int n) {
        return IntStream.range(0, n).mapToObj(i -> new Chunk("d", "1", i, "s.pdf", 1, "text " + i)).toList();
    }

    private static List<Integer> indexes(List<Chunk> result) {
        return result.stream().map(Chunk::chunkIndex).toList();
    }

    @Test
    void reordersByRelevanceAndKeepsTopK() {
        RerankScorer scorer = (q, docs) -> List.of(new RerankScorer.Score(0, 0.1), new RerankScorer.Score(1, 0.9),
                new RerankScorer.Score(2, 0.5), new RerankScorer.Score(3, 0.7));
        var service = new RerankingService(scorer, 20, 2);

        assertThat(indexes(service.rerank("q", chunks(4)))).containsExactly(1, 3);
    }

    @Test
    void sendsOnlyTopNCandidates() {
        int[] sent = new int[1];
        RerankScorer scorer = (q, docs) -> {
            sent[0] = docs.size();
            return List.of(new RerankScorer.Score(0, 1.0));
        };
        new RerankingService(scorer, 20, 5).rerank("q", chunks(50));

        assertThat(sent[0]).isEqualTo(20);
    }

    @Test
    void fallsBackToOriginalOrderWhenScorerThrows() {
        RerankScorer scorer = (q, docs) -> {
            throw new IllegalStateException("timeout");
        };
        var service = new RerankingService(scorer, 20, 3);

        assertThat(indexes(service.rerank("q", chunks(10)))).containsExactly(0, 1, 2);
    }

    @Test
    void fallsBackOnOutOfRangeDuplicateOrEmptyResponses() {
        var outOfRange = new RerankingService((q, d) -> List.of(new RerankScorer.Score(9, 1.0)), 20, 2);
        var duplicate = new RerankingService(
                (q, d) -> List.of(new RerankScorer.Score(1, 1.0), new RerankScorer.Score(1, 0.5)), 20, 2);
        var empty = new RerankingService((q, d) -> List.of(), 20, 2);
        var nan = new RerankingService((q, d) -> List.of(new RerankScorer.Score(1, Double.NaN)), 20, 2);

        for (var service : List.of(outOfRange, duplicate, empty, nan)) {
            assertThat(indexes(service.rerank("q", chunks(5)))).containsExactly(0, 1);
        }
    }

    @Test
    void tiesKeepRetrievalOrder() {
        RerankScorer scorer = (q, docs) -> List.of(new RerankScorer.Score(2, 0.5), new RerankScorer.Score(0, 0.5),
                new RerankScorer.Score(1, 0.5));

        assertThat(indexes(new RerankingService(scorer, 20, 3).rerank("q", chunks(3)))).containsExactly(0, 1, 2);
    }

    @Test
    void emptyInputSkipsTheScorer() {
        RerankScorer scorer = (q, docs) -> {
            throw new AssertionError("must not be called");
        };

        assertThat(new RerankingService(scorer, 20, 5).rerank("q", List.of())).isEmpty();
    }

    @Test
    void rejectsInvalidSizes() {
        assertThatThrownBy(() -> new RerankingService((q, d) -> List.of(), 3, 5))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RerankProperties(true, null, null, "k", 3, 5, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
