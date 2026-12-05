package com.edupulse.rag.retrieval;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class ReciprocalRankFusion {
    private final int k;

    public ReciprocalRankFusion(@Value("${rag.retrieval.rrf.k:60}") int k) {
        if (k < 0) {
            throw new IllegalArgumentException("RRF k must be non-negative.");
        }
        this.k = k;
    }

    public List<ScoredChunk> fuse(List<? extends List<RetrievedChunk>> rankings) {
        Map<RetrievedChunk, List<Integer>> ranksByChunk = new HashMap<>();
        for (List<RetrievedChunk> ranking : rankings) {
            Set<RetrievedChunk> seen = new HashSet<>();
            for (int position = 0; position < ranking.size(); position++) {
                RetrievedChunk chunk = ranking.get(position);
                if (seen.add(chunk)) {
                    ranksByChunk.computeIfAbsent(chunk, ignored -> new ArrayList<>()).add(position + 1);
                }
            }
        }

        return ranksByChunk.entrySet().stream()
                .map(hit -> new ScoredChunk(hit.getKey(), hit.getValue().stream().sorted()
                        .mapToDouble(rank -> 1.0 / (k + (double) rank)).sum()))
                .sorted(Comparator.comparingDouble(ScoredChunk::score).reversed()
                        .thenComparing(hit -> hit.chunk().docId())
                        .thenComparing(hit -> hit.chunk().version(), Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparingInt(hit -> hit.chunk().chunkIndex()))
                .toList();
    }

    public record ScoredChunk(RetrievedChunk chunk, double score) {}
}
