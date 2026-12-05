package com.edupulse.rag.controller;

import com.edupulse.rag.preretrieval.AcronymExpander;
import com.edupulse.rag.preretrieval.QueryNormalizer;
import com.edupulse.rag.preretrieval.SafeMetadataFilter;
import com.edupulse.rag.retrieval.MultiQueryRetrieval;
import com.edupulse.rag.retrieval.RankedChunkRetriever.SecurityContext;
import com.edupulse.rag.retrieval.ReciprocalRankFusion.ScoredChunk;
import com.edupulse.rag.retrieval.RetrievalIdentityVerifier;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;

@RestController
@Profile("connected")
@ConditionalOnProperty(name = "rag.internal-retrieval.enabled", havingValue = "true")
public class InternalRetrievalController {
    private static final String AUDIT_KEY_HEADER = "X-Audit-Service-Key";
    private final QueryNormalizer normalizer;
    private final AcronymExpander acronymExpander;
    private final SafeMetadataFilter filterValidator;
    private final MultiQueryRetrieval retrieval;
    private final RetrievalIdentityVerifier identityVerifier;
    private final byte[] auditKey;

    public InternalRetrievalController(QueryNormalizer normalizer, AcronymExpander acronymExpander,
                                       SafeMetadataFilter filterValidator, MultiQueryRetrieval retrieval,
                                       RetrievalIdentityVerifier identityVerifier,
                                       @Value("${RAG_AUDIT_SERVICE_KEY:}") String auditKey) {
        if (!auditKey.matches("[A-Za-z0-9_-]{43,128}")) {
            throw new IllegalStateException("RAG_AUDIT_SERVICE_KEY must be a URL-safe key of 43 to 128 characters.");
        }
        this.normalizer = normalizer;
        this.acronymExpander = acronymExpander;
        this.filterValidator = filterValidator;
        this.retrieval = retrieval;
        this.identityVerifier = identityVerifier;
        this.auditKey = auditKey.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/internal/rag/retrieve")
    public ResponseEntity<?> retrieve(@RequestBody Map<String, JsonNode> request, HttpServletRequest httpRequest) {
        if (!isAuditCaller(httpRequest)) {
            return error(HttpStatus.UNAUTHORIZED, "invalid_service_key", "Valid Audit service credentials are required.");
        }

        SecurityContext security;
        try {
            security = identityVerifier.verify(ComplianceRagController.bearerToken(httpRequest));
        } catch (RetrievalIdentityVerifier.InvalidTokenException ex) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore())
                    .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                    .body(Map.of("error", "invalid_token", "message", ex.getMessage()));
        } catch (RetrievalIdentityVerifier.RetrievalAccessDeniedException ex) {
            return error(HttpStatus.FORBIDDEN, "insufficient_scope", ex.getMessage());
        }

        SafeMetadataFilter.Filter filters;
        try {
            filters = filterValidator.validate(request.get("filters"));
        } catch (IllegalArgumentException ex) {
            return error(HttpStatus.BAD_REQUEST, "invalid_filters", ex.getMessage());
        }

        JsonNode query = request.get("query");
        String question = query != null && query.isString() ? normalizer.normalize(query.asString()) : "";
        if (question.isBlank()) {
            return error(HttpStatus.BAD_REQUEST, "invalid_query", "A non-blank query string is required.");
        }

        var result = retrieval.search(acronymExpander.expand(question), filters, security);
        if (result.failedCalls() == result.searchQueries().size()
                || result.chunks().stream().anyMatch(InternalRetrievalController::invalidEvidence)) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "retrieval_unavailable", "Document retrieval is unavailable.");
        }

        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new RetrievalResponse(result.chunks().stream().map(Candidate::from).toList(),
                        result.failedCalls() > 0));
    }

    private boolean isAuditCaller(HttpServletRequest request) {
        var headers = request.getHeaders(AUDIT_KEY_HEADER);
        if (!headers.hasMoreElements()) {
            return false;
        }
        String supplied = headers.nextElement();
        return !headers.hasMoreElements()
                && MessageDigest.isEqual(auditKey, supplied.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean invalidEvidence(ScoredChunk hit) {
        var evidence = hit.chunk().evidence();
        return evidence == null || evidence.source() == null || evidence.source().isBlank()
                || evidence.text() == null || evidence.text().isBlank() || !Double.isFinite(evidence.cosineSimilarity());
    }

    private static ResponseEntity<Map<String, String>> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .body(Map.of("error", code, "message", message));
    }

    public record RetrievalResponse(List<Candidate> candidates, boolean partial) {}

    public record Candidate(String docId, String version, int chunkIndex, String source,
                            @JsonInclude(JsonInclude.Include.ALWAYS) Integer page, String text,
                            double cosineSimilarity) {
        private static Candidate from(ScoredChunk hit) {
            var chunk = hit.chunk();
            var evidence = chunk.evidence();
            return new Candidate(chunk.docId(), chunk.version(), chunk.chunkIndex(), evidence.source(), evidence.page(),
                    evidence.text(), evidence.cosineSimilarity());
        }
    }
}
