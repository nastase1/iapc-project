package com.edupulse.audit.answer;

import com.edupulse.audit.audit.AuditEventRequest;
import com.edupulse.audit.audit.AuditService;
import com.edupulse.audit.client.RagQueryClient;
import com.edupulse.audit.client.RagRetrieval;
import com.edupulse.audit.client.RagRetrievalException;
import com.edupulse.audit.grounding.GroundedAnswer;
import com.edupulse.audit.pipeline.AuditedRagPipeline;
import com.edupulse.audit.postretrieval.RetrievalScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Grounded question answering: retrieval is delegated to rag-query-service with the caller's own token, the rest of
 * the pipeline (rerank, stitching, grounding, audit trail) runs here. The scope comes from the validated token.
 */
@Service
public class AnswerService {

    private static final Logger log = LoggerFactory.getLogger(AnswerService.class);

    /** @param partial true when part of the searches in rag-query-service failed, so the evidence may be incomplete */
    public record Result(GroundedAnswer answer, boolean partial) {
    }

    private final RagQueryClient ragClient;
    private final AuditedRagPipeline pipeline;
    private final AuditService auditService;

    public AnswerService(RagQueryClient ragClient, AuditedRagPipeline pipeline, AuditService auditService) {
        this.ragClient = ragClient;
        this.pipeline = pipeline;
        this.auditService = auditService;
    }

    /**
     * @param jwt the caller's raw bearer token, forwarded to rag-query-service and never logged
     * @throws RagRetrievalException when retrieval fails; a {@value AuditedRagPipeline#FAILED} event is recorded
     */
    public Result answer(String question, RetrievalScope scope, String userId, String jwt) {
        long start = System.nanoTime();
        RagRetrieval retrieval;
        try {
            retrieval = ragClient.retrieve(question, jwt);
        } catch (RagRetrievalException e) {
            recordFailure(question, scope, userId, e, start);
            throw e;
        }
        GroundedAnswer answer = pipeline.answer(question, scope, userId, retrieval.toRetrievedChunks());
        return new Result(answer, retrieval.partial());
    }

    private void recordFailure(String question, RetrievalScope scope, String userId, RagRetrievalException e,
                               long startNanos) {
        try {
            auditService.record(scope.tenantId(), new AuditEventRequest(AuditedRagPipeline.FAILED, userId, question,
                    "", "retrieval:" + e.reason(), (System.nanoTime() - startNanos) / 1_000_000));
        } catch (RuntimeException ex) {
            log.error("audit write failed type={} tenant={}", AuditedRagPipeline.FAILED, scope.tenantId(), ex);
        }
    }
}
