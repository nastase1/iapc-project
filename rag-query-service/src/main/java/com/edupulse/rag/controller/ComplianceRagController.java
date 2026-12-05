package com.edupulse.rag.controller;

import com.edupulse.rag.preretrieval.AcronymExpander;
import com.edupulse.rag.preretrieval.MultiQueryExpander;
import com.edupulse.rag.preretrieval.QueryNormalizer;
import com.edupulse.rag.preretrieval.SafeMetadataFilter;
import com.edupulse.rag.retrieval.MultiQueryRetrieval;
import com.edupulse.rag.retrieval.RankedChunkRetriever.SecurityContext;
import com.edupulse.rag.retrieval.RetrievalIdentityVerifier;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/rag")
public class ComplianceRagController {
    private static final Logger log = LoggerFactory.getLogger(ComplianceRagController.class);
    private static final Pattern BEARER = Pattern.compile("(?i:Bearer) +([A-Za-z0-9._~+/-]+=*)");
    private static final Pattern LOG_CONTROLS = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]");

    private final QueryNormalizer queryNormalizer;
    private final AcronymExpander acronymExpander;
    private final SafeMetadataFilter safeMetadataFilter;
    private final MultiQueryExpander multiQueryExpander;
    private final boolean connected;
    private final String syntheticQueryToLog;
    private final MultiQueryRetrieval retrieval;
    private final RetrievalIdentityVerifier identityVerifier;

    public ComplianceRagController(QueryNormalizer queryNormalizer, AcronymExpander acronymExpander,
                                   SafeMetadataFilter safeMetadataFilter, MultiQueryExpander multiQueryExpander,
                                   Environment environment, Optional<MultiQueryRetrieval> retrieval,
                                   Optional<RetrievalIdentityVerifier> identityVerifier) {
        this.queryNormalizer = queryNormalizer;
        this.acronymExpander = acronymExpander;
        this.safeMetadataFilter = safeMetadataFilter;
        this.multiQueryExpander = multiQueryExpander;
        this.connected = environment.matchesProfiles("connected");
        this.syntheticQueryToLog = connected ? "" : environment.getProperty("rag.logging.synthetic-query", "");
        this.retrieval = connected ? retrieval.orElseThrow(() ->
                new IllegalStateException("Connected mode requires multi-query retrieval.")) : null;
        this.identityVerifier = connected ? identityVerifier.orElseThrow(() ->
                new IllegalStateException("Connected mode requires a retrieval identity verifier.")) : null;
    }

    @PostMapping("/query")
    public ResponseEntity<Map<String, Object>> queryCompliance(
            @RequestBody Map<String, JsonNode> request,
            @RequestHeader(value = "X-Tenant-Id", defaultValue = "default-org") String demoTenantId,
            HttpServletRequest httpRequest) {

        SecurityContext security = null;
        if (connected) {
            try {
                security = identityVerifier.verify(bearerToken(httpRequest));
            } catch (RetrievalIdentityVerifier.InvalidTokenException ex) {
                log.warn("RAG query rejected (HTTP 401, invalid_token)");
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                        .body(Map.of("error", "invalid_token", "message", ex.getMessage()));
            } catch (RetrievalIdentityVerifier.RetrievalAccessDeniedException ex) {
                log.warn("RAG query rejected (HTTP 403, insufficient_scope)");
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(Map.of("error", "insufficient_scope", "message", ex.getMessage()));
            }
        }

        SafeMetadataFilter.Filter filters;
        try {
            filters = safeMetadataFilter.validate(request.get("filters"));
        } catch (IllegalArgumentException ex) {
            log.warn("RAG query rejected (HTTP 400, invalid_filters)");
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_filters",
                    "message", ex.getMessage()
            ));
        }

        JsonNode query = request.get("query");
        if (query != null && (query.isObject() || query.isArray())) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_query", "message", "query must be a string."));
        }
        String originalQuery = query == null || query.isNull() ? null : query.asString();
        if (log.isTraceEnabled() && !syntheticQueryToLog.isBlank() && syntheticQueryToLog.equals(originalQuery)) {
            String escapedQuery = LOG_CONTROLS.matcher(originalQuery).replaceAll(match ->
                    Matcher.quoteReplacement("\\u{%X}".formatted(match.group().codePointAt(0))));
            log.trace("Original RAG query (synthetic demo): {}", escapedQuery);
        }
        String question = queryNormalizer.normalize(originalQuery);
        String expandedQuestion = acronymExpander.expand(question);

        if (connected) {
            var result = retrieval.search(expandedQuestion, filters, security);
            boolean unavailable = result.failedCalls() > 0 && result.failedCalls() == result.searchQueries().size();
            return ResponseEntity.status(unavailable ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.OK)
                    .body(response(question, expandedQuestion, result.searchQueries(), security.tenantId(),
                            filters, retrievalAnswer(result, unavailable), List.of()));
        }

        return ResponseEntity.ok(response(question, expandedQuestion, multiQueryExpander.expand(expandedQuestion),
                demoTenantId, filters, "Sample compliance response with citation.",
                List.of(Map.of("source", "FERPA_Policy.pdf", "page", 4, "snippet", "Student record data privacy..."))));
    }

    private static String bearerToken(HttpServletRequest request) {
        var headers = request.getHeaders(HttpHeaders.AUTHORIZATION);
        if (!headers.hasMoreElements()) {
            return null;
        }
        var matcher = BEARER.matcher(headers.nextElement());
        return !headers.hasMoreElements() && matcher.matches() ? matcher.group(1) : null;
    }

    private static String retrievalAnswer(MultiQueryRetrieval.Result result, boolean unavailable) {
        if (unavailable) {
            return "Document retrieval is temporarily unavailable.";
        }
        if (result.failedCalls() > 0) {
            return "Document retrieval was incomplete. Grounded answers are not available yet.";
        }
        if (result.chunks().isEmpty()) {
            return "No matching documents were found. Grounded answers are not available yet.";
        }
        return "Document retrieval completed. Grounded answers are not available yet.";
    }

    private static Map<String, Object> response(String question, String expandedQuestion, List<String> searchQueries,
                                                String tenantId, SafeMetadataFilter.Filter filters,
                                                String answer, List<Map<String, Object>> citations) {
        return Map.of(
                "query", question,
                "expandedQuery", expandedQuestion,
                "searchQueries", searchQueries,
                "tenantId", tenantId,
                "appliedFilters", filters.publicFilters(),
                "answer", answer,
                "citations", citations
        );
    }
}
