package com.edupulse.audit.answer;

import com.edupulse.audit.audit.AuditEventRequest;
import com.edupulse.audit.audit.AuditService;
import com.edupulse.audit.client.RagCandidate;
import com.edupulse.audit.client.RagQueryClient;
import com.edupulse.audit.client.RagRetrieval;
import com.edupulse.audit.client.RagRetrievalException;
import com.edupulse.audit.grounding.Citation;
import com.edupulse.audit.grounding.GroundedAnswer;
import com.edupulse.audit.pipeline.AuditedRagPipeline;
import com.edupulse.audit.postretrieval.RetrievalScope;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnswerServiceTest {

    private static final RetrievalScope SCOPE = RetrievalScope.forUser("tenant-a", "finance");

    private final RagQueryClient rag = mock(RagQueryClient.class);
    private final AuditedRagPipeline pipeline = mock(AuditedRagPipeline.class);
    private final AuditService audit = mock(AuditService.class);
    private final AnswerService service = new AnswerService(rag, pipeline, audit);
    private final AnswerController controller = new AnswerController(service);

    private static Jwt jwt(String tenant, String org) {
        var builder = Jwt.withTokenValue("raw.token").header("alg", "HS256").subject("alice")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));
        if (tenant != null) builder.claim("tenant_id", tenant);
        if (org != null) builder.claim("org_unit", org);
        return builder.build();
    }

    @Test
    void retrievesWithTheUserTokenThenRunsThePipelineInTheTokenScope() {
        var candidate = new RagCandidate("d", "1", 0, "gdpr.pdf", 3, "text", 0.8);
        when(rag.retrieve("q", "raw.token")).thenReturn(new RagRetrieval(List.of(candidate), true));
        var answer = new GroundedAnswer("A [1]", List.of(new Citation(1, "gdpr.pdf", "1", 3, "text")), false);
        when(pipeline.answer(eq("q"), eq(SCOPE), eq("alice"), anyList())).thenReturn(answer);

        var response = controller.answer(new AnswerController.AnswerRequest("q"), jwt("tenant-a", "finance"));

        assertThat(response.answer()).isEqualTo("A [1]");
        assertThat(response.citations()).hasSize(1);
        assertThat(response.refused()).isFalse();
        assertThat(response.partial()).isTrue();
    }

    @Test
    void tokenWithoutTenantOrOrgUnitIsForbiddenAndNothingIsCalled() {
        assertThatThrownBy(() -> controller.answer(new AnswerController.AnswerRequest("q"), jwt(null, "finance")))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> controller.answer(new AnswerController.AnswerRequest("q"), jwt("t", " ")))
                .isInstanceOf(ResponseStatusException.class);
        verify(rag, never()).retrieve(any(), any());
    }

    @Test
    void retrievalFailureIsAuditedWithoutTokenAndMappedToASafeStatus() {
        when(rag.retrieve(any(), any())).thenThrow(
                new RagRetrievalException(RagRetrievalException.Reason.UNAVAILABLE, "down"));

        assertThatThrownBy(() -> controller.answer(new AnswerController.AnswerRequest("q"), jwt("tenant-a", "finance")))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        var event = ArgumentCaptor.forClass(AuditEventRequest.class);
        verify(audit).record(eq("tenant-a"), event.capture());
        assertThat(event.getValue().toString()).contains(AuditedRagPipeline.FAILED).doesNotContain("raw.token");
        verify(pipeline, never()).answer(any(), any(), any(), anyList());
    }

    @Test
    void reasonsMapToStatuses() {
        assertStatus(RagRetrievalException.Reason.INVALID_TOKEN, HttpStatus.UNAUTHORIZED);
        assertStatus(RagRetrievalException.Reason.INSUFFICIENT_SCOPE, HttpStatus.FORBIDDEN);
        assertStatus(RagRetrievalException.Reason.BAD_REQUEST, HttpStatus.BAD_REQUEST);
        assertStatus(RagRetrievalException.Reason.NOT_CONFIGURED, HttpStatus.SERVICE_UNAVAILABLE);
    }

    private void assertStatus(RagRetrievalException.Reason reason, HttpStatus expected) {
        doThrow(new RagRetrievalException(reason, "x")).when(rag).retrieve(any(), any());
        assertThatThrownBy(() -> controller.answer(new AnswerController.AnswerRequest("q"), jwt("tenant-a", "finance")))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(expected));
    }
}
