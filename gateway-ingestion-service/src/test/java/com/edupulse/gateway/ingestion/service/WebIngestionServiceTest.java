package com.edupulse.gateway.ingestion.service;

import com.edupulse.gateway.ingestion.model.BatchUrlIngestionRequest;
import com.edupulse.gateway.ingestion.model.BatchUrlIngestionResponse;
import com.edupulse.gateway.ingestion.model.IngestionResult;
import com.edupulse.gateway.ingestion.security.SafeFetcher;
import com.edupulse.gateway.ingestion.security.UrlSafetyException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WebIngestionServiceTest {

    private SafeFetcher safeFetcher;
    private IngestionService ingestionService;
    private WebIngestionService webIngestionService;

    @BeforeEach
    void setUp() {
        safeFetcher = mock(SafeFetcher.class);
        ingestionService = mock(IngestionService.class);
        webIngestionService = new WebIngestionService(safeFetcher, ingestionService);
    }

    @Test
    void successfullyIngestsWebPagePdfAndRepoDocs() {
        String htmlUrl = "https://europa.eu/policy/gdpr.html";
        String pdfUrl = "https://europa.eu/guidelines/security.pdf";
        String markdownUrl = "https://raw.githubusercontent.com/org/repo/main/README.md";

        byte[] htmlBytes = "<html><body><h1>GDPR Policy</h1><p>Compliance text</p></body></html>".getBytes(StandardCharsets.UTF_8);
        byte[] pdfBytes = "%PDF-1.4 sample pdf content".getBytes(StandardCharsets.UTF_8);
        byte[] mdBytes = "# Repo Documentation\n\nSecurity guidelines for repo.".getBytes(StandardCharsets.UTF_8);

        when(safeFetcher.fetch(htmlUrl)).thenReturn(new SafeFetcher.FetchedContent(htmlBytes, "text/html", URI.create(htmlUrl)));
        when(safeFetcher.fetch(pdfUrl)).thenReturn(new SafeFetcher.FetchedContent(pdfBytes, "application/pdf", URI.create(pdfUrl)));
        when(safeFetcher.fetch(markdownUrl)).thenReturn(new SafeFetcher.FetchedContent(mdBytes, "text/markdown", URI.create(markdownUrl)));

        when(ingestionService.ingest(eq("gdpr.html"), eq(htmlBytes), eq("text/html"), eq(htmlUrl), eq("1.0"), any(), eq(true), eq("tenant-1"), eq("legal"), eq("PUBLIC")))
                .thenReturn(IngestionResult.success(htmlUrl, "gdpr.html", "1.0", 2, "hash-html"));

        when(ingestionService.ingest(eq("security.pdf"), eq(pdfBytes), eq("application/pdf"), eq(pdfUrl), eq("1.0"), any(), eq(true), eq("tenant-1"), eq("legal"), eq("PUBLIC")))
                .thenReturn(IngestionResult.success(pdfUrl, "security.pdf", "1.0", 5, "hash-pdf"));

        when(ingestionService.ingest(eq("README.md"), eq(mdBytes), eq("text/markdown"), eq(markdownUrl), eq("1.0"), any(), eq(true), eq("tenant-1"), eq("legal"), eq("PUBLIC")))
                .thenReturn(IngestionResult.success(markdownUrl, "README.md", "1.0", 1, "hash-md"));

        BatchUrlIngestionRequest request = new BatchUrlIngestionRequest(
                List.of(htmlUrl, pdfUrl, markdownUrl),
                "1.0",
                "PUBLIC",
                null,
                true
        );

        BatchUrlIngestionResponse response = webIngestionService.ingestBatch(request, "tenant-1", "legal");

        assertThat(response.totalSources()).isEqualTo(3);
        assertThat(response.successfulCount()).isEqualTo(3);
        assertThat(response.failedCount()).isEqualTo(0);
        assertThat(response.results()).hasSize(3);

        assertThat(response.results().get(0).status()).isEqualTo("SUCCESS");
        assertThat(response.results().get(0).totalChunks()).isEqualTo(2);

        assertThat(response.results().get(1).status()).isEqualTo("SUCCESS");
        assertThat(response.results().get(1).totalChunks()).isEqualTo(5);

        assertThat(response.results().get(2).status()).isEqualTo("SUCCESS");
        assertThat(response.results().get(2).totalChunks()).isEqualTo(1);
    }

    @Test
    void resilienceWhenOneSourceIsBlockedBySecurityPolicyOthersContinue() {
        String safeUrl1 = "https://europa.eu/docs/doc1.html";
        String blockedUrl = "https://127.0.0.1/admin/internal.pdf";
        String safeUrl2 = "https://europa.eu/docs/doc2.pdf";

        byte[] body1 = "<html><body>Safe doc 1</body></html>".getBytes(StandardCharsets.UTF_8);
        byte[] body2 = "%PDF-1.4 safe doc 2".getBytes(StandardCharsets.UTF_8);

        when(safeFetcher.fetch(safeUrl1)).thenReturn(new SafeFetcher.FetchedContent(body1, "text/html", URI.create(safeUrl1)));
        when(safeFetcher.fetch(blockedUrl)).thenThrow(new UrlSafetyException("Blocked internal/private IP address (127.0.0.1)"));
        when(safeFetcher.fetch(safeUrl2)).thenReturn(new SafeFetcher.FetchedContent(body2, "application/pdf", URI.create(safeUrl2)));

        when(ingestionService.ingest(eq("doc1.html"), eq(body1), eq("text/html"), eq(safeUrl1), any(), any(), eq(true), any(), any(), any()))
                .thenReturn(IngestionResult.success(safeUrl1, "doc1.html", "1.0", 1, "hash-1"));

        when(ingestionService.ingest(eq("doc2.pdf"), eq(body2), eq("application/pdf"), eq(safeUrl2), any(), any(), eq(true), any(), any(), any()))
                .thenReturn(IngestionResult.success(safeUrl2, "doc2.pdf", "1.0", 3, "hash-2"));

        BatchUrlIngestionRequest request = new BatchUrlIngestionRequest(
                List.of(safeUrl1, blockedUrl, safeUrl2),
                "1.0",
                "PUBLIC",
                null,
                true
        );

        BatchUrlIngestionResponse response = webIngestionService.ingestBatch(request, "tenant-org", "compliance");

        assertThat(response.totalSources()).isEqualTo(3);
        assertThat(response.successfulCount()).isEqualTo(2);
        assertThat(response.failedCount()).isEqualTo(1);

        assertThat(response.results().get(0).url()).isEqualTo(safeUrl1);
        assertThat(response.results().get(0).status()).isEqualTo("SUCCESS");

        assertThat(response.results().get(1).url()).isEqualTo(blockedUrl);
        assertThat(response.results().get(1).status()).isEqualTo("BLOCKED");
        assertThat(response.results().get(1).message()).contains("Blocked internal/private IP");

        assertThat(response.results().get(2).url()).isEqualTo(safeUrl2);
        assertThat(response.results().get(2).status()).isEqualTo("SUCCESS");
    }
}
