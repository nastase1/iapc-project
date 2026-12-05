package com.edupulse.rag.retrieval;

import com.edupulse.rag.postretrieval.Chunk;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReciprocalRankFusionTest {
    private final Chunk a = new Chunk("a", "1", 0, "source", 1, "same text");
    private final Chunk b = new Chunk("b", "1", 0, "source", 1, "same text");

    @Test
    void addsReciprocalScoresUsingOneBasedRanks() {
        var hits = new ReciprocalRankFusion(60).fuse(List.of(List.of(a, b), List.of(b)));
        assertEquals(List.of(b, a), hits.stream().map(ReciprocalRankFusion.ScoredChunk::chunk).toList());
        assertEquals(1.0 / 62 + 1.0 / 61, hits.get(0).score(), 1e-12);
        assertEquals(1.0 / 61, hits.get(1).score(), 1e-12);
    }

    @Test
    void countsOnlyFirstOccurrenceWithinOneRankingAndKeepsDistinctChunkIds() {
        var duplicate = new Chunk("a", "1", 0, "source", 1, "different text");
        var nextVersion = new Chunk("a", "2", 0, "source", 1, a.text());
        var nextChunk = new Chunk("a", "1", 1, "source", 1, a.text());
        var hits = new ReciprocalRankFusion(0).fuse(List.of(List.of(a, duplicate, b, nextVersion, nextChunk)));
        assertEquals(List.of(a, b, nextVersion, nextChunk),
                hits.stream().map(ReciprocalRankFusion.ScoredChunk::chunk).toList());
        assertEquals(1.0, hits.get(0).score(), 1e-12);
        assertEquals(1.0 / 3, hits.get(1).score(), 1e-12);
    }

    @Test
    void sortsTiesByStableIdentityRegardlessOfRankingOrder() {
        var fusion = new ReciprocalRankFusion(60);
        var expected = List.of(a, b);
        for (var rankings : List.of(List.of(List.of(a, b), List.of(b, a)), List.of(List.of(b, a), List.of(a, b)))) {
            assertEquals(expected, fusion.fuse(rankings).stream().map(ReciprocalRankFusion.ScoredChunk::chunk).toList());
        }
    }

    @Test
    void handlesEmptyRankings() {
        var fusion = new ReciprocalRankFusion(60);
        assertEquals(List.of(), fusion.fuse(List.of()));
        assertEquals(List.of(), fusion.fuse(List.of(List.of(), List.of())));
        assertEquals(1, fusion.fuse(List.of(List.of(), List.of(a))).size());
    }

    @Test
    void rejectsNegativeK() {
        assertThrows(IllegalArgumentException.class, () -> new ReciprocalRankFusion(-1));
    }
}
