package com.edupulse.gateway.ingestion.model;

import java.util.List;

public record BatchUrlIngestionRequest(
        List<String> urls,
        String version,
        String accessLevel,
        String validFrom,
        Boolean isLatest
) {
    public BatchUrlIngestionRequest {
        urls = (urls == null) ? List.of() : urls;
        version = (version == null || version.isBlank()) ? "1.0" : version;
        accessLevel = (accessLevel == null || accessLevel.isBlank()) ? "PUBLIC" : accessLevel;
        isLatest = (isLatest == null) || isLatest;
    }
}
