package com.edupulse.rag.controller;

import com.edupulse.rag.preretrieval.AcronymExpander;
import com.edupulse.rag.preretrieval.MultiQueryExpander;
import com.edupulse.rag.preretrieval.QueryNormalizer;
import com.edupulse.rag.preretrieval.SafeMetadataFilter;
import com.edupulse.rag.retrieval.MultiQueryRetrieval;
import com.edupulse.rag.retrieval.RankedChunkRetriever;
import com.edupulse.rag.retrieval.ReciprocalRankFusion;
import com.edupulse.rag.retrieval.RetrievalTestIdentity;
import com.edupulse.rag.retrieval.RetrievedChunk;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class InternalRetrievalControllerTest {
    private static final String KEY = "fixture-audit-service-key-not-for-deployments-000";
    private static final String OFFICER = "ROLE_COMPLIANCE_OFFICER";
    private final RankedChunkRetriever retriever = mock(RankedChunkRetriever.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new InternalRetrievalController(new QueryNormalizer(), new AcronymExpander(""),
                    new SafeMetadataFilter(), new MultiQueryRetrieval(new MultiQueryExpander(query -> List.of()),
                    retriever, new ReciprocalRankFusion(60)), RetrievalTestIdentity.VERIFIER, KEY)).build();

    @Test
    void returnsStructuredRrfCandidatesUsingOnlyVerifiedScopeAndPublicFilters() throws Exception {
        var first = new RetrievedChunk("policy", "1.0", 2,
                new RetrievedChunk.Evidence("fixture.pdf", null, "Authorized fixture text", 0.83));
        var second = new RetrievedChunk("policy", "1.0", 3,
                new RetrievedChunk.Evidence("fixture.pdf", 4, "Second fixture text", 0.72));
        when(retriever.retrieve(anyString(), any(), any())).thenAnswer(call -> {
            assertThat((String) call.getArgument(0)).isEqualTo("fixture question");
            SafeMetadataFilter.Filter filters = call.getArgument(1);
            assertThat(filters.publicFilters()).containsKey("or");
            RankedChunkRetriever.SecurityContext scope = call.getArgument(2);
            assertThat(scope.tenantId()).isEqualTo("school-a");
            assertThat(scope.accessLevels()).isEqualTo(Set.of("PUBLIC"));
            return List.of(first, second, first);
        });
        mvc.perform(request("""
                {"query":"Please, fixture question???","filters":{"or":[{"page":4},{"source":"fixture.pdf"}]}}
                """).header("X-Audit-Service-Key", KEY).header("Authorization", bearer(OFFICER))
                        .header("X-Tenant-Id", "spoofed").header("X-Org-Unit", "spoofed"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.partial").value(false))
                .andExpect(jsonPath("$.candidates.length()").value(2))
                .andExpect(jsonPath("$.candidates[0]", aMapWithSize(7)))
                .andExpect(jsonPath("$.candidates[0].docId").value("policy"))
                .andExpect(jsonPath("$.candidates[0].version").value("1.0"))
                .andExpect(jsonPath("$.candidates[0].chunkIndex").value(2))
                .andExpect(jsonPath("$.candidates[0].source").value("fixture.pdf"))
                .andExpect(jsonPath("$.candidates[0].page").value(nullValue()))
                .andExpect(jsonPath("$.candidates[0].text").value("Authorized fixture text"))
                .andExpect(jsonPath("$.candidates[0].cosineSimilarity").value(0.83))
                .andExpect(jsonPath("$.candidates[1].chunkIndex").value(3));
    }

    @Test
    void requiresBothCredentialsAndRejectsDuplicateKeysOrInsufficientScope() throws Exception {
        mvc.perform(request("{}").header("Authorization", bearer(OFFICER)))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("invalid_service_key"));
        mvc.perform(request("{}").header("X-Audit-Service-Key", "wrong"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("invalid_service_key"));
        mvc.perform(request("{}").header("X-Audit-Service-Key", KEY, KEY))
                .andExpect(status().isUnauthorized());
        mvc.perform(request("{}").header("X-Audit-Service-Key", KEY))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("invalid_token"));
        mvc.perform(request("{}").header("X-Audit-Service-Key", KEY).header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("invalid_token"));
        mvc.perform(request("{}").header("X-Audit-Service-Key", KEY).header("Authorization", bearer("ROLE_OTHER")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("insufficient_scope"));
        verifyNoInteractions(retriever);
    }

    @Test
    void validatesFiltersAndRejectsBlankQueriesBeforeSearching() throws Exception {
        mvc.perform(authorized("""
                {"query":"fixture","filters":{"or":[{"page":4},{"access_level":"PRIVATE"}]}}
                """)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_filters"));
        mvc.perform(authorized("{\"query\":\"please???\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_query"));
        verifyNoInteractions(retriever);
    }

    @Test
    void distinguishesEmptyResultsFromTotalRetrievalFailure() throws Exception {
        when(retriever.retrieve(anyString(), any(), any())).thenReturn(List.of())
                .thenThrow(new IllegalStateException("private database error"));
        mvc.perform(authorized("{\"query\":\"fixture\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.candidates").isEmpty()).andExpect(jsonPath("$.partial").value(false));
        mvc.perform(authorized("{\"query\":\"fixture\"}")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("retrieval_unavailable"))
                .andExpect(jsonPath("$.candidates").doesNotExist());
    }

    private static MockHttpServletRequestBuilder request(String body) {
        return post("/internal/rag/retrieve").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder authorized(String body) {
        return request(body).header("X-Audit-Service-Key", KEY).header("Authorization", bearer(OFFICER));
    }

    private static String bearer(String role) {
        return "Bearer " + RetrievalTestIdentity.token("school-a", "compliance", List.of(role),
                "edupulse-gateway", Instant.now().plusSeconds(120));
    }

}
