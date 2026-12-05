package com.edupulse.audit.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Map;

/**
 * Client catre {@code rag-query-service} (Microserviciul 2).
 * <ul>
 *   <li>{@link #query} - endpoint-ul public, folosit (inca) de Gap Analysis;</li>
 *   <li>{@link #retrieve} - endpoint-ul intern de retrieval, apelat cu JWT-ul utilizatorului si cu cheia de serviciu.</li>
 * </ul>
 */
@Component
public class RagQueryClient {

    static final String SERVICE_KEY_HEADER = "X-Audit-Service-Key";

    private static final Logger log = LoggerFactory.getLogger(RagQueryClient.class);

    private final RestClient restClient;
    private final RagClientProperties properties;

    public RagQueryClient(@LoadBalanced RestClient.Builder loadBalancedRestClientBuilder,
                          RagClientProperties properties) {
        this(loadBalancedRestClientBuilder
                .requestFactory(timeouts(properties))
                .baseUrl(properties.baseUrl())
                .build(), properties);
    }

    RagQueryClient(RestClient restClient, RagClientProperties properties) {
        this.restClient = restClient;
        this.properties = properties;
    }

    public Map<String, Object> query(String question, String tenantId) {
        return restClient.post()
                .uri("/api/rag/query")
                .header("X-Tenant-Id", tenantId)
                .body(Map.of("query", question))
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
    }

    /**
     * Retrieves the candidates the user is allowed to see. The identity is the caller's own token, so the RAG service
     * derives tenant and org unit from it; this service only adds its key.
     *
     * @param question the user's question
     * @param jwt      the raw bearer token of the user (never logged)
     * @throws RagRetrievalException on any failure, with a reason the caller can map to a client error
     */
    public RagRetrieval retrieve(String question, String jwt) {
        if (!properties.hasServiceKey()) {
            throw new RagRetrievalException(RagRetrievalException.Reason.NOT_CONFIGURED,
                    "RAG_AUDIT_SERVICE_KEY is not configured.");
        }
        if (jwt == null || jwt.isBlank()) {
            throw new RagRetrievalException(RagRetrievalException.Reason.INVALID_TOKEN, "Missing user token.");
        }
        try {
            RagRetrieval result = restClient.post()
                    .uri("/internal/rag/retrieve")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                    .header(SERVICE_KEY_HEADER, properties.serviceKey())
                    .body(Map.of("query", question))
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (request, response) -> {
                        throw failure(response.getStatusCode().value());
                    })
                    .body(RagRetrieval.class);
            if (result == null) {
                throw new RagRetrievalException(RagRetrievalException.Reason.UNAVAILABLE, "Empty retrieval response.");
            }
            return result;
        } catch (RagRetrievalException e) {
            throw e;
        } catch (RestClientException e) {
            // the cause is kept for diagnosis; its message never carries the token or the key
            log.warn("Retrieval call to rag-query-service failed: {}", e.getClass().getSimpleName());
            throw new RagRetrievalException(RagRetrievalException.Reason.UNAVAILABLE,
                    "rag-query-service is unavailable.", e);
        }
    }

    private static RagRetrievalException failure(int status) {
        return switch (status) {
            case 401 -> new RagRetrievalException(RagRetrievalException.Reason.INVALID_TOKEN,
                    "rag-query-service rejected the token.");
            case 403 -> new RagRetrievalException(RagRetrievalException.Reason.INSUFFICIENT_SCOPE,
                    "rag-query-service denied access.");
            case 400, 422 -> new RagRetrievalException(RagRetrievalException.Reason.BAD_REQUEST,
                    "rag-query-service rejected the request.");
            case 404 -> new RagRetrievalException(RagRetrievalException.Reason.NOT_CONFIGURED,
                    "rag-query-service has no retrieval endpoint enabled.");
            default -> new RagRetrievalException(RagRetrievalException.Reason.UNAVAILABLE,
                    "rag-query-service returned status " + status + ".");
        };
    }

    private static SimpleClientHttpRequestFactory timeouts(RagClientProperties properties) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) properties.timeout().toMillis());
        factory.setReadTimeout((int) properties.timeout().toMillis());
        return factory;
    }
}
