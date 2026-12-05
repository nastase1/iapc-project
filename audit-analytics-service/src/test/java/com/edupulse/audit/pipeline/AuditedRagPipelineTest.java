package com.edupulse.audit.pipeline;

import com.edupulse.audit.audit.AuditEventRequest;
import com.edupulse.audit.audit.AuditService;
import com.edupulse.audit.grounding.GroundedAnswer;
import com.edupulse.audit.grounding.GroundedAnswerService;
import com.edupulse.audit.grounding.GroundingProperties;
import com.edupulse.audit.postretrieval.Chunk;
import com.edupulse.audit.postretrieval.RetrievalScope;
import com.edupulse.audit.rerank.RerankScorer;
import com.edupulse.audit.rerank.RerankingService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class AuditedRagPipelineTest {

    private static final double MIN = 0.35;

    private final AuditService audit = mock(AuditService.class);
    private final AtomicInteger llmCalls = new AtomicInteger();

    private static RetrievalScope scope(String tenant) {
        return RetrievalScope.forUser(tenant, "finance");
    }

    private static Chunk chunk(int index, String text) {
        return new Chunk("gdpr", "1", index, "gdpr.pdf", 33, text);
    }

    private AuditedRagPipeline pipeline(String llmReply, boolean llmFails) {
        RerankScorer identity = (q, docs) -> java.util.stream.IntStream.range(0, docs.size())
                .mapToObj(i -> new RerankScorer.Score(i, 1.0 - i * 0.1)).toList();
        var grounding = new GroundedAnswerService((system, user) -> {
            llmCalls.incrementAndGet();
            if (llmFails) {
                throw new IllegalStateException("llm down");
            }
            return llmReply;
        }, new GroundingProperties(MIN, null));
        var inner = new RagPipeline(new RerankingService(identity, 20, 5), scope -> (d, v, i) -> Optional.empty(),
                grounding, new PipelineProperties(0, 3000, 20), MIN);
        return new AuditedRagPipeline(inner, audit);
    }

    private AuditEventRequest recorded(String tenant) {
        ArgumentCaptor<AuditEventRequest> captor = ArgumentCaptor.forClass(AuditEventRequest.class);
        verify(audit).record(eq(tenant), captor.capture());
        return captor.getValue();
    }

    private static List<RetrievedChunk> evidence() {
        return List.of(new RetrievedChunk(chunk(4, "The controller shall notify within 72 hours."), 0.8));
    }

    @Test
    void answeredQuestionIsAuditedWithTheContextTheModelSaw() {
        GroundedAnswer answer = pipeline("Within 72 hours [1].", false)
                .answer("How fast must a breach be reported?", scope("tenant-a"), "officer", evidence());

        assertThat(answer.refused()).isFalse();
        AuditEventRequest event = recorded("tenant-a");
        assertThat(event.eventType()).isEqualTo("RAG_QUERY");
        assertThat(event.userId()).isEqualTo("officer");
        assertThat(event.query()).isEqualTo("How fast must a breach be reported?");
        assertThat(event.context()).contains("[1] Source: gdpr.pdf | Version: 1 | Page: 33")
                .contains("notify within 72 hours");
        assertThat(event.answer()).isEqualTo("Within 72 hours [1].");
        assertThat(event.latencyMs()).isNotNull().isGreaterThanOrEqualTo(0);
    }

    @Test
    void refusalWithoutEvidenceIsAuditedWithEmptyContextAndNoModelCall() {
        var weak = List.of(new RetrievedChunk(chunk(1, "unrelated"), 0.05));

        GroundedAnswer answer = pipeline("never [1]", false).answer("What is the capital of France?", scope("t"), "u", weak);

        assertThat(answer.refused()).isTrue();
        assertThat(llmCalls.get()).isZero();
        AuditEventRequest event = recorded("t");
        assertThat(event.eventType()).isEqualTo("RAG_REFUSED");
        assertThat(event.context()).isEmpty();
    }

    @Test
    void ungroundedModelAnswerIsAuditedAsRefusedWithTheContextItSaw() {
        pipeline("Five years.", false).answer("q", scope("t"), "u", evidence()); // no [n] citation

        AuditEventRequest event = recorded("t");
        assertThat(event.eventType()).isEqualTo("RAG_REFUSED");
        assertThat(event.context()).contains("notify within 72 hours");
    }

    @Test
    void pipelineFailureIsAuditedAndRethrown() {
        var failing = pipeline("x", true);

        assertThatThrownBy(() -> failing.answer("q", scope("t"), "u", evidence())).isInstanceOf(IllegalStateException.class);

        AuditEventRequest event = recorded("t");
        assertThat(event.eventType()).isEqualTo("RAG_ERROR");
        assertThat(event.answer()).isEqualTo("IllegalStateException");
    }

    @Test
    void auditWriteFailureNeverFailsTheQuery() {
        doThrow(new IllegalStateException("db down")).when(audit).record(any(), any());

        GroundedAnswer answer = pipeline("Within 72 hours [1].", false).answer("q", scope("t"), "u", evidence());

        assertThat(answer.refused()).isFalse();
        verify(audit).record(any(), any());
    }
}
