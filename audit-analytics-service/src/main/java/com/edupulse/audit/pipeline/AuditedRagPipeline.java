package com.edupulse.audit.pipeline;

import com.edupulse.audit.audit.AuditEventRequest;
import com.edupulse.audit.audit.AuditService;
import com.edupulse.audit.grounding.ContextFormatter;
import com.edupulse.audit.grounding.GroundedAnswer;
import com.edupulse.audit.grounding.GroundedAnswerService;
import com.edupulse.audit.postretrieval.RetrievalScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Runs {@link RagPipeline} and records every question in the audit trail: the question, the context blocks that
 * were actually sent to the model (with source, version and page headers), the answer and the end-to-end latency.
 * <ul>
 *     <li>{@value #ANSWERED}: an answer with citations was returned.</li>
 *     <li>{@value #REFUSED}: the question was refused (no evidence above the threshold, or the model's answer
 *     was ungrounded); the context field shows what the model saw, empty if no model call was made.</li>
 *     <li>{@value #FAILED}: the pipeline threw; the event is written and the exception is rethrown.</li>
 * </ul>
 * An audit write failure is logged at ERROR and never fails the query. The tenant and scope come from the caller (the
 * validated JWT), never from the request body.
 */
public class AuditedRagPipeline {

    public static final String ANSWERED = "RAG_QUERY";
    public static final String REFUSED = "RAG_REFUSED";
    public static final String FAILED = "RAG_ERROR";

    private static final Logger log = LoggerFactory.getLogger(AuditedRagPipeline.class);

    private final RagPipeline pipeline;
    private final AuditService auditService;

    public AuditedRagPipeline(RagPipeline pipeline, AuditService auditService) {
        this.pipeline = pipeline;
        this.auditService = auditService;
    }

    public GroundedAnswer answer(String question, RetrievalScope scope, String userId, List<RetrievedChunk> retrieved) {
        String tenantId = scope.tenantId();
        long start = System.nanoTime();
        GroundedAnswerService.Result result;
        try {
            result = pipeline.run(question, scope, retrieved);
        } catch (RuntimeException e) {
            audit(tenantId, userId, FAILED, question, "", e.getClass().getSimpleName(), elapsedMs(start));
            throw e;
        }
        GroundedAnswer answer = result.answer();
        audit(tenantId, userId, answer.refused() ? REFUSED : ANSWERED, question,
                ContextFormatter.format(result.context()), answer.answer(), elapsedMs(start));
        return answer;
    }

    private void audit(String tenantId, String userId, String type, String question, String context,
                       String answer, long latencyMs) {
        try {
            auditService.record(tenantId, new AuditEventRequest(type, userId, question, context, answer, latencyMs));
        } catch (RuntimeException e) {
            log.error("audit write failed type={} tenant={}", type, tenantId, e);
        }
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
