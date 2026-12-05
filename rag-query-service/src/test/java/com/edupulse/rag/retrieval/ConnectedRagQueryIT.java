package com.edupulse.rag.retrieval;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "RAG_PGVECTOR_IT_URL", matches = ".+")
@ActiveProfiles("connected")
@SpringBootTest(properties = {
        "spring.datasource.url=${RAG_PGVECTOR_IT_URL}",
        "spring.datasource.username=${RAG_PGVECTOR_IT_USER}",
        "spring.datasource.password=${RAG_PGVECTOR_IT_PASSWORD}",
        "spring.ai.openai.api-key=fixture-only",
        "JWT_SECRET=" + RetrievalTestIdentity.TEST_KEY,
        "JWT_ISSUER=edupulse-gateway",
        "rag.internal-retrieval.enabled=true",
        "RAG_AUDIT_SERVICE_KEY=" + ConnectedRagQueryIT.AUDIT_KEY,
        "eureka.client.enabled=false"
})
class ConnectedRagQueryIT {
    static final String AUDIT_KEY = "fixture-audit-service-key-not-for-deployments-000";
    @Autowired
    private WebApplicationContext context;
    @Autowired
    private DataSource dataSource;
    @MockitoBean
    private EmbeddingModel embeddings;
    @MockitoBean
    private ChatModel chatModel;

    @Test
    void routesVerifiedHttpRequestsToRealPgvectorAndKeepsEvidenceInternal() {
        float[] vector = new float[1536];
        vector[0] = 1;
        when(embeddings.embed(anyString())).thenReturn(vector);
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(
                List.of(new Generation(new AssistantMessage("""
                        {"alternatives":["find fixture","locate fixture","search fixture records"]}
                        """))), ChatResponseMetadata.builder().usage(new DefaultUsage(115, 25)).build()));
        var mvc = MockMvcBuilders.webAppContextSetup(context).build();
        var manager = new DataSourceTransactionManager(dataSource);
        manager.setEnforceReadOnly(true);
        var transaction = new TransactionTemplate(manager);
        transaction.setReadOnly(true);
        transaction.executeWithoutResult(ignored -> {
            try {
                mvc.perform(post("/api/rag/query")
                                .header("Authorization", bearer("school-a", "compliance"))
                                .header("X-Tenant-Id", "unknown")
                                .header("X-Org-Unit", "finance")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"query":"Please, fixture query???","filters":{"doc_id":"policy",
                                         "source":"fixture.pdf","page":4,"is_latest":true}}
                                        """))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$", aMapWithSize(7)))
                        .andExpect(jsonPath("$.searchQueries.length()").value(4))
                        .andExpect(jsonPath("$.searchQueries[0]").value("fixture query"))
                        .andExpect(jsonPath("$.tenantId").value("school-a"))
                        .andExpect(jsonPath("$.answer").value(containsString("retrieval completed")))
                        .andExpect(jsonPath("$.citations").isEmpty())
                        .andExpect(content().string(not(containsString("best allowed"))));
                mvc.perform(post("/api/rag/query")
                                .header("Authorization", bearer("school-a", "compliance"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"query":"fixture query","filters":{"or":[{"source":"no-match.pdf"},
                                         {"doc_id":"policy","source":"fixture.pdf","page":4}]}}
                                        """))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.appliedFilters.or[1].page").value(4))
                        .andExpect(jsonPath("$.answer").value(containsString("retrieval completed")))
                        .andExpect(jsonPath("$.citations").isEmpty());
                mvc.perform(post("/api/rag/query")
                                .header("Authorization", bearer("unknown", "compliance"))
                                .header("X-Tenant-Id", "school-a")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"query\":\"fixture query\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.tenantId").value("unknown"))
                        .andExpect(jsonPath("$.answer").value(containsString("No matching documents")))
                        .andExpect(jsonPath("$.citations").isEmpty());

                String filters = """
                        {"query":"fixture query","filters":{"or":[{"source":"no-match.pdf"},
                         {"doc_id":"policy","source":"fixture.pdf","page":4,"is_latest":true,
                          "version":"1.0","valid_from":"2025-02-02T03:04:05+02:00"}]}}
                        """;
                mvc.perform(post("/internal/rag/retrieve")
                                .header("X-Audit-Service-Key", AUDIT_KEY)
                                .header("Authorization", bearer("school-a", "compliance"))
                                .header("X-Tenant-Id", "school-b").header("X-Org-Unit", "finance")
                                .contentType(MediaType.APPLICATION_JSON).content(filters))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.candidates[*].chunkIndex").value(contains(0, 1, 2)))
                        .andExpect(jsonPath("$.candidates[0].text").value("best allowed"))
                        .andExpect(jsonPath("$.partial").value(false));
                mvc.perform(post("/internal/rag/retrieve")
                                .header("X-Audit-Service-Key", AUDIT_KEY)
                                .header("Authorization", bearer("school-b", "compliance"))
                                .contentType(MediaType.APPLICATION_JSON).content(filters))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.candidates[*].chunkIndex").value(contains(10)));
            } catch (Exception ex) {
                throw new IllegalStateException("Connected HTTP test failed.", ex);
            }
        });
    }

    private static String bearer(String tenant, String orgUnit) {
        return "Bearer " + RetrievalTestIdentity.token(tenant, orgUnit, List.of("ROLE_COMPLIANCE_OFFICER"),
                "edupulse-gateway", Instant.now().plusSeconds(120));
    }

}
