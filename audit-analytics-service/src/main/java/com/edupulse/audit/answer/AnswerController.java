package com.edupulse.audit.answer;

import com.edupulse.audit.client.RagRetrievalException;
import com.edupulse.audit.grounding.Citation;
import com.edupulse.audit.postretrieval.RetrievalScope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * {@code POST /api/answers}: grounded answer with citations. Tenant and org unit are read from the validated token,
 * never from the request.
 */
@RestController
@RequestMapping("/api/answers")
public class AnswerController {

    static final String ORG_UNIT_CLAIM = "org_unit";
    static final String TENANT_CLAIM = "tenant_id";
    static final int MAX_QUESTION_LENGTH = 2000;

    public record AnswerRequest(@NotBlank @Size(max = MAX_QUESTION_LENGTH) String query) {
    }

    public record AnswerResponse(String answer, List<Citation> citations, boolean refused, boolean partial) {
    }

    private final AnswerService service;

    public AnswerController(AnswerService service) {
        this.service = service;
    }

    @PostMapping
    public AnswerResponse answer(@Valid @RequestBody AnswerRequest request, @AuthenticationPrincipal Jwt jwt) {
        String tenant = jwt.getClaimAsString(TENANT_CLAIM);
        String orgUnit = jwt.getClaimAsString(ORG_UNIT_CLAIM);
        RetrievalScope scope;
        try {
            scope = RetrievalScope.forUser(tenant, orgUnit);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Token has no tenant or org unit.");
        }
        try {
            var result = service.answer(request.query(), scope, jwt.getSubject(), jwt.getTokenValue());
            return new AnswerResponse(result.answer().answer(), result.answer().citations(),
                    result.answer().refused(), result.partial());
        } catch (RagRetrievalException e) {
            throw switch (e.reason()) {
                case INVALID_TOKEN -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Token rejected.");
                case INSUFFICIENT_SCOPE -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied.");
                case BAD_REQUEST -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Question rejected.");
                // NOT_CONFIGURED is a deployment problem; the client only needs to know the service cannot answer
                case NOT_CONFIGURED, UNAVAILABLE ->
                        new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Retrieval is unavailable.");
            };
        }
    }
}
