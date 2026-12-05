package com.edupulse.audit.client;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class RagQueryClientTest {

    private static final String KEY = "k".repeat(43);
    private static final String URL = "http://rag/internal/rag/retrieve";

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://rag");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    private RagQueryClient client(String key) {
        return new RagQueryClient(builder.build(), new RagClientProperties(null, key, null));
    }

    @Test
    void retrieveSendsTheUserTokenAndTheServiceKeyAndMapsCandidatesInOrder() {
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer user.jwt.value"))
                .andExpect(header("X-Audit-Service-Key", KEY))
                .andExpect(jsonPath("$.query").value("breach notification"))
                .andRespond(withSuccess("""
                        {"candidates":[
                          {"docId":"d1","version":"2","chunkIndex":4,"source":"gdpr.pdf","page":7,"text":"A","cosineSimilarity":0.81},
                          {"docId":"d2","version":"1","chunkIndex":0,"source":"hipaa.pdf","page":null,"text":"B","cosineSimilarity":-0.2},
                          {"docId":"","version":"1","chunkIndex":0,"source":"bad.pdf","page":1,"text":"C","cosineSimilarity":0.5}
                        ],"partial":true}""", MediaType.APPLICATION_JSON));

        RagRetrieval result = client(KEY).retrieve("breach notification", "user.jwt.value");

        assertThat(result.partial()).isTrue();
        assertThat(result.candidates()).hasSize(3);
        var chunks = result.toRetrievedChunks();
        assertThat(chunks).as("malformed candidate dropped, order kept").hasSize(2);
        assertThat(chunks.get(0).chunk().docId()).isEqualTo("d1");
        assertThat(chunks.get(0).similarity()).isEqualTo(0.81);
        assertThat(chunks.get(1).chunk().docId()).isEqualTo("d2");
        assertThat(chunks.get(1).similarity()).as("negative cosine clamped").isZero();
        server.verify();
    }

    @Test
    void statusCodesMapToReasons() {
        assertReason(HttpStatus.UNAUTHORIZED, RagRetrievalException.Reason.INVALID_TOKEN);
        assertReason(HttpStatus.FORBIDDEN, RagRetrievalException.Reason.INSUFFICIENT_SCOPE);
        assertReason(HttpStatus.BAD_REQUEST, RagRetrievalException.Reason.BAD_REQUEST);
        assertReason(HttpStatus.NOT_FOUND, RagRetrievalException.Reason.NOT_CONFIGURED);
        assertReason(HttpStatus.SERVICE_UNAVAILABLE, RagRetrievalException.Reason.UNAVAILABLE);
        assertReason(HttpStatus.INTERNAL_SERVER_ERROR, RagRetrievalException.Reason.UNAVAILABLE);
    }

    private void assertReason(HttpStatus status, RagRetrievalException.Reason reason) {
        server.reset();
        server.expect(requestTo(URL)).andRespond(withStatus(status));
        assertThatThrownBy(() -> client(KEY).retrieve("q", "jwt"))
                .isInstanceOfSatisfying(RagRetrievalException.class, e -> {
                    assertThat(e.reason()).isEqualTo(reason);
                    assertThat(e.getMessage()).doesNotContain("jwt").doesNotContain(KEY);
                });
    }

    @Test
    void withoutAServiceKeyNoCallIsMade() {
        assertThatThrownBy(() -> client("").retrieve("q", "jwt"))
                .isInstanceOfSatisfying(RagRetrievalException.class,
                        e -> assertThat(e.reason()).isEqualTo(RagRetrievalException.Reason.NOT_CONFIGURED));
        server.verify();
    }

    @Test
    void withoutATokenNoCallIsMade() {
        assertThatThrownBy(() -> client(KEY).retrieve("q", " "))
                .isInstanceOfSatisfying(RagRetrievalException.class,
                        e -> assertThat(e.reason()).isEqualTo(RagRetrievalException.Reason.INVALID_TOKEN));
        server.verify();
    }

    @Test
    void networkFailureIsUnavailable() {
        server.expect(requestTo(URL)).andRespond(request -> {
            throw new java.io.IOException("connection reset");
        });
        assertThatThrownBy(() -> client(KEY).retrieve("q", "jwt"))
                .isInstanceOfSatisfying(RagRetrievalException.class,
                        e -> assertThat(e.reason()).isEqualTo(RagRetrievalException.Reason.UNAVAILABLE));
    }

    /** Regression: with two constructors Spring found no default one and the application did not start. */
    @Test
    void springCanCreateTheClientAsABean() {
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withBean(RestClient.Builder.class, RestClient::builder, bd -> ((org.springframework.beans.factory.support.AbstractBeanDefinition) bd).addQualifier(
                        new org.springframework.beans.factory.support.AutowireCandidateQualifier(
                                org.springframework.cloud.client.loadbalancer.LoadBalanced.class)))
                .withBean(RagClientProperties.class, () -> new RagClientProperties(null, null, null))
                .withBean(RagQueryClient.class)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(RagQueryClient.class));
    }

    @Test
    void malformedServiceKeyIsRejectedAtStartupWithoutEchoingIt() {
        assertThatThrownBy(() -> new RagClientProperties(null, "short secret!", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("short secret");
        assertThat(new RagClientProperties(null, null, null).hasServiceKey()).isFalse();
        assertThat(new RagClientProperties(null, null, null).baseUrl()).isEqualTo("http://rag-query-service");
    }
}
