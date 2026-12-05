package com.edupulse.gateway.ingestion.service;

import com.edupulse.gateway.ingestion.model.BatchUrlIngestionRequest;
import com.edupulse.gateway.ingestion.model.BatchUrlIngestionResponse;
import com.edupulse.gateway.ingestion.model.IngestionResult;
import com.edupulse.gateway.ingestion.security.SafeFetcher;
import com.edupulse.gateway.ingestion.security.UrlSafetyException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Service
public class WebIngestionService {

    private static final Logger log = LoggerFactory.getLogger(WebIngestionService.class);

    private final SafeFetcher safeFetcher;
    private final IngestionService ingestionService;

    public WebIngestionService(SafeFetcher safeFetcher, IngestionService ingestionService) {
        this.safeFetcher = safeFetcher;
        this.ingestionService = ingestionService;
    }

    public BatchUrlIngestionResponse ingestBatch(BatchUrlIngestionRequest request, String tenantId, String orgUnit) {
        List<String> urls = request.urls();
        List<BatchUrlIngestionResponse.UrlIngestionResult> results = new ArrayList<>();
        int successful = 0;
        int failed = 0;

        for (String url : urls) {
            if (url == null || url.isBlank()) {
                continue;
            }

            try {
                log.info("Processing internet ingestion for URL: {}", url);
                SafeFetcher.FetchedContent fetched = safeFetcher.fetch(url);

                String contentType = determineContentType(url, fetched.contentType());
                String sourceName = extractSourceName(url);

                IngestionResult ingestionResult = ingestionService.ingest(
                        sourceName,
                        fetched.body(),
                        contentType,
                        url,
                        request.version(),
                        request.validFrom(),
                        Boolean.TRUE.equals(request.isLatest()),
                        tenantId,
                        orgUnit,
                        request.accessLevel()
                );

                if ("FAILED".equalsIgnoreCase(ingestionResult.status())) {
                    failed++;
                    results.add(new BatchUrlIngestionResponse.UrlIngestionResult(
                            url,
                            ingestionResult.docId(),
                            "FAILED",
                            0,
                            null,
                            ingestionResult.message()
                    ));
                } else {
                    successful++;
                    results.add(new BatchUrlIngestionResponse.UrlIngestionResult(
                            url,
                            ingestionResult.docId(),
                            ingestionResult.status(),
                            ingestionResult.totalChunks(),
                            ingestionResult.checksum(),
                            ingestionResult.message()
                    ));
                }
            } catch (UrlSafetyException e) {
                log.warn("Security policy blocked source URL '{}': {}", url, e.getMessage());
                failed++;
                results.add(new BatchUrlIngestionResponse.UrlIngestionResult(
                        url,
                        null,
                        "BLOCKED",
                        0,
                        null,
                        "Blocked by security policy: " + e.getMessage()
                ));
            } catch (Exception e) {
                log.error("Failed to ingest source URL '{}': {}", url, e.getMessage(), e);
                failed++;
                results.add(new BatchUrlIngestionResponse.UrlIngestionResult(
                        url,
                        null,
                        "FAILED",
                        0,
                        null,
                        "Ingestion failed: " + e.getMessage()
                ));
            }
        }

        return new BatchUrlIngestionResponse(urls.size(), successful, failed, results);
    }

    private String determineContentType(String url, String fetchedContentType) {
        String lowerUrl = url.toLowerCase(Locale.ROOT);
        if (lowerUrl.endsWith(".pdf") || "application/pdf".equalsIgnoreCase(fetchedContentType)) {
            return "application/pdf";
        }
        if (lowerUrl.endsWith(".md") || lowerUrl.endsWith(".markdown") || "text/markdown".equalsIgnoreCase(fetchedContentType)) {
            return "text/markdown";
        }
        if (lowerUrl.endsWith(".html") || lowerUrl.endsWith(".htm") || (fetchedContentType != null && fetchedContentType.contains("html"))) {
            return "text/html";
        }
        if (lowerUrl.endsWith(".txt") || "text/plain".equalsIgnoreCase(fetchedContentType)) {
            return "text/plain";
        }
        return (fetchedContentType != null && !fetchedContentType.isBlank()) ? fetchedContentType : "text/html";
    }

    private String extractSourceName(String url) {
        try {
            java.net.URI uri = java.net.URI.create(url);
            String path = uri.getPath();
            if (path != null && !path.isBlank() && !path.equals("/")) {
                String filename = path.substring(path.lastIndexOf('/') + 1);
                if (!filename.isBlank()) {
                    return filename;
                }
            }
            return (uri.getHost() != null ? uri.getHost() : "web-document");
        } catch (Exception e) {
            return "web-document";
        }
    }
}
