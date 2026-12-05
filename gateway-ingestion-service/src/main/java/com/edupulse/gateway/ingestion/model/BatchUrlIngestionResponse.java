package com.edupulse.gateway.ingestion.model;

import java.util.List;

public record BatchUrlIngestionResponse(
        int totalSources,
        int successfulCount,
        int failedCount,
        List<UrlIngestionResult> results
) {
    public record UrlIngestionResult(
            String url,
            String docId,
            String status,
            int totalChunks,
            String checksum,
            String message
    ) {
    }
}
