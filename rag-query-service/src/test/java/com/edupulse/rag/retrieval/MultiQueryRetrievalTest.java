package com.edupulse.rag.retrieval;

import com.edupulse.rag.postretrieval.Chunk;
import com.edupulse.rag.preretrieval.MultiQueryExpander;
import com.edupulse.rag.preretrieval.SafeMetadataFilter;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MultiQueryRetrievalTest {
    private static final String ORIGINAL = "Who may access student records?";
    private static final List<String> ALTERNATIVES = List.of("Who can view student records?",
            "Who is allowed to see student records?", "Who is authorized to access student records?");
    private static final Chunk ACCESS = chunk("access-policy");
    private static final Chunk EXCEPTIONS = chunk("access-exceptions");
    private static final Chunk ARCHIVE = chunk("archive-policy");
    private static final SafeMetadataFilter.Conjunction FILTERS = new SafeMetadataFilter().validate(null);
    private static final RankedChunkRetriever.SecurityContext SECURITY =
            new RankedChunkRetriever.SecurityContext("fixture-school", Set.of("staff"));

    @Test
    void comparesRecallAtTwoAgainstExplicitFixtureRelevance() {
        Map<String, List<Chunk>> rankings = Map.of(
                ORIGINAL, List.of(ACCESS, ARCHIVE),
                ALTERNATIVES.get(0), List.of(EXCEPTIONS, ACCESS),
                ALTERNATIVES.get(1), List.of(EXCEPTIONS),
                ALTERNATIVES.get(2), List.of(ACCESS, EXCEPTIONS));
        RankedChunkRetriever mock = (query, filters, security) -> {
            assertSame(FILTERS, filters);
            assertSame(SECURITY, security);
            return rankings.get(query);
        };
        var retrieval = new MultiQueryRetrieval(new MultiQueryExpander(query -> ALTERNATIVES),
                mock, new ReciprocalRankFusion(60));

        Set<String> relevantIds = Set.of(ACCESS.docId(), EXCEPTIONS.docId());
        double singleRecall = recallAtTwo(mock.retrieve(ORIGINAL, FILTERS, SECURITY), relevantIds);
        var result = retrieval.search(ORIGINAL, FILTERS, SECURITY);
        double multiRecall = recallAtTwo(result.chunks().stream().map(ReciprocalRankFusion.ScoredChunk::chunk).toList(),
                relevantIds);

        assertEquals(0.5, singleRecall);
        assertEquals(1.0, multiRecall);
        assertEquals(4, result.searchQueries().size());
        assertEquals(0, result.failedCalls());
        assertTrue(result.fusionNanos() >= 0);
    }

    @Test
    void fusesSuccessfulRankingsWhenOneCallFails() {
        RankedChunkRetriever mock = (query, filters, security) -> {
            if (query.equals(ORIGINAL)) {
                throw new IllegalStateException("Fixture failure");
            }
            return List.of(ACCESS);
        };
        var retrieval = new MultiQueryRetrieval(new MultiQueryExpander(query -> ALTERNATIVES),
                mock, new ReciprocalRankFusion(60));

        var result = retrieval.search(ORIGINAL, FILTERS, SECURITY);
        assertEquals(1, result.failedCalls());
        assertEquals(List.of(ACCESS), result.chunks().stream().map(ReciprocalRankFusion.ScoredChunk::chunk).toList());
        assertEquals(3.0 / 61, result.chunks().getFirst().score(), 1e-12);
    }

    private static Chunk chunk(String id) {
        return new Chunk(id, "1", 0, id, 1, "Synthetic fixture");
    }

    private static double recallAtTwo(List<Chunk> hits, Set<String> relevantIds) {
        return hits.stream().limit(2).map(Chunk::docId).distinct().filter(relevantIds::contains).count()
                / (double) relevantIds.size();
    }
}
