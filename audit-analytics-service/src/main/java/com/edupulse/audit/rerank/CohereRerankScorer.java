package com.edupulse.audit.rerank;

import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/** {@link RerankScorer} for a Cohere-compatible {@code /v2/rerank} endpoint, with a hard timeout. */
public class CohereRerankScorer implements RerankScorer {

    private final RestClient client;
    private final String url;
    private final String model;
    private final String apiKey;

    public CohereRerankScorer(RerankProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.timeout());
        factory.setReadTimeout(props.timeout());
        this.client = RestClient.builder().requestFactory(factory).build();
        this.url = props.url();
        this.model = props.model();
        this.apiKey = props.apiKey();
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Score> score(String query, List<String> documents) {
        Map<String, Object> response = client.post().uri(url)
                .header("Authorization", "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("model", model, "query", query, "documents", documents,
                        "top_n", documents.size()))
                .retrieve()
                .body(Map.class);
        if (response == null || !(response.get("results") instanceof List<?> results)) {
            throw new IllegalStateException("rerank response has no results");
        }
        return results.stream().map(r -> {
            Map<String, Object> row = (Map<String, Object>) r;
            return new Score(((Number) row.get("index")).intValue(),
                    ((Number) row.get("relevance_score")).doubleValue());
        }).toList();
    }
}
