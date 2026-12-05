package com.edupulse.rag.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ComplianceRagControllerTest {
    private final MockMvc mvc = demoMvc(new MockEnvironment());

    private static MockMvc demoMvc(MockEnvironment environment) {
        return MockMvcBuilders
            .standaloneSetup(new ComplianceRagController(new QueryNormalizer(),
                    new AcronymExpander(Path.of("config", "acronyms.txt").toString()), new SafeMetadataFilter(),
                    new MultiQueryExpander(question -> question.startsWith("ce spune GDPR") ? List.of(
                            "Descrie cerințele GDPR privind păstrarea datelor",
                            "Care sunt regulile GDPR pentru păstrarea datelor",
                            "Cum reglementează GDPR păstrarea datelor") : List.of()),
                    environment, Optional.empty(), Optional.empty()))
            .build();
    }

    private static final String ORIGINAL = "explain GDPR (General Data Protection Regulation)";
    private static final List<String> ALTERNATIVES = List.of(
            "Describe GDPR", "What does GDPR require?", "Summarize GDPR requirements");
    private static final List<String> OFFICER = List.of("ROLE_COMPLIANCE_OFFICER");
    private static final RetrievedChunk FIXTURE_CHUNK = new RetrievedChunk("internal-policy", "1.0", 0,
            new RetrievedChunk.Evidence("internal-source.pdf", 4, "private fixture text", 0.9));

    @Test
    void connectedModeUsesTokenScopeAndValidatedFiltersForEachSearch() throws Exception {
        List<String> attempted = new ArrayList<>();
        MockMvc connected = connectedMvc((query, filters, security) -> {
            attempted.add(query);
            assertThat(security.tenantId()).isEqualTo("school-a");
            assertThat(security.accessLevels()).isEqualTo(Set.of("PUBLIC"));
            assertThat(filters.publicFilters().get("page")).isEqualTo(4);
            return List.of(FIXTURE_CHUNK);
        });
        connected.perform(post("/api/rag/query")
                        .header("Authorization", "Bearer " + token("school-a", OFFICER))
                        .header("X-Tenant-Id", "spoofed-tenant")
                        .header("X-Org-Unit", "spoofed-org")
                        .header("X-User-Id", "spoofed-user")
                        .header("X-User-Roles", "ROLE_ADMIN")
                        .header("X-Access-Level", "RESTRICTED")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"query":"Please, explain GDPR???","filters":{"page":4}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", aMapWithSize(7)))
                .andExpect(jsonPath("$.query").value("explain GDPR"))
                .andExpect(jsonPath("$.expandedQuery").value(ORIGINAL))
                .andExpect(jsonPath("$.tenantId").value("school-a"))
                .andExpect(jsonPath("$.appliedFilters.page").value(4))
                .andExpect(jsonPath("$.searchQueries[0]").value(ORIGINAL))
                .andExpect(jsonPath("$.searchQueries[3]").value(ALTERNATIVES.getLast()))
                .andExpect(jsonPath("$.answer").value(containsString("retrieval completed")))
                .andExpect(jsonPath("$.citations").isEmpty())
                .andExpect(content().string(not(containsString("private fixture text"))))
                .andExpect(content().string(not(containsString("internal-source.pdf"))));
        assertThat(attempted).containsExactly(ORIGINAL, ALTERNATIVES.get(0), ALTERNATIVES.get(1), ALTERNATIVES.get(2));
    }

    @Test
    void connectedModeRejectsMissingMalformedInvalidAndExpiredCredentials() throws Exception {
        MockMvc connected = connectedMvc((query, filters, security) -> {
            throw new AssertionError("Rejected credentials must never reach retrieval");
        });
        connected.perform(post("/api/rag/query").header("X-Tenant-Id", "school-a")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(jsonPath("$.error").value("invalid_token"));
        String expired = RetrievalTestIdentity.token("school-a", "compliance", OFFICER,
                "edupulse-gateway", Instant.now().minusSeconds(120));
        for (String authorization : List.of("Basic abc", "Bearer", "Bearer forged", "Bearer " + expired)) {
            connected.perform(post("/api/rag/query").header("Authorization", authorization)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"GDPR\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.citations").doesNotExist());
        }
        String valid = "Bearer " + token("school-a", OFFICER);
        connected.perform(post("/api/rag/query").header("Authorization", valid, valid)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void connectedModeRejectsValidTokensWithoutRequiredScope() throws Exception {
        MockMvc connected = connectedMvc((query, filters, security) -> {
            throw new AssertionError("Unauthorized identity must never reach retrieval");
        });
        for (String token : List.of(token("school-a", List.of("ROLE_OTHER")), token(null, OFFICER))) {
            connected.perform(post("/api/rag/query").header("Authorization", "Bearer " + token)
                            .header("X-Tenant-Id", "school-a").header("X-User-Roles", "ROLE_ADMIN")
                            .contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"GDPR\"}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("insufficient_scope"));
        }
    }

    @Test
    void connectedModeRejectsInvalidPublicFiltersBeforeSearching() throws Exception {
        connectedMvc((query, filters, security) -> {
            throw new AssertionError("Invalid filters must never reach retrieval");
        }).perform(post("/api/rag/query").header("Authorization", "Bearer " + token("school-a", OFFICER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"GDPR\",\"filters\":{\"tenant_id\":\"other\"}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_filters"));
    }

    @Test
    void connectedModeReturnsNoEvidenceWhenNoChunksMatch() throws Exception {
        runConnectedQuery((query, filters, security) -> List.of())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value(containsString("No matching documents")))
                .andExpect(jsonPath("$.citations").isEmpty());
    }

    @Test
    void connectedModeReportsPartialFailureWithoutDiscardingTheSuccessfulSearches() throws Exception {
        var attempted = new ArrayList<String>();
        runConnectedQuery((query, filters, security) -> {
            attempted.add(query);
            if (query.equals(ORIGINAL)) {
                throw new IllegalStateException("Fixture failure");
            }
            return List.of(FIXTURE_CHUNK);
        }).andExpect(status().isOk())
                .andExpect(jsonPath("$.searchQueries.length()").value(4))
                .andExpect(jsonPath("$.answer").value(containsString("retrieval was incomplete")))
                .andExpect(jsonPath("$.citations").isEmpty());
        assertThat(attempted).hasSize(4);
    }

    @Test
    void connectedModeReturnsServiceUnavailableWhenEverySearchFails() throws Exception {
        runConnectedQuery((query, filters, security) -> {
            throw new IllegalStateException("private database failure details");
        }).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$", aMapWithSize(7)))
                .andExpect(jsonPath("$.searchQueries.length()").value(4))
                .andExpect(jsonPath("$.answer").value(containsString("temporarily unavailable")))
                .andExpect(jsonPath("$.citations").isEmpty())
                .andExpect(content().string(not(containsString("private database failure details"))));
    }

    @Test
    void connectedProfileWithoutItsRetrievalBeanCannotRunAsDemo() {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("connected");
        assertThatThrownBy(() -> new ComplianceRagController(new QueryNormalizer(), new AcronymExpander(""),
                new SafeMetadataFilter(), new MultiQueryExpander(question -> List.of()), environment,
                Optional.empty(), Optional.empty()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("requires multi-query retrieval");
    }

    private static ResultActions runConnectedQuery(RankedChunkRetriever retriever) throws Exception {
        return connectedMvc(retriever).perform(post("/api/rag/query")
                .header("Authorization", "Bearer " + token("school-a", OFFICER))
                .contentType(MediaType.APPLICATION_JSON).content("{\"query\":\"explain GDPR\"}"));
    }

    private static MockMvc connectedMvc(RankedChunkRetriever retriever) {
        return connectedMvc(retriever, new MockEnvironment());
    }

    private static MockMvc connectedMvc(RankedChunkRetriever retriever, MockEnvironment environment) {
        var expander = new MultiQueryExpander(question -> ALTERNATIVES);
        environment.setActiveProfiles("connected");
        return MockMvcBuilders.standaloneSetup(new ComplianceRagController(new QueryNormalizer(),
                new AcronymExpander(Path.of("config", "acronyms.txt").toString()), new SafeMetadataFilter(), expander,
                environment, Optional.of(new MultiQueryRetrieval(expander, retriever, new ReciprocalRankFusion(60))),
                Optional.of(RetrievalTestIdentity.VERIFIER))).build();
    }

    private static String token(String tenant, List<String> roles) {
        return RetrievalTestIdentity.token(tenant, "compliance", roles, "edupulse-gateway", Instant.now().plusSeconds(120));
    }

    @Test
    void originalQueryLoggingIsDisabledByDefaultEvenAtTrace() throws Exception {
        try (var logs = new ControllerLogs()) {
            mvc.perform(post("/api/rag/query").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"query\":\"Please, explain GDPR???\"}"))
                    .andExpect(status().isOk());
            assertThat(logs.messages()).isEmpty();
        }
    }

    @Test
    void logsOnlyTheExactConfiguredDemoQueryBeforeNormalizationWithControlsEscaped() throws Exception {
        String synthetic = "  Please,\r\nexplain GDPR???  ";
        var environment = new MockEnvironment().withProperty("rag.logging.synthetic-query", synthetic);
        var json = new ObjectMapper();
        try (var logs = new ControllerLogs()) {
            demoMvc(environment).perform(post("/api/rag/query").contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("query", synthetic))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.query").value("explain GDPR"));
            demoMvc(environment).perform(post("/api/rag/query").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"query\":\"another query that must stay private\"}"))
                    .andExpect(status().isOk());
            connectedMvc((query, filters, security) -> List.of(), environment)
                    .perform(post("/api/rag/query").header("Authorization", "Bearer " + token("school-a", OFFICER))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("query", synthetic))))
                    .andExpect(status().isOk());
            assertThat(logs.messages()).containsExactly(
                    "Original RAG query (synthetic demo):   Please,\\u{D}\\u{A}explain GDPR???  ");
        }
    }

    @Test
    void logsOnlyFixedEventsForRejectedCredentialsScopeAndFilters() throws Exception {
        String invalidRequest = """
                {"query":"private query fixture","filters":{"tenant_id":"private tenant fixture"}}
                """;
        MockMvc connected = connectedMvc((query, filters, security) -> {
            throw new AssertionError("Rejected requests must not reach retrieval");
        }, new MockEnvironment().withProperty("rag.logging.synthetic-query", "private query fixture"));
        try (var logs = new ControllerLogs()) {
            connected.perform(post("/api/rag/query").header("Authorization", "Bearer bad-credential-fixture")
                            .contentType(MediaType.APPLICATION_JSON).content(invalidRequest))
                    .andExpect(status().isUnauthorized());
            connected.perform(post("/api/rag/query")
                            .header("Authorization", "Bearer " + token("school-a", List.of("ROLE_OTHER")))
                            .contentType(MediaType.APPLICATION_JSON).content(invalidRequest))
                    .andExpect(status().isForbidden());
            connected.perform(post("/api/rag/query").header("Authorization", "Bearer " + token("school-a", OFFICER))
                            .contentType(MediaType.APPLICATION_JSON).content(invalidRequest))
                    .andExpect(status().isBadRequest());
            assertThat(logs.messages()).containsExactly(
                    "RAG query rejected (HTTP 401, invalid_token)",
                    "RAG query rejected (HTTP 403, insufficient_scope)",
                    "RAG query rejected (HTTP 400, invalid_filters)");
            assertThat(logs.events.list).allSatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.WARN);
                assertThat(event.getArgumentArray()).isNullOrEmpty();
                assertThat(event.getThrowableProxy()).isNull();
            });
        }
    }

    private static final class ControllerLogs implements AutoCloseable {
        private final Logger logger = (Logger) LoggerFactory.getLogger(ComplianceRagController.class);
        private final Level previousLevel = logger.getLevel();
        private final ListAppender<ILoggingEvent> events = new ListAppender<>();

        private ControllerLogs() {
            events.start();
            logger.addAppender(events);
            logger.setLevel(Level.TRACE);
        }

        List<String> messages() {
            return events.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        }

        @Override
        public void close() {
            logger.detachAppender(events);
            logger.setLevel(previousLevel);
            events.stop();
        }
    }

    @Test
    void returnsNormalizedQueryWithExplicitTenantAndDemoResponse() throws Exception {
        mvc.perform(post("/api/rag/query")
                        .header("X-Tenant-Id", "school-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"query":"  Vă rog,   ce spune GDPR despre păstrarea datelor???  "}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.query").value("ce spune GDPR despre păstrarea datelor"))
                .andExpect(jsonPath("$.expandedQuery")
                        .value("ce spune GDPR (General Data Protection Regulation) despre păstrarea datelor"))
                .andExpect(jsonPath("$.tenantId").value("school-a"))
                .andExpect(jsonPath("$.searchQueries.length()").value(4))
                .andExpect(jsonPath("$.searchQueries[0]").value(
                        "ce spune GDPR (General Data Protection Regulation) despre păstrarea datelor"))
                .andExpect(jsonPath("$.searchQueries[1]").value("Descrie cerințele GDPR privind păstrarea datelor"))
                .andExpect(jsonPath("$.appliedFilters").isEmpty())
                .andExpect(jsonPath("$.answer").value("Sample compliance response with citation."))
                .andExpect(jsonPath("$.citations[0].source").value("FERPA_Policy.pdf"))
                .andExpect(jsonPath("$.citations[0].page").value(4))
                .andExpect(jsonPath("$.citations[0].snippet").value("Student record data privacy..."));
    }

    @Test
    void acceptsExplicitNullWithDefaultTenant() throws Exception {
        mvc.perform(post("/api/rag/query")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.query").value(""))
                .andExpect(jsonPath("$.expandedQuery").value(""))
                .andExpect(jsonPath("$.searchQueries").isEmpty())
                .andExpect(jsonPath("$.tenantId").value("default-org"));
    }

    @Test
    void acceptsMissingQuery() throws Exception {
        mvc.perform(post("/api/rag/query")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.query").value(""));
    }

    @Test
    void returnsValidatedFiltersAndStillPreprocessesTheQuery() throws Exception {
        mvc.perform(post("/api/rag/query")
                        .header("X-Tenant-Id", "school-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"query":"  Please,   explain GDPR???  ",
                                 "filters":{"source":"regulation.pdf","version":"2.0","is_latest":true,"page":4}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.query").value("explain GDPR"))
                .andExpect(jsonPath("$.expandedQuery").value("explain GDPR (General Data Protection Regulation)"))
                .andExpect(jsonPath("$.searchQueries.length()").value(1))
                .andExpect(jsonPath("$.searchQueries[0]").value("explain GDPR (General Data Protection Regulation)"))
                .andExpect(jsonPath("$.tenantId").value("school-a"))
                .andExpect(jsonPath("$.appliedFilters.source").value("regulation.pdf"))
                .andExpect(jsonPath("$.appliedFilters.version").value("2.0"))
                .andExpect(jsonPath("$.appliedFilters.is_latest").value(true))
                .andExpect(jsonPath("$.appliedFilters.page").value(4))
                .andExpect(jsonPath("$.appliedFilters.tenant_id").doesNotExist());
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "true", "\"source\"", "{\"source\":null}",
            "{\"page\":\"4\"}", "{\"tenant_id\":\"other-school\"}", "{\"access_level\":\"admin\"}",
            "{\"or\":[{\"page\":4},{\"tenant_id\":\"other-school\"}]}",
            "{\"and\":[{\"page\":4},{}]}", "{\"or\":[],\"source\":\"fixture.pdf\"}",
            "{\"xor\":[{\"page\":4},{\"page\":5}]}"})
    void rejectsInvalidFiltersWithoutReturningTheDemoAnswer(String filters) throws Exception {
        mvc.perform(post("/api/rag/query")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"GDPR\",\"filters\":" + filters + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_filters"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.answer").doesNotExist())
                .andExpect(jsonPath("$.searchQueries").doesNotExist())
                .andExpect(jsonPath("$.citations").doesNotExist());
    }

    @ParameterizedTest
    @ValueSource(strings = {"and", "or"})
    void acceptsAndEchoesExplicitGroups(String operator) throws Exception {
        mvc.perform(post("/api/rag/query").contentType(MediaType.APPLICATION_JSON).content("""
                {"query":"GDPR","filters":{"%s":[{"source":"policy.pdf","is_latest":false},{"page":4}]}}
                """.formatted(operator)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appliedFilters." + operator + "[0].source").value("policy.pdf"))
                .andExpect(jsonPath("$.appliedFilters." + operator + "[0].is_latest").value(false))
                .andExpect(jsonPath("$.appliedFilters." + operator + "[1].page").value(4));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"query\":\"GDPR\"}", "{\"query\":\"GDPR\",\"filters\":null}",
            "{\"query\":\"GDPR\",\"filters\":{}}"})
    void connectedModeSearchesWithNoPublicFilters(String request) throws Exception {
        List<String> queries = new ArrayList<>();
        connectedMvc((query, filters, security) -> {
            queries.add(query);
            assertThat(filters.publicFilters()).isEmpty();
            assertThat(security.tenantId()).isEqualTo("school-a");
            return List.of();
        }).perform(post("/api/rag/query").header("Authorization", "Bearer " + token("school-a", OFFICER))
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appliedFilters").isEmpty());
        assertThat(queries).hasSize(4);
    }
}
