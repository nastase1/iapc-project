package com.edupulse.rag.retrieval;

import com.edupulse.rag.postretrieval.Chunk;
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

    public List<ScoredChunk> fuse(List<? extends List<Chunk>> rankings) {
        Map<ChunkId, RankedChunk> chunks = new HashMap<>();
        for (List<Chunk> ranking : rankings) {
            Set<ChunkId> seen = new HashSet<>();
            for (int position = 0; position < ranking.size(); position++) {
                Chunk chunk = ranking.get(position);
                ChunkId id = new ChunkId(chunk.docId(), chunk.version(), chunk.chunkIndex());
                if (seen.add(id)) {
                    chunks.computeIfAbsent(id, ignored -> new RankedChunk(chunk, new ArrayList<>()))
                            .ranks().add(position + 1);
                }
            }
        }

        return chunks.values().stream()
                .map(hit -> new ScoredChunk(hit.chunk(), hit.ranks().stream().sorted()
                        .mapToDouble(rank -> 1.0 / (k + (double) rank)).sum()))
                .sorted(Comparator.comparingDouble(ScoredChunk::score).reversed()
                        .thenComparing(hit -> hit.chunk().docId())
                        .thenComparing(hit -> hit.chunk().version(), Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparingInt(hit -> hit.chunk().chunkIndex()))
                .toList();
    }

    public record ScoredChunk(Chunk chunk, double score) {}

    private record ChunkId(String docId, String version, int chunkIndex) {}

    private record RankedChunk(Chunk chunk, List<Integer> ranks) {}
}
